package dev.harwbrowse

import org.junit.Test

class TabOrderParityTest {
    private val a = TabRow("a", "https://a.invalid", "Alpha", 0, 2, 1, false,
        "Café Notes", "Café Notes", "Café Notes")
    private val b = a.copy(id = "b", origin = "https://b.invalid", title = "Beta", pinned = true,
        category = "CAFE\u0301   NOTES", topic = "cafe\u0301\u00a0notes", workLabel = " Café  NOTES ")

    @Test fun normalizedLabelsShareOneGroupWithoutChangingTheUserTextOrOrigin() {
        for (by in listOf(OverviewGrouping.Topic, OverviewGrouping.Work, OverviewGrouping.Category)) {
            val group = overviewGroups(listOf(a, b), by).single()
            check(group.first == "Café Notes")
            check(group.second == listOf(b, a))
        }
        check(overviewGroups(listOf(a, b), OverviewGrouping.Site).size == 2)
        check(overviewGroups(listOf(a, b), OverviewGrouping.Flat).single().first.isEmpty())
    }

    @Test fun literalFallbackNamesDoNotBecomePeersOfUnlabeledTabs() {
        val blank = a.copy(category = "", topic = "  ", workLabel = "")
        val named = b.copy(category = "Ohne Gruppe", topic = "Ohne Thema", workLabel = "Ohne Werk")
        for (by in listOf(OverviewGrouping.Topic, OverviewGrouping.Work, OverviewGrouping.Category)) {
            val groups = overviewGroups(listOf(blank, named), by)
            check(groups.map { it.second.single().id } == listOf("a", "b"))
        }
    }

    @Test fun canonicalSearchRespectsManualOrderAndDoesNotSearchAcrossFieldBoundaries() {
        val split = a.copy(id = "c", category = "Café", topic = "Notes", workLabel = "")
        val rows = listOf(a, b, split)
        fun ids(query: String) = tabGroups(rows, false, false, query, TabSort.Recent, listOf("a", "b"))
            .map { it.second.single().id }
        check(ids(" Café   NOTES ") == listOf("a", "b"))
        check(ids("beta") == listOf("b"))
        check(ids("  ") == listOf("a", "b", "c"))
    }
}
