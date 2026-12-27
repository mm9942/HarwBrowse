package dev.harwbrowse.translation

import dev.harwbrowse.Outcome
import java.util.Collections
import java.security.MessageDigest

// Browser projection of harw_app_adapter::TextSlot, not a model response format.
internal class OrderedTextSlot(val id: ULong, val text: String)

// Absolute, end-exclusive UTF-8 offsets in the native owner's reviewed run.
// No plaintext, host keys or settlement capability in this local witness.
internal data class ReviewedRunSlot(
    val id: ULong, val start: Int, val end: Int, val sourceHash: String
)

// Compiler-owned complete group in document order. Validation never grants delivery.
// Scalar delivery remains single-slot. Use PageResolution for authenticated page batches.
internal class ApprovedSlotOrder private constructor(private val source: List<OrderedTextSlot>) {
    companion object {
        private fun safe(rows: List<OrderedTextSlot>): Boolean {
            if (rows.size !in 1..64 || rows.distinctBy { it.id }.size != rows.size) return false
            var bytes = 0
            for (row in rows) {
                val s = row.text
                if (row.id == 0uL || s.length !in 1..4096 || s.isBlank() ||
                    s.any { it == '<' || it == '>' || (it.isISOControl() && it !in "\n\t") ||
                        it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return false
                val utf8 = s.toByteArray()
                if (utf8.size > 4096 || utf8.toString(Charsets.UTF_8) != s) return false
                bytes += utf8.size
            }
            return bytes <= 32768
        }

        fun capture(rows: List<OrderedTextSlot>): ApprovedSlotOrder? =
            if (safe(rows)) ApprovedSlotOrder(rows.toList()) else null
    }

    // Mirror the source-layout subset of memory review. Both vectors come from
    // independent owner checks. Only native confirm_reviewed can commit a fact.
    fun covers(start: Int, end: Int, pieceHash: String, approval: List<ReviewedRunSlot>,
               settlement: List<ReviewedRunSlot>): Boolean {
        if (start < 0 || end <= start || end > 2_097_152 || approval.size != source.size ||
            approval != settlement) return false
        val piece = MessageDigest.getInstance("SHA-256")
        var cursor = start
        for ((i, row) in source.withIndex()) {
            val slot = approval[i]
            val bytes = row.text.toByteArray()
            if (slot.id != row.id || slot.start != cursor || slot.end != cursor + bytes.size ||
                slot.end > end || MessageDigest.getInstance("SHA-256").digest(bytes).hex() != slot.sourceHash)
                return false
            piece.update(bytes)
            cursor = slot.end
        }
        return cursor == end && piece.digest().hex() == pieceHash
    }

    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun matches(rows: List<OrderedTextSlot>) = rows.size == source.size &&
        safe(rows) && rows.indices.all { rows[it].id == source[it].id }

    fun single(id: ULong, text: String): Boolean =
        source.size == 1 && source[0].id == id && source[0].text == text
}

// The authenticated registration, commitment and fresh grants are checked by
// PageJobPipeline and the native owner. Never split or parse a PlainText value.
internal class VerifiedSlotResult private constructor(
    private val approved: Request, private val order: ApprovedSlotOrder,
    private val slot: ULong, private val alias: String
) {
    private var consumed = false

    companion object {
        fun bind(request: Request, order: ApprovedSlotOrder, reviewedSingleSlot: ULong?): VerifiedSlotResult? {
            val id = reviewedSingleSlot ?: return null
            val row = request.rows.singleOrNull() ?: return null
            if (request.schema != 1 || request.operation.isBlank() || request.digest.isBlank() ||
                request.route.destination.stamp.isBlank() || row.id.isBlank() ||
                !order.single(id, row.text)) return null
            return VerifiedSlotResult(request, order, id, row.id)
        }
    }

    fun complete(live: Request, currentSlot: ULong?, plainText: String?): Result? {
        if (consumed) return null
        consumed = true
        val row = live.rows.singleOrNull() ?: return null
        if (live !== approved || currentSlot != slot || row.id != alias ||
            !order.single(slot, row.text) || plainText == null ||
            !order.matches(listOf(OrderedTextSlot(slot, plainText)))) return null
        return Result(live.operation, live.digest, live.route.destination.stamp,
            Outcome.Accepted, Collections.singletonList(Literal(alias, plainText)))
    }
}
