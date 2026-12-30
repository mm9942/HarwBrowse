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

    @Test fun rendererCrashIsOwnedByTheTabAndDoesNotTriggerProcessExit() {
        val tab=Tab(RuntimeEnvironment.getApplication(),false,true,true,OriginHistory())
        val failed=object:android.webkit.RenderProcessGoneDetail() {
            override fun didCrash()=true
            override fun rendererPriorityAtExit()=0
        }
        assertTrue(tab.view.webViewClient.onRenderProcessGone(tab.view,failed))
        assertTrue(tab.rendererFailed)
        assertTrue(tab.discarded)
        assertFalse(tab.view.rendererUsable)
        assertFalse(tab.ready)
        assertFalse(tab.tryNavigate("https://example.invalid/"))
        // Provider callbacks already queued before death may still be delivered.
        tab.view.webViewClient.onPageStarted(tab.view,"https://example.invalid/",null)
        tab.view.webViewClient.doUpdateVisitedHistory(tab.view,"https://example.invalid/",true)
        assertFalse(tab.ready)
        assertTrue(tab.view.webViewClient.onRenderProcessGone(tab.view,failed))
        tab.previous()
        tab.next()
        tab.reload()
        tab.suspendUi()
        assertFalse(tab.revoke())
        tab.dispose() // idempotent; no call into the destroyed renderer
        assertFalse(tab.view.rendererUsable)
    }

    @Test fun rendererDeathWaitsForHostedViewReleaseBeforeDestruction() {
        val context=RuntimeEnvironment.getApplication()
        val tab=Tab(context,false,true,true,OriginHistory())
        val parent=android.widget.FrameLayout(context)
        parent.addView(tab.view)
        val shadow=Shadow.extract<ShadowWebView>(tab.view)
        val failed=object:android.webkit.RenderProcessGoneDetail() {
            override fun didCrash()=true
            override fun rendererPriorityAtExit()=0
        }
        assertTrue(tab.view.webViewClient.onRenderProcessGone(tab.view,failed))
        assertTrue(tab.rendererFailed);assertFalse(tab.view.rendererUsable)
        assertSame(parent,tab.view.parent);assertFalse(shadow.wasDestroyCalled())
        tab.releaseHostedView(tab.view)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(tab.view.parent);assertTrue(shadow.wasDestroyCalled())
        tab.releaseHostedView(tab.view);tab.dispose()
    }

    @Test fun preparationExceptionDoesNotCrashOrReplayReload() {
        view.settings.javaScriptEnabled=false;view.settings.blockNetworkLoads=false
        shadow.pushEntryToHistory(url)
        var failed=0
        val engine=WebRuntime(view,false,{true},{true},{throw IllegalStateException("renderer gone")},{failed++})
        assertFalse(engine.run(Action.RELOAD,url))
        assertEquals(0,shadow.reloadInvocations)
        assertEquals(1,failed)
    }

    @Test fun reentrantPreparationCannotIssueSecondNativeReload() {
        view.settings.javaScriptEnabled=false
        view.settings.blockNetworkLoads=false
        shadow.pushEntryToHistory(url)
        lateinit var engine:WebRuntime
        var preparation=0
        var failures=0
        engine=WebRuntime(view,false,{true},{true},{
            preparation++
            assertFalse(engine.run(Action.RELOAD,url))
        },{failures++})
        assertTrue(engine.run(Action.RELOAD,url))
        assertEquals(1,preparation)
        assertEquals(1,shadow.reloadInvocations)
        assertEquals(0,failures)
    }

    @Test fun invalidatedPreparationDoesNotReplayNavigation() {
        view.settings.javaScriptEnabled=false
        view.settings.blockNetworkLoads=false
        shadow.pushEntryToHistory(url)
        var failures=0
        val engine=WebRuntime(view,false,{active},{true},{active=false},{failures++})
        assertFalse(engine.run(Action.RELOAD,url))
        assertFalse(engine.run(Action.RELOAD,url))
        assertEquals(1,failures)
        assertEquals(0,shadow.reloadInvocations)
    }

    @Test fun reloadRetiresHooksBeforeInstallingNewWorldAndInvokesNativeOnce() {
        view.settings.javaScriptEnabled=false;view.settings.blockNetworkLoads=false
        shadow.pushEntryToHistory(url)
        val queue=ArrayDeque<()->Unit>()
        val order=mutableListOf<String>()
        val engine=WebRuntime(view,false,{active},{order.add("revoke");true},{})
        fun reload()=engine.enqueueReload(url,{order.add("retire");queue.addLast{order.add("remove-old-hooks")}},
            {order.add("install-new-world")},{queue.addLast(it);true})
        assertTrue(reload());assertFalse(reload())
        assertEquals(0,shadow.reloadInvocations)
        assertEquals(listOf("revoke","retire"),order)
        queue.removeFirst()();queue.removeFirst()()
        assertEquals(listOf("revoke","retire","remove-old-hooks","install-new-world"),order)
        assertEquals(1,shadow.reloadInvocations)
    }

    @Test fun actualTabReloadUsesQueuedNativeCommand() {
        val tab=Tab(RuntimeEnvironment.getApplication(),false,true,false,OriginHistory())
        val native=Shadow.extract<ShadowWebView>(tab.view)
        native.pushEntryToHistory(url);tab.address=url
        tab.reload();tab.reload()
        assertEquals(0,native.reloadInvocations)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1,native.reloadInvocations)
        tab.dispose()
    }

    @Test fun queuedReloadCannotReplayAfterNavigationOrRendererLoss() {
        view.settings.javaScriptEnabled=false;view.settings.blockNetworkLoads=false
        shadow.pushEntryToHistory(url)
        val queue=ArrayDeque<()->Unit>();var prepared=0
        val engine=WebRuntime(view,false,{active},{true},{})
        fun reload()=engine.enqueueReload(url,{},{prepared++},{queue.addLast(it);true})
        assertTrue(reload());engine.cancelPendingReload();queue.removeFirst()()
        assertEquals(0,prepared);assertEquals(0,shadow.reloadInvocations)
        assertTrue(reload());active=false;queue.removeFirst()()
        assertEquals(0,prepared);assertEquals(0,shadow.reloadInvocations)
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
