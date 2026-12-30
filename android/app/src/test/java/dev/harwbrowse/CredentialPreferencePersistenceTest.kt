package dev.harwbrowse

import android.content.Context
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CredentialPreferencePersistenceTest {
    @Test fun absentDefaultsAreOnAndExplicitOffSurvivesFreshRead() {
        val context=RuntimeEnvironment.getApplication()
        context.getSharedPreferences("browser-options",Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(CredentialPreferences(true,true),CredentialPreferences.read(context))
        CredentialPreferences.set(context,SiteCredential.AUTOFILL,false)
        assertEquals(CredentialPreferences(false,true),CredentialPreferences.read(context))
        CredentialPreferences.set(context,SiteCredential.PASSKEY,false)
        assertEquals(CredentialPreferences(false,false),CredentialPreferences.read(context))
        CredentialPreferences.set(context,SiteCredential.AUTOFILL,true)
        assertEquals(CredentialPreferences(true,false),CredentialPreferences.read(context))
    }
    @Test fun normalCookiePolicyDefaultsOnAndRestoresExplicitDisable() {
        val context=RuntimeEnvironment.getApplication()
        context.getSharedPreferences("browser-options",Context.MODE_PRIVATE).edit().clear().commit()
        val manager=android.webkit.CookieManager.getInstance()
        manager.setAcceptCookie(false)
        NormalCookiePersistence.restorePolicy(context)
        assertTrue(manager.acceptCookie())
        NormalCookiePersistence.savePolicy(context,false)
        manager.setAcceptCookie(true)
        NormalCookiePersistence.restorePolicy(context)
        assertFalse(manager.acceptCookie())
        NormalCookiePersistence.savePolicy(context,true)
        NormalCookiePersistence.restorePolicy(context)
        assertTrue(manager.acceptCookie())
    }

}
