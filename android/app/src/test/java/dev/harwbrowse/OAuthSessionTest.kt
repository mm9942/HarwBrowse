package dev.harwbrowse

import dev.harwbrowse.account.*
import dev.harwbrowse.siwc.*
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OAuthSessionTest {
    @Test fun sessionIsBoundToOneAttemptAndSurvivesUiObserverReplacement() {
        val tracker = OAuthProgressTracker()
        val first = requireNotNull(tracker.begin())
        assertNull(tracker.begin())
        assertTrue(tracker.advance(first, SiwcStage.ListenerReady))
        assertTrue(tracker.advance(first, SiwcStage.BrowserOpened))
        // A newly attached UI reads the same live state. It has no authority to finish it.
        val snapshot = tracker.state.value
        assertEquals(first, snapshot.id)
        assertEquals(SiwcStage.BrowserOpened, snapshot.stage)
        assertTrue(snapshot.active)
        assertFalse(tracker.advance(first, SiwcStage.ListenerReady))
        assertTrue(tracker.finish(first, AccountIssue.Timeout))
        val second = requireNotNull(tracker.begin())
        assertNotEquals(first, second)
        assertFalse(tracker.advance(first, SiwcStage.CallbackReceived))
        assertFalse(tracker.finish(first, null))
        assertTrue(tracker.state.value.active)
        assertTrue(tracker.finish(second, null))
        assertEquals(AccountIssue.InvalidResponse, tracker.state.value.issue)
    }

    @Test fun actualLoopbackListenerRejectsWrongStateAndReceivesRealLocalCallback() = runBlocking {
        openLoopbackListener().use { listener ->
            assertTrue(listener.inetAddress.isLoopbackAddress)
            assertEquals("127.0.0.1", listener.inetAddress.hostAddress)
            val attempt = SiwcAttempt(listener.localPort, "urn:uuid:00000000-0000-4000-8000-000000000001", null)
            val rejected = java.util.concurrent.atomic.AtomicInteger()
            val waiting = async(Dispatchers.IO) {
                awaitLoopbackCallback(listener, attempt, 5_000) { rejected.incrementAndGet() }
            }
            fun get(path: String): String = Socket("127.0.0.1", listener.localPort).use { client ->
                client.soTimeout = 2_000
                client.getOutputStream().write(("GET $path HTTP/1.1\r\nHost: 127.0.0.1:${listener.localPort}\r\nConnection: close\r\n\r\n").toByteArray())
                client.getInputStream().bufferedReader().readText()
            }
            assertTrue(get("/auth/callback?state=wrong&code=sample&client_id=oaiapp_sample").startsWith("HTTP/1.1 400"))
            val response = get("/auth/callback?state=${attempt.state}&code=synthetic-code&client_id=oaiapp_sample")
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertFalse(response.contains("synthetic-code"))
            val result = waiting.await() as SiwcCallback.Code
            assertEquals("synthetic-code", result.code)
            assertEquals("oaiapp_sample", result.clientId)
            assertEquals(1, rejected.get())
        }
        Unit
    }

    @Test fun listenerTimesOutAndClosesWithoutAcceptingAnything() = runBlocking {
        val listener = openLoopbackListener()
        val failure = runCatching {
            listener.use { awaitLoopbackCallback(it, SiwcAttempt(it.localPort,
                "urn:uuid:00000000-0000-4000-8000-000000000001", null), 100) }
        }.exceptionOrNull() as SiwcFailure
        assertEquals(SiwcFailureKind.CallbackTimeout, failure.kind)
        assertTrue(listener.isClosed)
    }
}
