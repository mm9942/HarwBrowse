package dev.harwbrowse

import dev.harwbrowse.translation.TranslationJobControl
import dev.harwbrowse.translation.TranslationJobControl.Action
import dev.harwbrowse.translation.TranslationJobObservation
import uniffi.harw_app_paired_ffi.JobControl
import dev.harwbrowse.translation.TranslationJobState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.harw_app_paired_ffi.JobPhase
import uniffi.harw_app_paired_ffi.JobResponse
import uniffi.harw_app_paired_ffi.RegisteredApp

/**
 * Trusted owner handoff only. The owner already obtained this app through
 * restoreRegisteredApp after native restore admission and custody checks.
 * Never hand over a pending fresh send. Even status can consume its intent.
 * The owner retains registration ownership until close, with sticky main-thread
 * revocation for membership change, grant expiry and session replacement.
 */
internal interface RestoredJobRegistration : AutoCloseable {
    val restoredApp: RegisteredApp
    val handle: String
    fun current(): Boolean
    fun onRevoked(callback: () -> Unit)
}

// Ownership transfers even when the settings window is no longer foreground.
internal fun MainActivity.showRestoredStatus(owner: RestoredJobRegistration): Boolean {
    check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
    val reader = try { RegisteredReader(owner) } catch (_: Exception) {
        runCatching { owner.close() }
        return false
    }
    return receiveRestoredStatus(reader)
}

// Deliberately distinct from showRestoredStatus. The owner resolves the
// displayed job independently and must confirm each requested operation
// against its live decision and durable control history, never against a URL.
internal interface ManagedRestoredRegistration : RestoredJobRegistration {
    val approvedLabel: String
    fun permits(action: Action, revision: ULong): Boolean
}

internal fun MainActivity.showRestoredManagement(owner: ManagedRestoredRegistration): Boolean {
    check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
    val reader = try { RegisteredManager(owner) } catch (_: Exception) {
        runCatching { owner.close() }
        return false
    }
    return receiveRestoredStatus(reader)
}

private fun Action.nativeAction() = when (this) {
    Action.Pause -> JobControl.PAUSE
    Action.Resume -> JobControl.RESUME
    Action.Cancel -> JobControl.CANCEL
}

private class RegisteredManager(private val managed: ManagedRestoredRegistration) :
    RegisteredReader(managed), ManagedRestoredReader {
    override val approvedLabel = managed.approvedLabel
    override fun current() = super<RegisteredReader>.current() &&
        managed.approvedLabel == approvedLabel && super<RegisteredReader>.current()

    override fun permitted(action: Action, revision: ULong): Boolean {
        if (!current() || !managed.permits(action, revision) || !current()) return false
        val job = app.job() ?: return false
        return try { job.canControl(action.nativeAction()) && current() }
        finally { job.close() }
    }

    override suspend fun control(ticket: TranslationJobControl.Ticket): StatusRead =
        request(ticket, managed)
}

private open class RegisteredReader(private val owner: RestoredJobRegistration) : RestoredStatusReader {
    protected val app = owner.restoredApp
    override val handle = owner.handle
    private var closed = false
    override fun current() = !closed && owner.current() && owner.restoredApp === app &&
        owner.handle == handle && !closed
    override fun onRevoked(callback: () -> Unit) = owner.onRevoked(callback)

    override suspend fun read(): StatusRead = request(null, null)

    protected suspend fun request(ticket: TranslationJobControl.Ticket?,
                                  managed: ManagedRestoredRegistration?): StatusRead {
        currentCoroutineContext().ensureActive()
        if (!current()) return StatusRead.Invalid
        val job = app.job() ?: return StatusRead.Invalid
        try {
            if (!current()) return StatusRead.Invalid
            val response = if (ticket == null) job.status() else {
                val action = ticket.action.nativeAction()
                if (managed == null || managed !== owner ||
                    !managed.permits(ticket.action, ticket.revision) || !job.canControl(action) ||
                    !current()) return StatusRead.Invalid
                currentCoroutineContext().ensureActive()
                job.control(action, ticket.revision)
            }
            currentCoroutineContext().ensureActive()
            if (!current()) return StatusRead.Invalid
            return when (response) {
                is JobResponse.Status -> {
                    val phase = when (response.phase) {
                        JobPhase.PENDING -> TranslationJobState.Pending
                        JobPhase.READY -> TranslationJobState.Ready
                        JobPhase.RUNNING -> TranslationJobState.Running
                        JobPhase.COMPLETED -> TranslationJobState.Completed
                        JobPhase.BLOCKED -> TranslationJobState.Blocked
                        JobPhase.CANCELLED -> TranslationJobState.Cancelled
                        JobPhase.FAILED -> TranslationJobState.Failed
                    }
                    StatusRead.Confirmed(TranslationJobObservation(handle, phase, response.revision))
                }
                is JobResponse.Busy, is JobResponse.AckUnknown -> StatusRead.Unavailable
                else -> StatusRead.Invalid
            }
        } finally {
            job.close()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        owner.close()
    }
}
