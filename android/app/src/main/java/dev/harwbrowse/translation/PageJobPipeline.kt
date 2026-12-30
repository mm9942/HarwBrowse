package dev.harwbrowse.translation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Usage
import java.security.MessageDigest

// Opaque native references to a host-checked Memory::Scope, Head and frontier.
// The native owner must issue a NEW pin on opt-out, source/head/order changes,
// deleted incarnation, or a changed prior-volume Link. No prose or global cache.
internal class SeriesMemoryPin(
    val key: ScopeStore.Key, val series: ULong, val incarnation: ULong,
    val headRevision: ULong, val graphRevision: ULong, val occurrence: ReviewedRunSlot
) {
    init {
        require(series != 0uL && incarnation != 0uL)
        require(key.binding.scope.kind == ScopeStore.Kind.NovelWork && key.through != null)
    }
}

// Native registration facts only. firstIssue must come from IssuedRegistration,
// never from local absence, a status response, or a reconstructed grant.
internal class PageJobRights(
    val firstIssue: Boolean, val result: Boolean, val resolve: Boolean,
    val pause: Boolean, val resume: Boolean, val cancel: Boolean
) {
    fun permits(action: TranslationJobControl.Action) = result && when (action) {
        TranslationJobControl.Action.Pause -> pause
        TranslationJobControl.Action.Resume -> resume
        TranslationJobControl.Action.Cancel -> cancel
    }
}

// Identity captured by the compiler at local review. The native issuer must
// explicitly attest that this slot is unprotected before returning a singleSlot.
internal class PageJobSource(
    val preview: Preview, val scope: ScopeStore.Key, val slot: SourceSlot, val capture: String
)

