package dev.harwbrowse

import android.content.ComponentName
import android.content.pm.ServiceInfo
import dev.harwbrowse.account.OAuthSignInService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OAuthServiceManifestTest {
    @Test fun serviceIsPrivateUserStartedAndStopsWithTask() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getServiceInfo(ComponentName(app, OAuthSignInService::class.java), 0)
        assertFalse(info.exported)
        assertTrue(info.flags and ServiceInfo.FLAG_STOP_WITH_TASK != 0)
        assertTrue(info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE != 0)
    }
}
