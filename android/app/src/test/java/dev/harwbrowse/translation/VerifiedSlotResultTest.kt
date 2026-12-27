package dev.harwbrowse.translation

import dev.harwbrowse.Destination
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import org.junit.Test

class VerifiedSlotResultTest {
    private val route = TranslationRoute(Destination("account", "provider", "model", "stamp"),
        Target.Deutsch, Usage(1, 2000, 100))
    private val map = OrderedTextSlot(7uL, "Map")
    private val notes = OrderedTextSlot(8uL, "Notes")
    private val order = checkNotNull(ApprovedSlotOrder.capture(listOf(map)))
    private fun request() = Request("op", "digest", route, listOf(Literal("n0", map.text)))

    @Test fun orderedContractIsNotMultiSlotPermission() {
        val group = checkNotNull(ApprovedSlotOrder.capture(listOf(map, notes)))
        val a = OrderedTextSlot(7uL, "Karte")
        val b = OrderedTextSlot(8uL, "Notizen")
        check(group.matches(listOf(a, b)))
        check(!group.matches(listOf(b, a)) && !group.matches(listOf(a, a)))
        check(!group.matches(listOf(a)) && !group.matches(listOf(a, b, notes)))
        check(VerifiedSlotResult.bind(request(), group, 7uL) == null)
        check(ApprovedSlotOrder.capture(listOf(map, map)) == null)
    }

    @Test fun slotAndOriginalRequestIdentityAreRequired() {
        val r = request()
        fun binding() = checkNotNull(VerifiedSlotResult.bind(r, order, 7uL))
        check(VerifiedSlotResult.bind(r, order, null) == null)
        check(binding().complete(request(), 7uL, "Karte") == null)
        check(binding().complete(r, 8uL, "Karte") == null)
        for (bad in listOf(null, " ", "<b>", "\u0000", "\uD800", "港".repeat(1400))) {
            val attempt = binding()
            check(attempt.complete(r, 7uL, bad) == null)
            check(attempt.complete(r, 7uL, "Karte") == null)
        }
    }

    @Test fun equalRunsRequireDistinctContiguousUtf8Occurrences() {
        val slots = checkNotNull(ApprovedSlotOrder.capture(listOf(
            OrderedTextSlot(5uL, "港"), OrderedTextSlot(6uL, "港"))))
        val first = ReviewedRunSlot(5uL, 14, 17, "1151db5f85fbe8253b8851d6805571258cbaa8d4a839433ecf67e51da333fdf4")
        val second = first.copy(id = 6uL, start = 17, end = 20)
        val rows = listOf(first, second)
        val digest = "fe0348d9061fc75ec4f0a16e19acaaf1336978ea96c5645af7a5f585cfe6966d"
        check(slots.covers(14, 20, digest, rows, rows.toList()))
        check(!slots.covers(14, 20, digest, rows, rows.reversed()))
        check(!slots.covers(14, 20, digest, rows, listOf(first, first)))
        val gap = listOf(first, second.copy(start = 18))
        check(!slots.covers(14, 20, digest, gap, gap))
        check(!slots.covers(14, 20, first.sourceHash, rows, rows))
    }
}
