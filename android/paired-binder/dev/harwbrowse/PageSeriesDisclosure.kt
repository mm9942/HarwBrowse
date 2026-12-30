package dev.harwbrowse

import dev.harw.paired.JobCall
import dev.harw.paired.JobReply
import dev.harw.paired.Operation
import dev.harw.paired.isPin
import java.util.concurrent.atomic.AtomicBoolean

// Additional local veto only. Never creates an offer, arms a ticket or authorizes
// Binder. The authenticated owner must enforce purpose and one use across clients.
// Both lookups are nonblocking on Main and IO. They return the SAME objects only
// while this work's explicit opt-in, installation, session, route, permissions,
// foreground visit and owner lease are current. A new approval needs new objects.
internal class PageSeriesDisclosure(
    private val selection: Selection,
    private val currentSelection: () -> Selection?,
    private val currentSettlement: () -> Settlement?,
) {
    class Selection(val correlation: String, val document: ULong, val revision: ULong, ids: List<ULong>) {
        val order: List<ULong> = java.util.Collections.unmodifiableList(ArrayList(ids))
    }

    // Independent owner readback after settlement. Never derive this from a reply.
    class Settlement(val selection: Selection, val epoch: ULong, val receipt: String, val result: String)

    private val retired = AtomicBoolean()
    private val spent = AtomicBoolean()
    @Volatile private var expected: Settlement? = null

    fun matches(handle: String, document: ULong, revision: ULong, ids: List<ULong>) =
        handle.isPin() && handle == selection.correlation && document != 0uL &&
            document == selection.document && revision != 0uL && revision == selection.revision &&
            ids.size in 1..8 && ids == selection.order && 0uL !in ids && ids.distinct().size == ids.size

    fun retire() { retired.set(true) }

    fun current(): Boolean {
        if (retired.get()) return false
        val pin = expected
        val valid = runCatching {
            currentSelection() === selection && (pin == null ||
                (currentSettlement() === pin && currentSelection() === selection))
        }.getOrDefault(false)
        if (!valid) retire()
        return !retired.get()
    }

    suspend fun resolve(call: JobCall, send: suspend () -> JobReply): JobReply {
        if (!spent.compareAndSet(false, true)) return JobReply.Denied
        var released = false
        try {
            if (call.op != Operation.RESOLVE || !current() ||
                !matches(call.correlation, call.document, call.revision, selection.order))
                return JobReply.Denied
            val proof = runCatching { currentSettlement() }.getOrNull() ?: return JobReply.Denied
            if (proof.selection !== selection || proof.epoch != call.epoch ||
                proof.receipt != call.receipt || !proof.result.isPin()) return JobReply.Denied
            expected = proof
            if (!current()) return JobReply.Denied
            val page = send() as? JobReply.Page ?: return JobReply.Denied
            if (page.document != call.document || page.revision != call.revision ||
                page.epoch != proof.epoch || page.receipt != proof.receipt || page.result != proof.result ||
                page.slots.map { it.id } != selection.order || !current()) return JobReply.Denied
            released = true
            return page
        } finally {
            if (!released) retire() // Includes cancellation and ambiguous acknowledgement.
        }
    }
}
