package dev.harwbrowse

import android.webkit.GeolocationPermissions

/** Accept a literal DNS host and optional port. Never consume a page URL or credentials. */
internal class PrivacySite private constructor(val origin: String) {
    val host: String get() = origin.removePrefix("https://").substringBefore(':')

    companion object {
        fun parse(input: String): PrivacySite? {
            if (input.length !in 3..259 || input.any { it !in 'a'..'z' && it !in 'A'..'Z' &&
                    it !in '0'..'9' && it !in ".-:" }) return null
            val host = input.substringBefore(':')
            if (host.length > 253 || host.split('.').any { it.length !in 1..63 } ||
                host.substringAfterLast('.').firstOrNull()?.isLetter() != true) return null
            return PrivacySite(credentialOrigin("https://$input") ?: return null)
        }
    }
}

/**
 * Only revocation is supported. The default WebChromeClient denies media
 * requests, and location remains disabled even after resetting a decision.
 * Never enumerate unrelated origins or retain an allow decision.
 */
internal class SitePermissionGate(
    private val clear: (String) -> Unit = { GeolocationPermissions.getInstance().clear(it) },
    private val read: (String, (Boolean?) -> Unit) -> Unit = { origin, finish ->
        GeolocationPermissions.getInstance().getAllowed(origin) { finish(it) }
    }
) {
    fun revokeLocation(site: PrivacySite, done: (Boolean) -> Unit) {
        clear(site.origin)
        read(site.origin) { allowed -> done(allowed == false) }
    }
}
