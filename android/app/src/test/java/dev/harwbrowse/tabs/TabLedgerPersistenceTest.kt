package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.tabs.TabLedger.Policy.ALLOW_LAYOUT
import kotlinx.coroutines.runBlocking
import org.junit.Test

class TabLedgerPersistenceTest {
    private class FakeStore : TabLedgerPersistence.Store {
        override val gate = TabLedgerPersistence.Gate()
        var fields: List<String>? = emptyList()
        var reads = 0
        var writes = 0
        var deletes = 0
        var saveSucceeds = true
        var deleteSucceeds = true

        override fun read(): List<String>? {
            reads++
            return fields
        }

        override fun save(fields: List<String>): Boolean {
            writes++
            if (!saveSucceeds) return false
            this.fields = fields.toList()
            return true
        }

        override fun delete(): Boolean {
            deletes++
            if (deleteSucceeds) fields = emptyList()
            return deleteSucceeds
        }
    }

    private val page = DormantTab("https://library.invalid", false, "", "", "First")

    @Test fun disabledDoesNoIoAndEmptySaveDeletes() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        check(!adapter.save(TabLedger()))
        check(store.reads == 0 && store.writes == 0 && store.deletes == 0)
        val ledger = checkNotNull(adapter.enable { true })
        val id = ledger.open(page, ALLOW_LAYOUT)
        check(adapter.save(ledger))
        check(store.writes == 1)
        check(ledger.close(id))
        check(adapter.save(ledger))
        check(store.deletes == 1 && store.fields == emptyList<String>())
    }

    @Test fun freshAdapterRestoresOrderedSleepingSlotsAndRechecksPolicy() = runBlocking {
        val store = FakeStore()
        val writer = TabLedgerPersistence(store)
        val ledger = checkNotNull(writer.enable { true })
        ledger.recordSelections(true)
        val first = ledger.open(page, ALLOW_LAYOUT)
        val second = ledger.open(page.copy(workLabel = "Second"), ALLOW_LAYOUT)
        ledger.open(page.copy(workLabel = "Session only"))
        check(ledger.move(second, 0))
        check(writer.save(ledger))
        check("Session only" !in checkNotNull(store.fields))
        val restored = checkNotNull(TabLedgerPersistence(store).enable { true })
        val view = restored.snapshot()
        val rows = view.groups.single().children
        check(rows.map { it.id } == listOf(second, first))
        check(rows.all { it.state == TabLedger.State.SLEEPING && it.visits == 0L })
        check(view.active == null && !view.recording)
        val filtered = checkNotNull(TabLedgerPersistence(store).enable { it.workLabel == "First" })
        check(store.fields == filtered.save(true))
        check(filtered.snapshot().groups.single().children.single().id == first)
    }

    @Test fun changingConsentFiltersBeforeWriteAndPurgesLastEligibleEntry() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        var allowed = true
        val ledger = checkNotNull(adapter.enable { allowed && it.workLabel == "First" })
        ledger.open(page, ALLOW_LAYOUT)
        ledger.open(page.copy(workLabel = "Excluded"), ALLOW_LAYOUT)
        ledger.open(page.copy(origin = "https://library.invalid/path?secret"), ALLOW_LAYOUT)
        check(adapter.save(ledger))
        check(checkNotNull(store.fields).none { "secret" in it || "Excluded" in it })
        check(store.writes == 1)
        allowed = false
        check(adapter.save(ledger))
        check(store.deletes == 1 && store.fields == emptyList<String>())
    }

    @Test fun unreadableOrMalformedRecordsBlockWritesUntilExplicitDeletion() = runBlocking {
        for (bad in listOf(null, listOf("tab-ledger-1", "truncated"))) {
            val store = FakeStore().apply { fields = bad }
            val adapter = TabLedgerPersistence(store)
            check(adapter.enable { true } == null)
            check(!adapter.save(TabLedger()))
            check(store.fields == bad && store.writes == 0 && store.deletes == 0)
            check(adapter.disable())
            check(store.deletes == 1 && store.fields == emptyList<String>())
        }
    }

    @Test fun failedDisableStopsWritesAndDeletionCanBeRetried() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        val ledger = checkNotNull(adapter.enable { true })
        ledger.open(page, ALLOW_LAYOUT)
        check(adapter.save(ledger))
        store.deleteSucceeds = false
        check(!adapter.disable())
        check(!adapter.save(ledger))
        check(store.writes == 1 && store.deletes == 1)
        store.deleteSucceeds = true
        check(adapter.disable())
        check(store.deletes == 2 && store.fields == emptyList<String>())
        check(!adapter.save(ledger))
    }

    @Test fun revocationPrunesDiskWithoutReplayingOrSavingUnsavedChanges() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        val ledger = checkNotNull(adapter.enable { true })
        val first = ledger.open(page, ALLOW_LAYOUT)
        ledger.open(page.copy(workLabel = "Denied"), ALLOW_LAYOUT)
        val third = ledger.open(page.copy(workLabel = "Third"), ALLOW_LAYOUT)
        check(ledger.move(third, 0))
        check(adapter.save(ledger))
        check(ledger.close(first))
        ledger.open(page.copy(workLabel = "Unsaved"), ALLOW_LAYOUT)
        val before = ledger.snapshot()
        check(adapter.revokeDisallowed { it.workLabel != "Denied" })
        val disk = checkNotNull(TabLedger.restore(checkNotNull(store.fields), true) { true })
        check(disk.snapshot().groups.single().children.map { it.id } == listOf(third, first))
        check(ledger.snapshot() == before)
        check(adapter.revokeDisallowed { it.workLabel != "Denied" })
        check(store.writes == 2 && store.deletes == 0)
        check(adapter.save(ledger))
        check("Denied" !in checkNotNull(store.fields))
        check(adapter.revokeDisallowed { false })
        check(store.deletes == 1 && store.fields == emptyList<String>())
    }

    @Test fun explicitPruneWhileDisabledDoesNotGrantWriteAccess() = runBlocking {
        val store = FakeStore()
        val ledger = TabLedger()
        ledger.open(page, ALLOW_LAYOUT)
        store.fields = ledger.save(true)
        val adapter = TabLedgerPersistence(store)
        check(adapter.revokeDisallowed { false })
        check(store.deletes == 1)
        check(!adapter.save(ledger))
        check(store.writes == 0)
    }

    @Test fun uncertainPolicyOrCorruptRecordNeverCausesPartialDeletion() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        val ledger = checkNotNull(adapter.enable { true })
        ledger.open(page, ALLOW_LAYOUT)
        ledger.open(page.copy(workLabel = "Unknown"), ALLOW_LAYOUT)
        check(adapter.save(ledger))
        val original = store.fields
        check(!adapter.revokeDisallowed { if (it.workLabel == "Unknown") null else false })
        check(!adapter.save(ledger))
        check(store.fields == original)
        val failure = runCatching { adapter.revokeDisallowed { error("policy unavailable") } }
        check(failure.exceptionOrNull() is IllegalStateException)
        check(store.fields == original)
        store.fields = checkNotNull(original).dropLast(1)
        check(!adapter.revokeDisallowed { false })
        store.fields = null
        check(!adapter.revokeDisallowed { false })
        check(store.writes == 1 && store.deletes == 0)
    }

    @Test fun failedPruneFencesWritesAndOldLedgerCannotReplaceNewOwner() = runBlocking {
        val store = FakeStore()
        val adapter = TabLedgerPersistence(store)
        val ledger = checkNotNull(adapter.enable { true })
        ledger.open(page, ALLOW_LAYOUT)
        ledger.open(page.copy(workLabel = "Denied"), ALLOW_LAYOUT)
        check(adapter.save(ledger))
        store.saveSucceeds = false
        check(!adapter.revokeDisallowed { it.workLabel != "Denied" })
        check(!adapter.save(ledger))
        store.saveSucceeds = true
        check(adapter.revokeDisallowed { it.workLabel != "Denied" })
        check(!adapter.save(ledger))
        val replacement = checkNotNull(adapter.enable { true })
        check(!adapter.save(ledger))
        check(adapter.save(replacement))
        store.deleteSucceeds = false
        check(!adapter.revokeDisallowed { false })
        check(!adapter.save(replacement))
    }

    @Test fun newOwnerFencesStaleSavesAndLateReleaseDoesNotDeleteOrDisableIt() = runBlocking {
        val store = FakeStore()
        val first = TabLedgerPersistence(store)
        val old = checkNotNull(first.enable { true })
        val id = old.open(page.copy(topic = "Study"), ALLOW_LAYOUT)
        old.organize(TabLedger.GroupBy.TOPIC, TabLedger.Sort.FREQUENT)
        check(first.save(old))
        check(old.sleep(id))
        val staleWake = checkNotNull(old.beginWake(id))
        val second = TabLedgerPersistence(store)
        val restored = checkNotNull(second.enable { true })
        check(restored.snapshot().grouping == TabLedger.GroupBy.TOPIC)
        check(restored.snapshot().sort == TabLedger.Sort.FREQUENT)
        check(!old.finishWake(staleWake, true))
        check(!first.save(old))
        val pending = checkNotNull(restored.beginWake(id))
        val reads = store.reads
        check(!first.disable())
        check(!first.revokeDisallowed { false })
        check(store.reads == reads && store.deletes == 0)
        first.release()
        check(restored.snapshot().waking == id)
        check(second.save(restored))
        second.release()
        check(!restored.finishWake(pending, true))
        check(!second.save(restored))
        check(store.deletes == 0 && store.writes == 2)
    }

    @Test fun unknownViewDoesNotOverwriteVaultAndLegacyReadDoesNotUpgrade() = runBlocking {
        val store = FakeStore()
        val ledger = TabLedger()
        ledger.open(page, ALLOW_LAYOUT)
        val original = ledger.save(true)
        check(original.first() == "tab-ledger-1")
        store.fields = original
        val adapter = TabLedgerPersistence(store)
        checkNotNull(adapter.enable { true })
        check(store.fields == original && store.writes == 0)
        val invalid = listOf("tab-ledger-2", "TOPIC", "unknown") + original.drop(1)
        store.fields = invalid
        check(adapter.enable { true } == null)
        check(store.fields == invalid && store.writes == 0 && store.deletes == 0)
    }
}
