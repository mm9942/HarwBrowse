package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.tabs.TabLedger.Policy.ALLOW_LAYOUT
import org.junit.Test

class TabLifecycleTest {
    private val page = DormantTab("https://library.invalid", false, "", "", "First")

    @Test fun retryAndDuplicateCompletionCannotActivateTheWrongEngine() {
        val ledger = TabLedger()
        val id = ledger.open(page)
        check(ledger.sleep(id))
        val stale = checkNotNull(ledger.beginWake(id))
        val latest = checkNotNull(ledger.beginWake(id))
        check(stale.origin == page.origin && ledger.snapshot().waking == id)
        check(!ledger.finishWake(stale, true))
        check(ledger.snapshot().groups.single().representative.state == TabLedger.State.SLEEPING)
        check(ledger.finishWake(latest, true))
        check(!ledger.finishWake(latest, true))
        check(ledger.snapshot().active == id && ledger.snapshot().waking == null)
    }

    @Test fun failedWakeReselectionAndCloseKeepTheLoadedSiblingActive() {
        val ledger = TabLedger()
        val first = ledger.open(page)
        val other = ledger.open(page.copy(workLabel = "Other"))
        check(ledger.sleep(first))
        val failed = checkNotNull(ledger.beginWake(first))
        check(!ledger.finishWake(failed, false))
        check(ledger.snapshot().active == other && ledger.snapshot().waking == null)
        val stale = checkNotNull(ledger.beginWake(first))
        check(ledger.activate(other))
        check(!ledger.finishWake(stale, true))
        val closed = checkNotNull(ledger.beginWake(first))
        check(ledger.close(first))
        check(!ledger.finishWake(closed, true))
        check(ledger.snapshot().groups.single().children.single().id == other)
        check(ledger.snapshot().active == other)
    }

    @Test fun historyClearAndRestoreDoNotReplayPendingWakesOrCounts() {
        val ledger = TabLedger()
        ledger.recordSelections(true)
        val id = ledger.open(page, ALLOW_LAYOUT)
        check(ledger.sleep(id))
        val old = checkNotNull(ledger.beginWake(id))
        ledger.clearHistory()
        val restored = checkNotNull(TabLedger.restore(ledger.save(true), true) { true })
        val current = checkNotNull(restored.beginWake(id))
        check(!restored.finishWake(old, true))
        check(restored.finishWake(current, true))
        val row = restored.snapshot().groups.single().representative
        check(row.id == id && row.visits == 0L && row.lastSelected == 0L)
        check(!restored.snapshot().recording)
    }
}
