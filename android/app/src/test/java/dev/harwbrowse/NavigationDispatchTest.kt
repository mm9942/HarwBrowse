package dev.harwbrowse

import dev.harwbrowse.NavigationResult.Refused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationDispatchTest {
    private val dispatch = NavigationDispatch()
    private val tab = EngineSlot("one", 2, 3)
    private val loads = mutableListOf<Pair<String, Boolean>>()

    private fun send(
        value: String = "https://example.invalid/path?q=1#part",
        ticket: NavigationDispatch.Ticket = dispatch.begin(tab),
        current: EngineSlot? = tab,
        ready: Boolean = true,
        busy: Boolean = false,
        newTab: Boolean = false,
        count: Int = 1,
        accepted: Boolean = true
    ) = dispatch.submit(ticket, current, value, ready, busy, newTab, count) { url, fresh ->
        loads.add(url to fresh)
        accepted
    }

    @Test fun dispatchesHttpsExactlyOnceAndPreservesAddress() {
        val ticket = dispatch.begin(tab)
        assertEquals(NavigationResult.Dispatched, send(ticket = ticket, count = 8))
        assertEquals(Refused.STALE, send(ticket = ticket))
        assertEquals(NavigationResult.Dispatched, send("example.org:8443/path", newTab = true))
        assertEquals(listOf("https://example.invalid/path?q=1#part" to false,
            "https://example.org:8443/path" to true), loads)
    }

    @Test fun noCleartextUpgradeOrOnionFallbackEvenWhenWorkerIsMissing() {
        for (address in listOf("http://example.org/path", "example.onion",
            "https://X.ONION.:443/", "https://a%2eonion", "https://user@example.org", "")) {
            assertEquals(Refused.POLICY, send(address))
            assertEquals(Refused.POLICY, send(address, ready = false))
        }
        assertTrue(loads.isEmpty())
    }

    @Test fun workerRecoveryDoesNotReplayAndOtherRefusalsNeverStart() {
        val ticket = dispatch.begin(tab)
        assertEquals(Refused.WORKER_UNAVAILABLE, send(ticket = ticket, ready = false))
        assertEquals(Refused.STALE, send(ticket = ticket))
        assertEquals(Refused.BUSY, send(busy = true))
        assertEquals(Refused.TAB_LIMIT, send(newTab = true, count = 8))
        assertTrue(loads.isEmpty())
    }

    @Test fun changedPageClosedTabAndSelectionChangeConsumeTicket() {
        for (changed in listOf(tab.copy(epoch = 3), tab.copy(revision = 4),
            tab.copy(surfaceRef = "two"), null)) {
            val ticket = dispatch.begin(tab)
            assertEquals(Refused.STALE, send(ticket = ticket, current = changed))
            assertEquals(Refused.STALE, send(ticket = ticket))
        }
        val ticket = dispatch.begin(tab)
        dispatch.invalidate()
        assertEquals(Refused.STALE, send(ticket = ticket))
        assertTrue(loads.isEmpty())
    }

    @Test fun oldDeliveryLeavesNewTicketIntactAndEngineRefusalIsFinal() {
        val old = dispatch.begin(tab)
        val latest = dispatch.begin(tab)
        assertEquals(Refused.STALE, send(ticket = old))
        assertEquals(Refused.ENGINE, send(ticket = latest, accepted = false))
        assertEquals(Refused.STALE, send(ticket = latest))
        assertEquals(1, loads.size)
    }
}
