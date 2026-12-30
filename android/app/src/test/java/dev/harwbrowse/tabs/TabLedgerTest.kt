package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.tabs.TabLedger.GroupBy
import dev.harwbrowse.tabs.TabLedger.Policy.ALLOW_LAYOUT
import dev.harwbrowse.tabs.TabLedger.Sort
import dev.harwbrowse.tabs.TabLedger.State
import org.junit.Test

class TabLedgerTest {
    private val page = DormantTab("https://library.invalid", false, "", "", "First")
    private val other = page.copy(origin = "https://other.invalid", workLabel = "Other")

    @Test fun activeOlderChildSurvivesReorderingAndSleepingSiblingIsIndependent() {
        val ledger = TabLedger()
        val first = ledger.open(page)
        val second = ledger.open(page.copy(workLabel = "Second"))
        val third = ledger.open(other)
        check(ledger.activate(first))
        check(ledger.move(second, 0))
        val group = ledger.snapshot().groups.first()
        check(group.id.key == "domain/library.invalid")
        check(group.representative.id == first)
        check(group.children.map { it.id } == listOf(second, first))
        check(ledger.sleep(second))
        check(!ledger.activate(second))
        check(!ledger.update(second, other))
        check(ledger.close(first))
        check(ledger.snapshot().active == third)
        check(ledger.close(third))
        check(ledger.snapshot().active == null)
        check(ledger.snapshot().groups.single().id == group.id)
        check(ledger.woke(second))
        check(ledger.snapshot().active == second)
        check(ledger.close(second))
        check(!ledger.woke(second))
        check(ledger.snapshot().groups.isEmpty())
    }

    @Test fun historyDeletionStopsRecordingWithoutDeletingLayoutOrSelection() {
        val ledger = TabLedger()
        ledger.recordSelections(true)
        val a = ledger.open(page)
        val b = ledger.open(other)
        val c = ledger.open(page.copy(workLabel = "Second"))
        ledger.activate(b)
        ledger.activate(a)
        ledger.activate(b)
        ledger.activate(c)
        ledger.activate(b)
        check(ledger.snapshot(sort = Sort.RECENT).groups.first().representative.id == b)
        ledger.activate(a)
        check(ledger.snapshot(sort = Sort.FREQUENT).groups.first().children.size == 2)
        check(ledger.snapshot(GroupBy.NONE, Sort.FREQUENT).groups.first().representative.id == b)
        check(ledger.pin(c, true))
        check(ledger.move(b, 0))
        ledger.clearHistory()
        check(ledger.snapshot().active == a)
        ledger.activate(b)
        val view = ledger.snapshot(GroupBy.NONE, Sort.RECENT)
        check(!view.recording)
        check(view.groups.map { it.representative.id } == listOf(c, b, a))
        check(view.groups.all { it.representative.visits == 0L && it.representative.lastSelected == 0L })
        check(ledger.snapshot(query = "SECOND").groups.single().representative.id == c)
        check(ledger.snapshot().active == b)
    }

    @Test fun onlyExplicitLayoutsRoundTripInManualOrderWithoutSessionState() {
        val ledger = TabLedger()
        ledger.recordSelections(true)
        val a = ledger.open(page, ALLOW_LAYOUT)
        val b = ledger.open(page.copy(workLabel = "Second"), ALLOW_LAYOUT)
        ledger.open(other)
        ledger.open(page.copy(origin = "https://library.invalid/path?secret"), ALLOW_LAYOUT)
        ledger.pin(a, true)
        ledger.move(b, 0)
        check(ledger.save(false).isEmpty())
        val fields = ledger.save(true)
        check(fields.none { "other.invalid" in it || "secret" in it })
        val restored = checkNotNull(TabLedger.restore(fields, true) { true })
        check(restored.snapshot().active == null)
        check(restored.save(true) == fields)
        val children = restored.snapshot().groups.single().children
        check(children.map { it.id } == listOf(a, b))
        check(children.all { it.state == State.SLEEPING && it.visits == 0L &&
            it.lastSelected == 0L && it.preview == TabLedger.Preview.NEUTRAL })
        restored.pin(a, false)
        check(restored.snapshot().groups.single().children.map { it.id } == listOf(b, a))
        check(TabLedger.restore(fields, true) { false }?.snapshot()?.groups?.isEmpty() == true)
        check(TabLedger.restore(fields, false) { true }?.snapshot()?.groups?.isEmpty() == true)
        check(TabLedger.restore(fields.dropLast(1), true) { true } == null)
        check(TabLedger.restore(fields + fields.drop(1), true) { true } == null)
    }

    @Test fun navigationRevokesPersistenceAndInvalidOriginsStaySeparate() {
        val ledger = TabLedger()
        val id = ledger.open(page, ALLOW_LAYOUT)
        check(ledger.save(true).isNotEmpty())
        check(ledger.update(id, other))
        check(ledger.save(true).isEmpty())
        val unknown = page.copy(origin = "")
        val blank = ledger.open(unknown)
        ledger.open(unknown)
        check(ledger.snapshot().groups.size == 3)
        check(!ledger.sleep(blank))
        check(ledger.sleep(id))
        check(ledger.close(id))
        check(!ledger.update(id, page, ALLOW_LAYOUT))
    }
}
