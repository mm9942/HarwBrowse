package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class PrivacyDataClearerTest {
    private val site = PrivacySite.parse("shop.example:8443")!!

    @Test fun privacySnapshotRequiresSameOriginAndLivePolicy() {
        val live = SitePrivacySnapshot(site,true,false,true)
        assertTrue(live.sameAs(SitePrivacySnapshot(PrivacySite.parse("shop.example:8443")!!,true,false,true)))
        assertFalse(live.sameAs(live.copy(site=PrivacySite.parse("shop.example")!!)))
        assertFalse(live.sameAs(live.copy(site=PrivacySite.parse("other.example:8443")!!)))
        assertFalse(live.sameAs(live.copy(verifiedHttps=false)))
        assertFalse(live.sameAs(live.copy(thirdPartyCookies=null)))
        assertFalse(live.sameAs(live.copy(scripts=false)))
    }

    @Test fun siteScopeCannotFallBackToProfile() {
        for (kind in Erase.entries) {
            assertThrows(IllegalArgumentException::class.java) {
                EraseRequest(kind, if (kind.scoped) null else site)
            }
        }
        val domain = EraseRequest(Erase.Domain, site).confirmation()
        assertTrue(domain.contains("shop.example"))
        assertTrue(domain.contains("Subdomains"))
        assertTrue(domain.contains("partitionierter"))
        assertTrue(EraseRequest(Erase.Location, site).confirmation().contains(site.origin))
    }

    @Test fun slowDeletionCannotOverlapAndLateSignalsAreIgnored() {
        val timers = mutableListOf<Runnable>()
        val callbacks = mutableListOf<(Boolean) -> Unit>()
        val reports = mutableListOf<ClearResult>()
        val clearer = PrivacyDataClearer(
            schedule = { timers.add(it) },
            start = { _, done -> callbacks.add(done) }
        )
        fun begin() = clearer.erase(EraseRequest(Erase.Cookies)) { reports.add(it) }
        assertTrue(begin())
        timers.first().run()
        assertFalse(begin())
        callbacks.first()(true)
        assertTrue(begin())
        callbacks.first()(false)
        timers.first().run()
        assertFalse(begin())
        callbacks.last()(true)
        assertEquals(listOf(ClearResult.WAITING, ClearResult.COMPLETED,
            ClearResult.COMPLETED), reports)
    }

    @Test fun failedAndUnsupportedAttemptsCannotReplaceNewerResults() {
        val reports = mutableListOf<ClearResult>()
        var old: ((Boolean) -> Unit)? = null
        val clearer = PrivacyDataClearer(
            schedule = { true },
            start = { request, done ->
                when (request.kind) {
                    Erase.Sites -> throw UnsupportedOperationException()
                    Erase.Location -> done(false)
                    else -> {
                        old = done
                        throw SecurityException()
                    }
                }
            }
        )
        assertTrue(clearer.erase(EraseRequest(Erase.Cookies)) { reports.add(it) })
        assertTrue(clearer.erase(EraseRequest(Erase.Sites)) { reports.add(it) })
        old!!(true)
        assertTrue(clearer.erase(EraseRequest(Erase.Location, site)) { reports.add(it) })
        assertEquals(listOf(ClearResult.UNCONFIRMED, ClearResult.UNSUPPORTED,
            ClearResult.UNCONFIRMED), reports)
    }

    @Test fun unavailableSchedulerDoesNotBeginDeletion() {
        val clearer = PrivacyDataClearer(
            schedule = { false },
            start = { _, _ -> fail("Deletion must not start") }
        )
        var result: ClearResult? = null
        clearer.erase(EraseRequest(Erase.Domain, site)) { result = it }
        assertEquals(ClearResult.UNCONFIRMED, result)
    }

    @Test fun missingLocationReadbackDoesNotBlockDeletionOrFinishAnotherRequest() {
        val timers = mutableListOf<Runnable>()
        val callbacks = mutableListOf<(Boolean) -> Unit>()
        val reports = mutableListOf<ClearResult>()
        val clearer = PrivacyDataClearer(
            schedule = { timers.add(it) },
            start = { _, done -> callbacks.add(done) }
        )
        assertTrue(clearer.erase(EraseRequest(Erase.Location, site)) { reports.add(it) })
        timers.first().run()
        assertEquals(listOf(ClearResult.UNCONFIRMED), reports)
        assertTrue(clearer.erase(EraseRequest(Erase.Domain, site)) { reports.add(it) })
        callbacks.first()(true)
        timers.first().run()
        assertEquals(listOf(ClearResult.UNCONFIRMED), reports)
        assertFalse(clearer.erase(EraseRequest(Erase.Sites)) { fail("Overlapping deletion") })
        timers.last().run()
        callbacks.last()(true)
        assertEquals(listOf(ClearResult.UNCONFIRMED, ClearResult.WAITING, ClearResult.COMPLETED), reports)
    }
}
