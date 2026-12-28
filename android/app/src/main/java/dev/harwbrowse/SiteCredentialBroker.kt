package dev.harwbrowse

import android.content.Context
import android.os.Build
import android.util.SparseArray
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillValue
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.net.URI

internal enum class SiteCredential { AUTOFILL, PASSKEY }

internal enum class CredentialStatus(val message: String) {
    BLOCKED("Keine bestätigte HTTPS-Seite im Vordergrund."),
    EXPIRED("Die Anfrage ist abgelaufen."),
    DENIED("Zugriff verweigert."),
    FRAME_UNVERIFIED("Autofill gesperrt. Die Herkunft der Formularfelder ist nicht sicher prüfbar."),
    RP_UNVERIFIED("Passkeys gesperrt. Anfragender Frame und Anmeldedienst sind nicht sicher prüfbar."),
    AUTOFILL_ENABLED("Android-Autofill für dieses Dokument aktiv. Tippe auf das Login-Feld; dein Passwortmanager entscheidet."),
    PASSKEY_ENABLED("Android-WebAuthn für dieses Dokument aktiv. Der Passwortmanager muss HarwBrowse als vertrauenswürdigen Browser zulassen."),
    PROVIDER_UNAVAILABLE("Native Anmeldeschnittstelle oder Passwortmanager nicht verfügbar. Prüfe Androids Passwort- und Passkey-Einstellungen."),
    DISCARD_VIEW("Sperren fehlgeschlagen. Diesen Tab schließen.")
}

internal interface CredentialPlatform {
    fun liveOrigin(): String?
    fun disable(): Boolean
    // Default remains deny. Only an OS-owned WebView adapter can enable a route.
    fun enable(kind:SiteCredential):CredentialStatus = when(kind) {
        SiteCredential.AUTOFILL -> CredentialStatus.FRAME_UNVERIFIED
        SiteCredential.PASSKEY -> CredentialStatus.RP_UNVERIFIED
    }
}

// Identity, not equality, binds the native dialog to one broker and one document.
internal class CredentialPrompt(val origin: String, val kind: SiteCredential)

/** UI thread only. No persistence, JS bridge, field data or provider responses. */
internal class SiteCredentialBroker(private val platform: CredentialPlatform) {
    private var committed: String? = null
    private var pending: CredentialPrompt? = null
    private var closed = false
    private var unsafe = false
    private val enabled=mutableSetOf<SiteCredential>()
    val active:SiteCredential? get()=enabled.firstOrNull()
    private var appliedDefaults:CredentialPreferences?=null

    /** Both independent native features are opt-out for a real normal HTTPS
     * document. This never approves a particular password or passkey: Android
     * and its selected provider still validate origin, RP and user presence. */
    fun applyDefaults(url:String, preferences:CredentialPreferences, foreground:Boolean):CredentialStatus? {
        if(unsafe)return CredentialStatus.DISCARD_VIEW
        val origin=credentialOrigin(url)
        if(closed||!foreground||origin==null||origin!=liveOrigin()) {
            return invalidate() ?: CredentialStatus.BLOCKED
        }
        if(committed==origin&&appliedDefaults==preferences)return null
        commit(url)?.let{return it}
        for(kind in SiteCredential.entries) {
            if(!preferences.allows(kind))continue
            val result=try{platform.enable(kind)}catch(_:RuntimeException){
                // A throwing native enable may be partial; close both safely.
                return if(reset())CredentialStatus.PROVIDER_UNAVAILABLE else quarantine()
            }
            if(result==CredentialStatus.AUTOFILL_ENABLED&&kind==SiteCredential.AUTOFILL ||
                result==CredentialStatus.PASSKEY_ENABLED&&kind==SiteCredential.PASSKEY) enabled.add(kind)
            else if(result==CredentialStatus.DISCARD_VIEW)return quarantine()
        }
        appliedDefaults=preferences
        return null
    }

    // Only from a successful, non-demo main-frame onPageCommitVisible.
    fun commit(url: String): CredentialStatus? {
        invalidate()?.let { return it }
        if (closed) return CredentialStatus.BLOCKED
        committed = credentialOrigin(url)?.takeIf { it == liveOrigin() }
        return if (committed == null) CredentialStatus.BLOCKED else null
    }

