package dev.harwbrowse

import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ActiveSessionRecoveryRetryTest {
    @Test fun deferredRestoreProtectsCheckpointAndRetriesWithCleanCandidates() = runBlocking {
        val snapshot = ActiveSessionSnapshot(true, 1, listOf(RecoveryTab("", false), RecoveryTab("", true)))
        var writes = 0
        val store = ActiveSessionPersistence({ ActiveSessionCodec.encode(snapshot) }, { writes++; true })
        check(store.load() == snapshot)
        val disposed = mutableListOf<Int>()
        var created = 0
        var fail = true
        var installs = 0
        suspend fun retry(capacity: Int) = store.retryRestoration(capacity,
            { ++created }, { id, _ -> !fail || id != 2 }, { disposed.add(it) },
            { loaded, items ->
                check(loaded == snapshot && items.size == 2)
                installs++
                true
            })
        val empty = ActiveSessionSnapshot(true, 0, emptyList())
        check(retry(1) == ActiveSessionPersistence.RestoreResult.Deferred && created == 0)
        check(!store.save(empty) && writes == 0)
        check(retry(2) == ActiveSessionPersistence.RestoreResult.Deferred)
        check(disposed == listOf(2, 1) && installs == 0)
        check(!store.save(empty) && writes == 0)
        fail = false
        check(retry(2) == ActiveSessionPersistence.RestoreResult.Ready)
        check(retry(2) == ActiveSessionPersistence.RestoreResult.Ready)
        check(installs == 1 && disposed == listOf(2, 1))
        check(store.save(empty) && writes == 1)
    }
}
