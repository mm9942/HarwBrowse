package dev.harwbrowse

import android.webkit.WebView
import dev.harwbrowse.WebRuntime.Action
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebRuntimeTest {
    private val view by lazy { WebView(RuntimeEnvironment.getApplication()) }
    private val shadow get() = Shadow.extract<ShadowWebView>(view)
    private val url = "https://example.invalid/a"
    private var active = true
    private var revocations = 0
    private val starts = mutableListOf<String?>()

    private fun runtime(onRevoke: () -> Boolean = { true }): WebRuntime {
        view.settings.javaScriptEnabled = false
        view.settings.blockNetworkLoads = false
        return WebRuntime(view, false, { active }, { revocations++; onRevoke() }, { starts.add(it) })
    }

    @Test fun responsiveSettingsLeaveOfflineAndScriptFlagsAlone() {
        view.settings.apply {
            blockNetworkLoads = true
            javaScriptEnabled = false
            configureReadingViewport()
            assertTrue(useWideViewPort)
            assertFalse(loadWithOverviewMode)
            assertTrue(builtInZoomControls)
            assertFalse(displayZoomControls)
            assertTrue(blockNetworkLoads)
            assertFalse(javaScriptEnabled)
        }
        assertEquals(0, shadow.reloadInvocations)
    }

    @Test fun guardedNativeMoveSkipsNoHistoryAndReloadsOnlyExplicitly() {
        val engine = runtime()
        val next = "$url#part"
        shadow.pushEntryToHistory("https://private.onion/")
        shadow.pushEntryToHistory(url)
        shadow.pushEntryToHistory(next)
        assertTrue(engine.run(Action.BACK, next))
        assertEquals(url, view.url)
        assertFalse(engine.run(Action.BACK, url))
        assertTrue(engine.run(Action.FORWARD, url))
        assertEquals(next, view.url)
        assertTrue(engine.run(Action.RELOAD, next))
        assertEquals(3, revocations)
        assertEquals(listOf(url, next, null), starts)
        assertEquals(1, shadow.reloadInvocations)
        assertFalse(view.settings.javaScriptEnabled)
    }

    @Test fun blockStaleOfflineProfileDriftAndRevokedLoads() {
        val engine = runtime { active = false; true }
        shadow.pushEntryToHistory(url)
        assertTrue(engine.admits(url))
        assertFalse(engine.admits("https://private.onion"))
        assertFalse(engine.admits("http://example.invalid"))
        assertFalse(engine.run(Action.RELOAD, "$url#old"))
        view.settings.blockNetworkLoads = true
        assertFalse(engine.run(Action.RELOAD, url))
        view.settings.blockNetworkLoads = false
        view.settings.javaScriptEnabled = true
        assertFalse(engine.admits(url))
        assertFalse(engine.run(Action.RELOAD, url))
        view.settings.javaScriptEnabled = false
        assertFalse(engine.run(Action.RELOAD, url))
        assertEquals(1, revocations)
        assertTrue(starts.isEmpty())
        assertEquals(0, shadow.reloadInvocations)
    }
}
