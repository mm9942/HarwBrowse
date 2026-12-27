package dev.harwbrowse

import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.UUID
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp

/** Browser-native stores must be obtained from the selected profile, never
 * from the process-default singleton when a non-default profile is active. */
internal interface BrowserDataScope {
    val label:String
    fun cookies():CookieManager
    fun storage():WebStorage
    fun location():GeolocationPermissions
}
internal object NormalDataScope:BrowserDataScope {
    override val label="Normales Profil"
    override fun cookies()=CookieManager.getInstance()
    override fun storage()=WebStorage.getInstance()
    override fun location()=GeolocationPermissions.getInstance()
}

/** Reserved names are generated internally. Never delete an arbitrary profile
 * or resurrect an old private session from an app preference. */
internal object PrivateProfileNames {
    private const val PREFIX="harwbrowse-private-v1-"
    private val owned=Regex("^"+PREFIX+"[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$")
    fun fresh()=PREFIX+UUID.randomUUID().toString()
    fun owns(name:String)=owned.matches(name)
}

internal class PrivateProfileLease private constructor(private val name:String) {
    companion object {
        private var cleanupChecked=false
        private var cleanupReady=false

        fun supported():Boolean=runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
        }.getOrDefault(false)

        // On a fresh process, before any private WebView can be instantiated.
        // AndroidX may refuse to delete a profile already loaded in memory;
        // never reuse such a profile. No on-disk deletion timing promise.
        fun cleanupCold():Boolean {
            if(cleanupChecked)return cleanupReady
            cleanupChecked=true
            if(!supported())return false
            cleanupReady=runCatching {
                val store=ProfileStore.getInstance()
                val orphans=store.allProfileNames.filter(PrivateProfileNames::owns)
                // Bound startup work; a damaged/oversized set fails closed.
                if(orphans.size>64)return@runCatching false
                for(old in orphans) {
                    store.deleteProfile(old)
                }
                store.allProfileNames.none(PrivateProfileNames::owns)
            }.getOrDefault(false)
            return cleanupReady
        }

        fun available():Boolean=supported() && cleanupCold()

        fun create():PrivateProfileLease? =
            if(available()) PrivateProfileLease(PrivateProfileNames.fresh()) else null
    }

    private var profile:Profile?=null
    private var attached=false
    private var retired=false
    var data:WebData?=null
        private set

    /** Must be the first call on a newly constructed WebView. */
    fun attach(view:WebView) {
        check(!attached && !retired && supported())
        attached=true
        WebViewCompat.setProfile(view,name)
        val actual=WebViewCompat.getProfile(view)
        check(actual.name==name && actual.name!=Profile.DEFAULT_PROFILE_NAME)
        // The default process worker gate does not protect another profile.
        actual.serviceWorkerController.setServiceWorkerClient(WorkerGate)
        actual.cookieManager.setAcceptThirdPartyCookies(view,false)
        check(!actual.cookieManager.acceptThirdPartyCookies(view))
        profile=actual
        val scope=object:BrowserDataScope {
            override val label="Getrenntes privates Profil"
            override fun cookies()=actual.cookieManager
            override fun storage()=actual.webStorage
            override fun location()=actual.geolocationPermissions
        }
        data=WebData(scope)
    }

    fun cookies():CookieManager=checkNotNull(profile).cookieManager

    /** Close only our profile's data. Do not retry unconfirmed native
     * deletion; never fall back to the default CookieManager or WebStorage. */
    fun retire() {
        if(retired)return
        retired=true
        data?.retire()
        profile=null
        data=null
    }
}

@androidx.compose.runtime.Composable
internal fun PrivateStart() {
    val c=androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(),
        contentAlignment=androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp),
            horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement=androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides c.primary) {
                Glyph("eye",androidx.compose.ui.Modifier.size(42.dp))
            }
            androidx.compose.material3.Text("Privates Profil",style=androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            androidx.compose.material3.Text("Getrennter WebView-Speicher. Kein normaler Verlauf, keine gespeicherten Tabs und kein automatischer KI-Zugriff.",
                color=c.onSurfaceVariant)
            androidx.compose.material3.Text("Datenlöschung wird beim Schließen angefordert. Keine Tor- oder VPN-Verbindung allein durch dieses Profil.",
                style=androidx.compose.material3.MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
        }
    }
}