// Issued locally by the authenticated owner for exactly one registration and
// preview. Keep the paired handle, issuer binding, keys and grant checks native.
// A null singleSlot means the compiler did not approve independent resolution.
internal class PageJobGrant(
    val handle: String, val source: PageJobSource, val order: ApprovedSlotOrder,
    val singleSlot: ULong?, val memory: SeriesMemoryPin?, val reserved: Usage,
    val issuedMs: Long, val expiresMs: Long, val rights: PageJobRights
) {
    // One authenticated grant instance per owner registration. SDK custody is
    // still authoritative across processes, reinstalls and lost acknowledgements.
    private var claimed = false
    @Synchronized
    fun claimFirstIssue(): Boolean {
        if (claimed || !rights.firstIssue || !rights.result || !rights.resolve) return false
        claimed = true
        return true
    }

    val preview get() = source.preview
    private val reviewedHash = preview.rows.singleOrNull()?.let { row ->
        MessageDigest.getInstance("SHA-256").digest(row.text.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
    fun usable(now: Long): Boolean {
        val row = preview.rows.singleOrNull() ?: return false
        if (!rights.result || !rights.resolve || singleSlot == null) return false
        if (memory != null) {
            val witness = memory.occurrence
            if (memory.key != source.scope || witness.id != singleSlot ||
                witness.sourceHash != reviewedHash || witness.start !in 0 until 2_097_152 || witness.end > 2_097_152 ||
                witness.end != witness.start + row.text.toByteArray().size) return false
        }
        return handle.isNotBlank() && issuedMs >= 0 && now >= issuedMs && now < expiresMs &&
            expiresMs - issuedMs <= 900_000L && preview.index == 0 && preview.count == 1 &&
            source.capture.isNotBlank() && source.slot.alias == row.id &&
            source.slot.sourceHash == reviewedHash && source.slot.bindingId > 0 && source.slot.bindingId.toULong() == singleSlot &&
            order.single(singleSlot, row.text) &&
            reserved.requests == 1 && reserved.tokens > 0 && reserved == preview.route.limit
    }
}

// Share one window across a trusted budget partition. This is an additional
// client ceiling. Only the owner can authorize, reserve or reconcile charges.
internal class PageJobWindow(limit: Usage, private val intervalMs: Long) {
    init { require(intervalMs >= 0) }

    private var remaining = limit
    private var last: Long? = null
    private val used = mutableSetOf<String>()

    @Synchronized
    fun take(grant: PageJobGrant, now: Long): Boolean {
        val before = last
        val amount = grant.reserved
        if (!grant.usable(now) || !remaining.covers(amount) ||
            (before != null && (now < before || now - before < intervalMs)) ||
            grant.handle in used || !grant.claimFirstIssue()) return false
        used.add(grant.handle)
        remaining = Usage(remaining.requests - 1, remaining.tokens - amount.tokens,
            remaining.micros - amount.micros)
        last = now
        return true
    }
}

internal enum class PageJobStep { Prepared, Submitted, ObserveOnly, Committed, Delivered, Closed }

// Owner thread. current() must return the very same registration only while the
// live native grant, installation, scope, approved memory head and route match.
// Background observations use the registered handle. DOM writes remain in the
// active browser bridge, which independently rechecks navigation and text.
internal class PageJobPipeline(
    private val grant: PageJobGrant, private val window: PageJobWindow,
    private val clockMs: () -> Long, private val current: () -> PageJobGrant?,
    private val currentMemory: () -> SeriesMemoryPin?, restored: Boolean = false
) {
    private val projection = TranslationJobProjection(grant.handle)
    private val controls = TranslationJobControl(projection)
    val progress get() = projection.current
    var step by mutableStateOf(if (restored || !grant.rights.firstIssue) PageJobStep.ObserveOnly else PageJobStep.Prepared)
        private set
    private var attempt: Request? = null
    private var slot: VerifiedSlotResult? = null
    private var commitment: Commitment? = null

    // Local correlation only. Never reconstruct a receipt or issue a native grant.
    class Commitment internal constructor(val epoch: ULong, digest: ByteArray) {
        private val bytes = digest.copyOf()
        internal fun matches(epoch: ULong, digest: ByteArray) =
            this.epoch == epoch && bytes.contentEquals(digest)
    }

    private fun valid(): Boolean {
        if (step == PageJobStep.Closed) return false
        if (current() === grant && currentMemory() === grant.memory && grant.usable(clockMs())) return true
        close()
        return false
    }

    // Invoke directly inside approveAndDispatch, never from a timer or status event.
    // submitOnce calls only the already registered SDK handle. No raw text argument.
    fun start(shown: Preview, request: Request, submitOnce: () -> Unit): Boolean {
        if (step != PageJobStep.Prepared || !valid() || shown !== grant.preview ||
            shown.digest != request.digest || shown.route != request.route ||
            shown.rows.single().id != request.rows.singleOrNull()?.id) return false
        val binding = VerifiedSlotResult.bind(request, grant.order, grant.singleSlot) ?: return false
        if (!window.take(grant, clockMs()) || !valid()) return false
        attempt = request
        slot = binding
        step = PageJobStep.Submitted
        try { submitOnce() } catch (e: java.util.concurrent.CancellationException) {
            if (step == PageJobStep.Submitted) step = PageJobStep.ObserveOnly
            throw e
        } catch (_: Exception) {
            if (step == PageJobStep.Submitted) step = PageJobStep.ObserveOnly
            return false
        }
        return true
    }

    // On lost acknowledgement, only status observation is safe. No replacement submit.
    fun uncertain() {
        if (step == PageJobStep.Submitted) step = PageJobStep.ObserveOnly
    }

    fun observe(next: TranslationJobObservation): TranslationJobUpdate {
        if (!valid() || step == PageJobStep.Prepared) return TranslationJobUpdate.Closed
        val update = projection.accept(next)
        if (update == TranslationJobUpdate.Conflict || update == TranslationJobUpdate.Terminal) close()
        if (update == TranslationJobUpdate.Accepted &&
            next.state in setOf(TranslationJobState.Cancelled, TranslationJobState.Failed)) close()
        return update
    }

    fun beginControl(displayed: TranslationJobObservation, action: TranslationJobControl.Action,
                     canControl: Boolean): TranslationJobControl.Ticket? =
        if (valid() && grant.rights.permits(action)) controls.begin(displayed, action, canControl) else null

    fun finishControl(ticket: TranslationJobControl.Ticket, reply: TranslationJobObservation?): Boolean {
        if (!valid() || !controls.finish(ticket)) return false
        if (reply != null) return observe(reply) in setOf(TranslationJobUpdate.Accepted, TranslationJobUpdate.Duplicate)
        return true
    }

    // Only from this handle's authenticated resultCommitment() after Completed.
    fun committed(handle: String, epoch: ULong, digest: ByteArray): Commitment? {
        if (!valid() || handle != grant.handle || progress?.state != TranslationJobState.Completed ||
            step == PageJobStep.Delivered || epoch == 0uL || digest.size != 32 ||
            digest.all { it == 0.toByte() }) return null
        val old = commitment
        if (old != null) {
            if (old.matches(epoch, digest)) return old
            close()
            return null
        }
        step = PageJobStep.Committed
        return Commitment(epoch, digest).also { commitment = it }
    }

    // Trusted resolveText() callback for the same handle, commitment and current
    // recipient approval. Never feed an envelope, chat response or arbitrary JSON.
    fun deliver(handle: String, receipt: Commitment, verifiedPlainText: String?,
                receive: (Result) -> Phase): Phase {
        if (!valid() || handle != grant.handle || receipt !== commitment ||
            step != PageJobStep.Committed) return Phase.Stale
        val r = attempt ?: return Phase.Stale // Restored handles cannot resurrect DOM authority.
        val result = slot?.complete(r, grant.singleSlot, verifiedPlainText)
        if (result == null) {
            close()
            return Phase.Invalid
        }
        step = PageJobStep.Delivered
        slot = null
        attempt = null
        commitment = null
        return receive(result)
    }

    fun close() {
        step = PageJobStep.Closed
        controls.close()
        slot = null
        attempt = null
        commitment = null
    }
}
