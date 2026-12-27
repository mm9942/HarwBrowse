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
    DISCARD_VIEW("Sperren fehlgeschlagen. Diesen Tab schließen.")
}

internal interface CredentialPlatform {
    fun liveOrigin(): String?
    fun disable(): Boolean
}

// Identity, not equality, binds the native dialog to one broker and one document.
internal class CredentialPrompt(val origin: String, val kind: SiteCredential)

/** UI thread only. No persistence, JS bridge, field data or provider responses. */
internal class SiteCredentialBroker(private val platform: CredentialPlatform) {
    private var committed: String? = null
    private var pending: CredentialPrompt? = null
    private var closed = false
    private var unsafe = false

    // Only from a successful, non-demo main-frame onPageCommitVisible.
    fun commit(url: String): CredentialStatus? {
        invalidate()?.let { return it }
        if (closed) return CredentialStatus.BLOCKED
        committed = credentialOrigin(url)?.takeIf { it == liveOrigin() }
        return if (committed == null) CredentialStatus.BLOCKED else null
    }

    // Show this directly instead of offering a permission dialog. A top-level
    // URL cannot authenticate the owner of a virtual field or a WebAuthn RP.
    fun status(kind: SiteCredential): CredentialStatus {
        if (unsafe) return CredentialStatus.DISCARD_VIEW
        if (closed || committed == null || committed != liveOrigin()) {
            pending = null
            committed = null
            return CredentialStatus.BLOCKED
        }
        return when (kind) {
            SiteCredential.AUTOFILL -> CredentialStatus.FRAME_UNVERIFIED
            SiteCredential.PASSKEY -> CredentialStatus.RP_UNVERIFIED
        }
    }

    // Compatibility for existing native dialogs. No prompt can authorize access.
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
        return status(prompt.kind)
    }

    // Before navigation, on failure, background, tab switch, or explicit revocation.
    fun invalidate(): CredentialStatus? {
        committed = null
        pending = null
        if (unsafe) return CredentialStatus.DISCARD_VIEW
        return if (closed || reset()) null else quarantine()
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

    private fun reset() = try { platform.disable() } catch (_: RuntimeException) { false }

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
internal class CredentialWebView(context:Context,profile:PrivateProfileLease?=null) : WebView(context) {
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

    private fun secureSite(): String? {
        if (!isAttachedToWindow || !isShown || !hasWindowFocus() || certificate == null ||
            settings.blockNetworkLoads || settings.mixedContentMode != WebSettings.MIXED_CONTENT_NEVER_ALLOW)
            return null
        return credentialOrigin(url)
    }

    // Manual Autofill can include excluded views. Export no virtual nodes and
    // discard late OS deliveries without inspecting or retaining their contents.
    override fun onProvideAutofillVirtualStructure(structure: ViewStructure, flags: Int) = Unit
    override fun autofill(values: SparseArray<AutofillValue>) = Unit

    val credentials = SiteCredentialBroker(object : CredentialPlatform {
        override fun liveOrigin() = secureSite()

        override fun disable(): Boolean {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            // Fresh WebViews default to NONE. Never enable app or browser mode.
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) return true
            WebSettingsCompat.setWebAuthenticationSupport(settings,
                WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
            return WebSettingsCompat.getWebAuthenticationSupport(settings) ==
                WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE
        }
    })

    override fun onDetachedFromWindow() {
        credentials.invalidate()
        super.onDetachedFromWindow()
    }

    override fun destroy() {
        credentials.close()
        super.destroy()
    }
}