    // A top-level URL does not authenticate a virtual field or WebAuthn RP.
    // Only the native WebView/OS-selected provider may perform that check.
    fun status(kind: SiteCredential): CredentialStatus {
        if (unsafe) return CredentialStatus.DISCARD_VIEW
        if (closed || committed == null || committed != liveOrigin()) {
            pending = null
            committed = null
            if(active!=null && !reset()) return quarantine()
            return CredentialStatus.BLOCKED
        }
        return when (kind) {
            SiteCredential.AUTOFILL -> CredentialStatus.FRAME_UNVERIFIED
            SiteCredential.PASSKEY -> CredentialStatus.RP_UNVERIFIED
        }
    }

    // One explicit native action, bound to this broker and committed origin.
    // It may enable platform support, never authorizes a particular credential.
    fun prompt(kind: SiteCredential): CredentialPrompt? {
        pending = null
        if (status(kind) == CredentialStatus.BLOCKED || unsafe) return null
        val site = committed ?: return null
        return CredentialPrompt(site, kind).also { pending = it }
    }

    fun respond(prompt: CredentialPrompt, allow: Boolean): CredentialStatus {
        if (unsafe) return CredentialStatus.DISCARD_VIEW
        if (pending !== prompt) return CredentialStatus.EXPIRED
        pending = null
        if (!reset()) return quarantine()
        if (!allow) return CredentialStatus.DENIED
        if(status(prompt.kind)==CredentialStatus.BLOCKED) return CredentialStatus.BLOCKED
        val result=try {platform.enable(prompt.kind)} catch (_:RuntimeException) {CredentialStatus.PROVIDER_UNAVAILABLE}
        if(result==CredentialStatus.AUTOFILL_ENABLED && prompt.kind==SiteCredential.AUTOFILL ||
            result==CredentialStatus.PASSKEY_ENABLED && prompt.kind==SiteCredential.PASSKEY) {
            enabled.add(prompt.kind)
            return result
        }
        if(!reset()) return quarantine()
        return result
    }

    // Before navigation, on failure, background, tab switch, or explicit revocation.
    fun invalidate(): CredentialStatus? {
        committed = null
        pending = null
        if (unsafe) return CredentialStatus.DISCARD_VIEW
        return if (closed || reset()) null else quarantine()
    }

    fun rendererGone() {
        // Renderer destruction is the authority boundary: it must never be
        // queried or have credentials reconfigured after this callback.
        closed=true; committed=null; pending=null; enabled.clear();appliedDefaults=null
    }

    fun close(): CredentialStatus? {
        val result = invalidate()
        closed = true
        return result
    }

    private fun liveOrigin(): String? = try {
        platform.liveOrigin()
    } catch (_: RuntimeException) {
        null
    }

    private fun reset():Boolean {
        enabled.clear()
        appliedDefaults=null
        return try { platform.disable() } catch (_: RuntimeException) { false }
    }

    private fun quarantine(): CredentialStatus {
        unsafe = true
        closed = true
        committed = null
        pending = null
        return CredentialStatus.DISCARD_VIEW
    }
}

internal fun credentialOrigin(url: String?): String? {
    val uri = try { URI(url ?: return null) } catch (_: java.net.URISyntaxException) { return null }
    if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase() ?: return null
    if ('.' !in host || host.endsWith('.') || host.endsWith(".onion") ||
        host.endsWith(".localhost") || host.substringAfterLast('.').none { it in 'a'..'z' })
        return null
    val port = uri.port
    if (port != -1 && port !in 1..65535) return null
    val authority = host + if (port == -1) "" else ":$port"
    if (!authority.equals(uri.rawAuthority, true)) return null
    return "https://$host" + if (port == -1 || port == 443) "" else ":$port"
}

