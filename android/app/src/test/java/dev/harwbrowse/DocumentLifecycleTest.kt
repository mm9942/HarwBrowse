package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class DocumentLifecycleTest {
    private val page = DocumentLifecycle()
    private val first = "https://example.invalid:8443/a?q=private"
    private val second = "https://other.invalid/b"

    @Test fun finishAloneCannotCommitAndCommitCreditsOnlyOriginOnce() {
        assertTrue(page.start(first))
        assertTrue(page.finish(first, first))
        assertFalse(page.ready)
        assertNull(page.origin)
        assertEquals("https://example.invalid:8443", page.commit(first, first))
        assertTrue(page.ready)
        assertNull(page.commit(first, first))
        assertFalse(page.finish(first, first))
    }

    @Test fun navigationAndRedirectInvalidateOldCallbacks() {
        page.start(first)
        page.invalidate()
        assertNull(page.commit(first, first))
        page.start(second)
        assertFalse(page.error(first))
        assertNull(page.commit(first, first))
        assertNull(page.commit(second, first))
        assertFalse(page.finish(first, second))
        assertEquals("https://other.invalid", page.commit(second, second))
        assertFalse(page.ready)
        assertTrue(page.finish(second, second))
        assertTrue(page.ready)
    }

    @Test fun failureDeniedStartAndCloseNeverBecomeReadyOnFinish() {
        page.start(first)
        page.commit(first, first)
        assertTrue(page.error(first))
        assertFalse(page.finish(first, first))
        assertNull(page.origin)
        for (url in listOf("http://example.invalid", "https://x.onion", "data:text/plain,a")) {
            assertFalse(page.start(url))
            assertNull(page.commit(url, url))
            assertFalse(page.finish(url, url))
        }
        page.close()
        assertFalse(page.start(first))
        assertFalse(page.ready)
    }

    @Test fun historyReplacementKeepsSameOriginWithoutAnotherCommit() {
        page.start(first)
        page.commit(first, first)
        page.finish(first, first)
        assertFalse(page.history(second, second))
        assertFalse(page.history(first, second))
        val fragment = "$first#section"
        assertTrue(page.history(fragment, fragment))
        assertNull(page.commit(fragment, fragment))
        assertTrue(page.ready)
    }

    @Test fun fragmentTraversalResumesOnlyAfterMatchingHistoryWithoutNewCommit() {
        page.start(first)
        page.commit(first, first)
        page.finish(first, first)
        val section = "$first#two"
        page.prepare(section)
        assertFalse(page.ready)
        assertFalse(page.history(section, first))
        assertFalse(page.history(first, first))
        assertTrue(page.history(section, section))
        assertTrue(page.ready)
        assertNull(page.commit(section, section))
        page.prepare(first)
        assertTrue(page.history(first, first))
        assertTrue(page.ready)
        page.prepare(null)
        assertFalse(page.history(first, first))
        assertFalse(page.ready)
    }

    @Test fun changedPathOrFailedFragmentCannotRestoreReadiness() {
        page.start(first)
        page.commit(first, first)
        page.finish(first, first)
        val other = "https://example.invalid:8443/b#two"
        page.prepare(other)
        assertFalse(page.history(other, other))
        assertFalse(page.ready)
        page.start(other)
        page.commit(other, other)
        page.finish(other, other)
        val section = "https://example.invalid:8443/b#three"
        page.prepare(section)
        assertTrue(page.error(section))
        assertFalse(page.history(section, section))
        assertFalse(page.ready)
    }

    private val route = "https://example.invalid:8443/reader?page=2"

    private fun pushRoute() {
        assertTrue(page.start(first))
        assertTrue(page.history(first, first, 5))
        assertEquals("https://example.invalid:8443", page.commit(first, first))
        assertTrue(page.history(route, route, 6))
        assertFalse(page.ready)
    }

    @Test fun historyBetweenCommitAndFinishKeepsTheOriginalLoadIdentity() {
        pushRoute()
        assertFalse(page.finish(first, first))
        assertFalse(page.finish(second, route))
        assertTrue(page.finish(first, route))
        assertTrue(page.ready)
        assertNull(page.commit(route, route))
        assertFalse(page.finish(route, route))
    }

    @Test fun nativeTraversalOfObservedPositionsResumesWithoutGrantOrCommit() {
        pushRoute()
        assertTrue(page.finish(route, route))
        page.prepare(first, traversal = true)
        assertFalse(page.ready)
        assertNull(page.origin)
        assertFalse(page.history(first, route, 5))
        assertTrue(page.history(first, first, 5))
        assertTrue(page.ready)
        assertNull(page.commit(first, first))
        page.prepare(route, traversal = true)
        assertTrue(page.history(route, route, 6))
        assertTrue(page.ready)
        assertNull(page.commit(route, route))
    }

    @Test fun typedLoadCannotInheritEvenAnObservedPosition() {
        pushRoute()
        page.finish(first, route)
        page.prepare(first)
        assertFalse(page.history(first, first, 5))
        assertFalse(page.ready)
    }

    @Test fun unknownOrUnchangedPositionConsumesTraversalWithoutRestoring() {
        for (index in listOf(-1, 4, 6, 7)) {
            pushRoute()
            page.finish(first, route)
            page.prepare(first, traversal = true)
            assertFalse(page.history(first, first, index))
            assertFalse(page.history(first, first, 5))
            assertFalse(page.ready)
        }
    }

    @Test fun crossOriginAndSupersededTraversalCannotRestoreReadiness() {
        pushRoute()
        page.finish(first, route)
        page.prepare(second, traversal = true)
        assertFalse(page.history(second, second, 5))
        pushRoute()
        page.finish(first, route)
        page.prepare(first, traversal = true)
        assertTrue(page.start(second))
        assertFalse(page.history(first, first, 5))
        assertFalse(page.finish(first, second))
        assertFalse(page.ready)
    }

    @Test fun failureOfOriginalLoadAfterPushRemainsTerminal() {
        pushRoute()
        assertTrue(page.error(first))
        assertFalse(page.finish(first, route))
        assertFalse(page.history(route, route, 6))
        assertFalse(page.ready)
    }

    @Test fun identicalUrlMovingToANewPositionDisplacesTheCurrentLease() {
        assertTrue(page.start(first))
        assertTrue(page.history(first,first,7))
        assertEquals("https://example.invalid:8443",page.commit(first,first))
        assertTrue(page.finish(first,first))
        assertFalse(page.displacesCapture(first,first,7,true))
        assertTrue(page.displacesCapture(first,first,8,true))
        assertTrue(page.displacesCapture(first,first,8,false))
        assertFalse(page.displacesCapture(first,second,8,true))
        assertTrue(page.history(first,first,8))
        assertFalse(page.displacesCapture(first,first,8,true))
        assertTrue(page.displacesCapture(first,first,7,true))
    }

    @Test fun unknownHistoryPositionIsNeverEvidenceForAnActiveGrant() {
        assertTrue(page.start(first))
        assertEquals("https://example.invalid:8443",page.commit(first,first))
        assertTrue(page.finish(first,first))
        assertFalse(page.displacesCapture(first,first,5,false))
        assertTrue(page.displacesCapture(first,first,5,true))
        assertTrue(page.history(first,first,5))
        assertTrue(page.displacesCapture(first,first,-1,true))
        assertFalse(page.displacesCapture(first,first,-1,false))
    }

    @Test fun displayReadyIsNotACommitOrPermissionToReadAnSpaTarget() {
        val route="https://example.invalid:8443/part"
        assertTrue(page.start(first))
        assertFalse(page.offersSeparateVisit(first,first,null))
        assertEquals("https://example.invalid:8443",page.commit(first,first))
        assertTrue(page.finish(first,first))
        assertFalse(page.offersSeparateVisit(first,first,first))
        assertTrue(page.displacesCapture(route,route,8,true))
        assertTrue(page.history(route,route,8))
        assertTrue(page.offersSeparateVisit(route,route,null))
        assertNull(page.commit(route,route))
        assertFalse(page.offersSeparateVisit(route,first,null))
        assertFalse(page.offersSeparateVisit(second,second,null))
        page.close()
        assertFalse(page.offersSeparateVisit(route,route,null))
    }

    @Test fun duplicateHistoryUrlStillRequiresExplicitTraversalToAnotherPosition() {
        page.start(first)
        page.history(first, first, 0)
        page.commit(first, first)
        page.finish(first, first)
        page.history(first, first, 1)
        page.prepare(first, traversal = true)
        assertTrue(page.history(first, first, 0))
        assertTrue(page.ready)
        page.prepare(first)
        assertFalse(page.history(first, first, 0))
        assertFalse(page.ready)
    }
}
