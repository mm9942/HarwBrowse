package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.tabs.TabLedger.GroupBy
import dev.harwbrowse.tabs.TabLedger.Policy.ALLOW_LAYOUT
import dev.harwbrowse.tabs.TabLedger.Sort
import dev.harwbrowse.tabs.TabLedger.State
import org.junit.Test

class TabAdoptionTest {
    private val first = DormantTab("https://library.invalid", false, "Study", "Maps", "First")
    private val other = first.copy(origin = "https://other.invalid", workLabel = "Second")

    private fun TabLedger.manual() = snapshot(GroupBy.NONE, Sort.MANUAL).groups.map { it.representative }
    private fun TabLedger.fromDisk() = checkNotNull(TabLedger.restore(save(true), true) { true })

    @Test fun savingPresentationOrderDoesNotMoveSessionRowsOrGrantUnselectedSlots() {
        val previous = TabLedger()
        previous.recordSelections(true)
        val a = previous.open(first)
        val sleeper = previous.open(other, ALLOW_LAYOUT)
        check(previous.sleep(sleeper))
        val hidden = previous.open(first.copy(workLabel = "Not selected"), ALLOW_LAYOUT)
        val b = previous.open(other)
        val approved = mutableListOf(b, a)
        val owner = TabLedger()
        check(owner.adopt(previous, approved, GroupBy.WORK, Sort.FREQUENT))
        approved.clear()
        check(owner.manual().map { it.id } == listOf(a, sleeper, hidden, b))
        check(owner.snapshot().active == b && owner.snapshot().recording)
        check(owner.manual().single { it.id == sleeper }.state == State.SLEEPING)
        val saved = owner.fromDisk()
        check(saved.manual().map { it.id } == listOf(b, a))
        check(saved.snapshot().grouping == GroupBy.WORK && saved.snapshot().sort == Sort.FREQUENT)
        check(saved.manual().all { it.visits == 0L && it.state == State.SLEEPING })
        check(owner.move(a, 1))
        check(owner.fromDisk().manual().map { it.id } == listOf(a, b))
    }

    @Test fun invalidApprovalLeavesBothLedgersAndPendingWakeUntouched() {
        val previous = TabLedger()
        val live = previous.open(first)
        val asleep = previous.open(other)
        check(previous.sleep(asleep))
        val ticket = checkNotNull(previous.beginWake(asleep))
        val owner = TabLedger()
        check(owner.appendSleeping(first))
        val before = owner.snapshot()
        for (selection in listOf(emptyList(), listOf(live, live), listOf(asleep), listOf(TabLedger.Id()))) {
            check(!owner.adopt(previous, selection, GroupBy.TOPIC, Sort.RECENT))
            check(owner.snapshot() == before)
        }
        check(previous.finishWake(ticket, true))
    }

    @Test fun restoredCopyKeepsLiveEngineIdentityAndCancelsBothObsoleteWakes() {
        val previous = TabLedger()
        val live = previous.open(first, ALLOW_LAYOUT)
        val owner = previous.fromDisk()
        val targetTicket = checkNotNull(owner.beginWake(live))
        check(previous.update(live, other))
        val old = previous.open(first)
        check(previous.sleep(old))
        val sourceTicket = checkNotNull(previous.beginWake(old))
        check(owner.adopt(previous, null, GroupBy.NONE, Sort.MANUAL))
        check(!owner.finishWake(targetTicket, true))
        check(!previous.finishWake(sourceTicket, true))
        check(owner.snapshot().active == live)
        val rows = owner.manual()
        check(rows.size == 2 && rows.none { it.id == old })
        check(rows.single { it.id == live }.layout == other)
        val copy = rows.single { it.state == State.SLEEPING }
        check(copy.id != live && copy.layout == first)
    }

    @Test fun fullSleepingListRejectsNewSleepWithoutDisplacingActiveTab() {
        val ledger = TabLedger()
        val live = ledger.open(first)
        repeat(32) { check(ledger.appendSleeping(other)) }
        check(!ledger.sleep(live))
        check(!ledger.appendSleeping(first))
        check(ledger.snapshot().active == live)
        check(ledger.close(ledger.manual().last().id))
        check(ledger.sleep(live))
        check(ledger.snapshot().active == null)
    }

    @Test fun forgettingOneOriginClearsLiveAndSleepingRanksWithoutChangingTheCopy() {
        val previous = TabLedger()
        previous.recordSelections(true)
        val a = previous.open(first)
        val b = previous.open(first.copy(workLabel = "Separate"))
        val c = previous.open(other)
        val owner = TabLedger()
        check(owner.adopt(previous, listOf(a, b, c), GroupBy.CATEGORY, Sort.RECENT))
        check(owner.sleep(b))
        val checkpoint = owner.save(true)
        owner.forgetOrigin(first.origin)
        val rows = owner.manual()
        check(rows.filter { it.id == a || it.id == b }.all { it.visits == 0L && it.lastSelected == 0L })
        check(rows.single { it.id == c }.visits == 1L)
        check(owner.snapshot().active == c && owner.snapshot().recording)
        check(owner.save(true) == checkpoint)
    }
}
