package dev.harwbrowse

import android.view.View
import android.view.ViewGroup
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.ServiceWorkerWebSettings
import android.webkit.WebView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.harwbrowse.WorkerStartup.Status
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

// This shadow is scoped to these tests. It supplies only the missing platform
// controller. Production must still install the real WorkerGate.
@Implements(ServiceWorkerController::class)
class RecordingWorkerController {
    companion object {
        var requests = 0
        var lookupFailure: RuntimeException? = null
        var registrationFailure: RuntimeException? = null
        var installed: ServiceWorkerClient? = null

        @JvmStatic @Resetter fun reset() {
            requests = 0
            lookupFailure = null
            registrationFailure = null
            installed = null
        }

        @Suppress("DEPRECATION")
        @JvmStatic @Implementation
        fun getInstance(): ServiceWorkerController {
            requests++
            lookupFailure?.let { throw it }
            return object : ServiceWorkerController() {
                override fun getServiceWorkerWebSettings(): ServiceWorkerWebSettings =
                    error("Unexpected settings access")

                override fun setServiceWorkerClient(client: ServiceWorkerClient?) {
                    registrationFailure?.let { throw it }
                    installed = client
                }
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingWorkerController::class])
class WorkerStartupTest {
    // Custom shadow static state can survive other tests sharing this sandbox.
    @org.junit.Before fun resetController() = RecordingWorkerController.reset()
    @org.junit.After fun releaseController() = RecordingWorkerController.reset()

    @Test fun unavailableFrameworkStaysOffline() {
        RecordingWorkerController.lookupFailure = UnsupportedOperationException()
        val startup = WorkerStartup()
        assertEquals(Status.UNSUPPORTED, startup.start())
        assertFalse(startup.canRetry)
        assertEquals(Status.UNSUPPORTED, startup.retry())
        assertNull(RecordingWorkerController.installed)
        assertEquals(1, RecordingWorkerController.requests)
    }

    @Test fun transientProviderFailureRequiresExplicitRetry() {
        RecordingWorkerController.lookupFailure = IllegalStateException()
        val startup = WorkerStartup()
        assertEquals(Status.PROVIDER_FAILED, startup.start())
        RecordingWorkerController.lookupFailure = null
        assertEquals(Status.PROVIDER_FAILED, startup.start())
        assertTrue(startup.canRetry)
        assertEquals(Status.INSTALLED, startup.retry())
        assertSame(WorkerGate, RecordingWorkerController.installed)
        assertEquals(Status.INSTALLED, startup.retry())
        assertEquals(2, RecordingWorkerController.requests)
    }

    @Test fun partialInitializationNeverCountsAsProtection() {
        RecordingWorkerController.registrationFailure = SecurityException()
        val startup = WorkerStartup()
        assertEquals(Status.CLIENT_FAILED, startup.start())
        assertEquals(Status.CLIENT_FAILED, startup.retry())
        RecordingWorkerController.registrationFailure = null
        assertFalse(startup.canRetry)
        assertEquals(Status.CLIENT_FAILED, startup.retry())
        assertEquals(2, RecordingWorkerController.requests)
        assertNull(RecordingWorkerController.installed)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp", shadows = [RecordingWorkerController::class])
class WorkerAddressTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun browser(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount)
            browser(view.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun protectedAddressReachesRecordingWebView() {
        val url = "https://book.invalid/chapter/1"
        assertSame(WorkerGate, RecordingWorkerController.installed)
        ui.onNodeWithContentDescription("Adresse").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement(url)
        ui.onNodeWithContentDescription("Vollständige Adresse").performImeAction()
        ui.runOnIdle {
            val web = checkNotNull(browser(ui.activity.window.decorView))
            assertTrue(Shadow.extract<Any>(web) is ShadowWebView)
            assertFalse(web.settings.blockNetworkLoads)
            assertEquals(url, web.url)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DefaultWorkerEnvironmentTest {
    @Test fun stockRobolectricReportsUnsupportedProvider() {
        val pm = org.robolectric.RuntimeEnvironment.getApplication().packageManager
        assertFalse(pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WEBVIEW))
        assertEquals(Status.UNSUPPORTED, WorkerStartup().start())
    }
}
