package dev.harwbrowse.translation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.harwbrowse.Tab
import dev.harwbrowse.Usage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.harw_app_paired_ffi.JobControl
import uniffi.harw_app_paired_ffi.JobPhase
import uniffi.harw_app_paired_ffi.JobResponse
import uniffi.harw_app_paired_ffi.PageResult
import uniffi.harw_app_paired_ffi.PairedJob
import uniffi.harw_app_paired_ffi.RegisteredApp

// The installed owner performs admission, custody and first-issue lookup in its
// own generation. Never resolve a bare numeric reference received over IPC.
// The live callback must keep checking the owner's independent compiler witness.
internal interface BrowserPageOwner {
    val approved:WorldGrant
    val ceiling:Usage
    val intervalMs:Long
    fun current():WorldGrant?
    suspend fun issue(source:Document, review:Preview):Registration?
    fun revoke()

    interface Registration {
        val handle:String
        val app:RegisteredApp
        val document:ULong
        val revision:ULong
        val source:Document
        val review:Preview
        fun current():Boolean
        // Owner signal for this exact operation, including events that arrived
        // before suspension. A signal alone never proves a completed job.
        suspend fun awaitTerminalSignal()
        fun observed(status:TranslationJobObservation)
        fun release()
    }
}

// Main-thread entry point called by the trusted Android owner after its page
// approval. No app setting, URL, Intent or renderer message can invoke enrollment.
internal suspend fun Tab.translateEnrolledPage(owner:BrowserPageOwner):WorldState =
    translateRegisteredPage(RegisteredPageVisit(owner))

private class RegisteredPageVisit(private val owner:BrowserPageOwner):ApprovedPageSequence,ControlledPageVisit {
    override val grant=owner.approved
    override val pageCeiling=owner.ceiling
    override val minimumIntervalMs=owner.intervalMs
    private var revoked=false
    private var pending=false
    private val seen=mutableSetOf<String>()
    private var live by mutableStateOf<RegisteredIssue?>(null)
    override val commands get()=live?.commands

    override fun current():WorldGrant? {
        if(revoked) return null
        val same=owner.current()==grant && owner.ceiling==pageCeiling && owner.intervalMs==minimumIntervalMs
        if(!same || revoked) { revoke(); return null }
        return grant
    }

    override suspend fun firstIssue(document:Document,reviewed:Preview):NativePageIssue? {
        if(pending || live!=null || current()==null || reviewed.route!=grant.route ||
            document.admission.generation!=grant.revision || document.admission.surface!=grant.surface ||
            seen.size>=8 || !seen.add(reviewed.digest)) return null
        pending=true
        var acquired:BrowserPageOwner.Registration?=null
        var job:PairedJob?=null
        try {
            val issued=owner.issue(document,reviewed) ?: return null
            acquired=issued
            currentCoroutineContext().ensureActive()
            if(current()==null || !issued.current() || issued.handle.isBlank() ||
                issued.source!==document || issued.review!==reviewed || issued.document==0uL ||
                issued.revision!=grant.revision.toULong()) return null
            val sdk=issued.app.job() ?: return null
            job=sdk
            val result=RegisteredIssue(issued,sdk,{ current()!=null },{ live=null })
            live=result
            acquired=null
            job=null
            return result
        } finally {
            pending=false
            try { job?.close() } finally { acquired?.release() }
        }
    }

    override fun revoke() {
        if(revoked) return
        revoked=true
        try { live?.close() } finally { owner.revoke() }
    }
}

private class RegisteredIssue(
    private val source:BrowserPageOwner.Registration,
    private val job:PairedJob,
    private val live:()->Boolean,
    private val released:()->Unit
):NativePageIssue {
    override val document=source.document
    override val revision=source.revision
    override val original=source.source
    override val reviewed=source.review
    private val handle=source.handle
    private fun control(action:TranslationJobControl.Action)=when(action) {
        TranslationJobControl.Action.Pause -> JobControl.PAUSE
        TranslationJobControl.Action.Resume -> JobControl.RESUME
        TranslationJobControl.Action.Cancel -> JobControl.CANCEL
    }
    val commands=RegisteredCommands(handle,::current,
        {action -> current() && job.canControl(control(action))},
        {ticket ->
            currentCoroutineContext().ensureActive()
            check(current())
            val response=if(ticket==null) job.status() else {
                val action=control(ticket.action)
                check(job.canControl(action) && current())
                job.control(action,ticket.revision)
            }
            status(response)
        },source::observed)
    private var closed=false
    private var submitted=false
    private var settling=false
    private var resolving=false
    private var receipt:PageSettlement?=null
    private var digest:ByteArray?=null
    private var retained:PageResult.Ready?=null

    override fun current():Boolean {
        if(closed || !live() || !source.current() || closed ||
            source.handle!=handle || source.source!==original || source.review!==reviewed ||
            source.document!=document || source.revision!=revision) return false
        val saved=receipt ?: return true
        val bytes=digest ?: return false
        return job.pageIsCurrent(document,revision,saved.epoch,bytes.copyOf())
    }

    private fun status(reply:JobResponse):TranslationJobObservation? {
        if(!current() || reply !is JobResponse.Status) return null
        val state=when(reply.phase) {
            JobPhase.PENDING -> TranslationJobState.Pending
            JobPhase.READY -> TranslationJobState.Ready
            JobPhase.RUNNING -> TranslationJobState.Running
            JobPhase.COMPLETED -> TranslationJobState.Completed
            JobPhase.BLOCKED -> TranslationJobState.Blocked
            JobPhase.FAILED -> TranslationJobState.Failed
            JobPhase.CANCELLED -> TranslationJobState.Cancelled
        }
        return TranslationJobObservation(handle,state,reply.revision)
    }

    override suspend fun submitOnce() {
        check(!submitted && current())
        submitted=true
        // Any non-status (including AckUnknown) burns this opportunity.
        check(commands.accept(checkNotNull(status(job.submitOnce()))))
    }

    override suspend fun awaitSettlement():PageSettlement {
        check(submitted && !settling && current() && commands.observation!=null)
        settling=true
        if(!commands.terminal) {
            check(withTimeoutOrNull(180_000L) { source.awaitTerminalSignal(); true } == true)
        }
        check(current() && commands.completed() && current())
        val result=job.resultCommitment()
        check(result is JobResponse.Commitment)
        check(current())
        val bytes=result.digest.copyOf()
        val saved=PageSettlement(result.epoch,PageDigest(bytes))
        digest=bytes
        receipt=saved
        check(current())
        return saved
    }

    override suspend fun resolvePage():ResolvedPage? {
        val saved=receipt ?: return null
        if(resolving || !current()) return null
        resolving=true
        val ready=job.resolvePage() as? PageResult.Ready ?: return null
        if(!current() || ready.document!=document || ready.revision!=revision ||
            ready.epoch!=saved.epoch || PageDigest(ready.receiptDigest)!=saved.digest ||
            ready.slots.size!=original.admission.slots.size) return null
        // Retain the original SDK result until the isolated DOM callback.
        // PageResolution independently checks the ordered IDs and literal bounds.
        retained=ready
        return ResolvedPage(document,revision,ready.epoch,saved.digest,PageDigest(ready.resultDigest),
            ready.slots.map { OrderedTextSlot(it.id,it.text) })
    }

    override fun close() {
        if(closed) return
        closed=true
        commands.close()
        digest=null
        receipt=null
        retained=null
        try { job.close() } finally {
            try { source.release() } finally { released() }
        }
    }
}