/** Fresh per tab. OS form data never enters translation, model or memory APIs. */
internal class CredentialWebView(context:Context,private val profile:PrivateProfileLease?=null) : WebView(context) {
    private var autofillOrigin:String?=null
    private var rendererDead=false
    private var destroyed=false
    val rendererUsable:Boolean get()=!rendererDead&&!destroyed
    // Fresh WebViews default to NONE. Do not repeatedly touch a native WebAuthn
    // renderer setting on every navigation if the user never enabled it.
    private var webAuthnNeedsReset=false
    init {
        try {profile?.attach(this)}
        catch(e:RuntimeException) {
            super.destroy()
            profile?.retire()
            throw e
        }
        // Keep the default WebChromeClient denial policy and disable location
        // even if a prior WebView profile retained an origin decision.
        settings.setGeolocationEnabled(false)
        if (Build.VERSION.SDK_INT >= 30) {
            // Content Capture v1 only. This is separate from Autofill.
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    private fun secureSite(requireFocus:Boolean=true): String? {
        if (!rendererUsable || profile!=null || !isAttachedToWindow || !isShown || windowVisibility!=View.VISIBLE || requireFocus && !hasWindowFocus() || certificate == null ||
            settings.blockNetworkLoads || settings.mixedContentMode != WebSettings.MIXED_CONTENT_NEVER_ALLOW)
            return null
        return credentialOrigin(url)
    }

    // The WebView framework supplies the real virtual form/frame web-domain
    // metadata to the user's OS-selected service. No custom JS or credential
    // parsing, no copy to application memory, no model/tool access.
    override fun onProvideAutofillVirtualStructure(structure: ViewStructure, flags: Int) {
        if(autofillOrigin!=null && autofillOrigin==secureSite()) super.onProvideAutofillVirtualStructure(structure,flags)
    }
    override fun autofill(values: SparseArray<AutofillValue>) {
        // Provider authentication can temporarily obscure the activity. A late
        // platform delivery is allowed only on the same attached HTTPS document;
        // navigation/disposal clears autofillOrigin before a different page loads.
        if(autofillOrigin!=null && autofillOrigin==secureSite(requireFocus=false)) super.autofill(values)
    }

    val credentials = SiteCredentialBroker(object : CredentialPlatform {
        override fun liveOrigin() = secureSite()

        override fun enable(kind:SiteCredential):CredentialStatus {
            val site=secureSite() ?: return CredentialStatus.BLOCKED
            return when(kind) {
                SiteCredential.AUTOFILL -> {
                    val service=context.getSystemService(android.view.autofill.AutofillManager::class.java)
                    if(service?.isEnabled!=true) CredentialStatus.PROVIDER_UNAVAILABLE else {
                        autofillOrigin=site
                        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_YES
                        CredentialStatus.AUTOFILL_ENABLED
                    }
                }
                SiteCredential.PASSKEY -> {
                    if(Build.VERSION.SDK_INT<34 || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION))
                        CredentialStatus.PROVIDER_UNAVAILABLE
                    else {
                        // The credential provider independently authorizes the browser
                        // package/signing certificate and the WebAuthn relying party.
                        webAuthnNeedsReset=true
                        WebSettingsCompat.setWebAuthenticationSupport(settings,WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
                        if(WebSettingsCompat.getWebAuthenticationSupport(settings)==WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
                            CredentialStatus.PASSKEY_ENABLED else {
                            WebSettingsCompat.setWebAuthenticationSupport(settings,WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
                            if(WebSettingsCompat.getWebAuthenticationSupport(settings)!=WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
                                CredentialStatus.DISCARD_VIEW
                            else {webAuthnNeedsReset=false;CredentialStatus.PROVIDER_UNAVAILABLE}
                        }
                    }
                }
            }
        }
        override fun disable(): Boolean {
            // End the old Android autofill session as well as our origin pin.
            // A same-origin navigation is still a new document/virtual tree.
            val wasAutofill=autofillOrigin!=null
            autofillOrigin=null
            if(wasAutofill)runCatching{context.getSystemService(android.view.autofill.AutofillManager::class.java)?.cancel()}
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            // Navigation/retirement returns the platform setting to NONE.
            if(!webAuthnNeedsReset) return true
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) return false
            WebSettingsCompat.setWebAuthenticationSupport(settings,
                WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
            val cleared=WebSettingsCompat.getWebAuthenticationSupport(settings) ==
                WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE
            if(cleared) webAuthnNeedsReset=false
            return cleared
        }
    })

    /** Local retirement before detaching/destroying a dead WebView. In
     * particular, a late OS autofill delivery must not call native getters. */
    fun retireRenderer() {
        if(rendererDead)return
        rendererDead=true;autofillOrigin=null;webAuthnNeedsReset=false
        credentials.rendererGone()
    }

    override fun onDetachedFromWindow() {
        if(rendererUsable)credentials.invalidate()
        super.onDetachedFromWindow()
    }

    override fun destroy() {
        if(destroyed)return
        destroyed=true
        autofillOrigin=null
        if(!rendererDead)credentials.close()
        super.destroy()
    }
}
