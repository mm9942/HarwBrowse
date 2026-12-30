package dev.harwbrowse

import android.os.Handler
import android.os.Looper
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature

internal enum class Erase(val label: String, val scoped: Boolean = false) {
    Cookies("Nur Cookies löschen"),
    Sites("Cookies, Cache und Website-Speicher löschen"),
    Domain("Website-Daten dieser Domain löschen", true),
    Location("Standortentscheidung zurücksetzen", true)
}

// A missing target can never widen a site-specific action to the whole profile.
internal class EraseRequest(val kind: Erase, val site: PrivacySite? = null) {
    init { require(kind.scoped == (site != null)) }

    fun confirmation(): String = when (kind) {
        Erase.Location -> "Nur für ${requireNotNull(site).origin}. Der Standort bleibt gesperrt."
        Erase.Domain -> "Für ${requireNotNull(site).host} und die gesamte zugehörige registrierbare Domain " +
            "mit allen Subdomains und Ports. WebView entfernt Cookies, Cache und Website-Speicher " +
            "einschließlich partitionierter Daten eingebetteter Inhalte. Anmeldungen können verloren gehen."
        else -> "Betrifft alle Websites. Anmeldungen können verloren gehen. Offene Tabs bleiben geöffnet."
    }
}

internal enum class ClearResult { WAITING, COMPLETED, UNSUPPORTED, UNCONFIRMED }

internal fun clearWebData(request: EraseRequest, done: (Boolean) -> Unit, scope:BrowserDataScope) {
    when (request.kind) {
        Erase.Cookies -> {
            val cookies=scope.cookies()
            cookies.removeAllCookies {
                if(scope===NormalDataScope)NormalCookiePersistence.afterClear(cookies,done)
                else done(true)
            }
        }
        Erase.Location -> SitePermissionGate({origin->scope.location().clear(origin)},
            {origin,reply->scope.location().getAllowed(origin){reply(it)}}).revokeLocation(requireNotNull(request.site), done)
        Erase.Sites, Erase.Domain -> {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA))
                throw UnsupportedOperationException()
            val storage = scope.storage()
            val callback = Runnable { done(true) }
            if (request.kind == Erase.Domain) {
                WebStorageCompat.deleteBrowsingDataForSite(storage, requireNotNull(request.site).host, callback)
            } else {
                WebStorageCompat.deleteBrowsingData(storage, callback)
            }
        }
    }
}

// Main thread only. A slow native operation cannot be cancelled or safely retried.
internal class PrivacyDataClearer(
    private val schedule: (Runnable) -> Boolean = {
        Handler(Looper.getMainLooper()).postDelayed(it, 30_000L)
    },
    private val start: (EraseRequest, (Boolean) -> Unit) -> Unit = {request,done->clearWebData(request,done,NormalDataScope)}
) {
    private var current: Any? = null

    fun erase(request: EraseRequest, report: (ClearResult) -> Unit): Boolean {
        if (current != null) return false
        val token = Any()
        current = token

        fun finish(result: ClearResult) {
            if (current !== token) return
            current = null
            report(result)
        }

        try {
            // clear(origin) already returned for Location. Only getAllowed's
            // readback can be outstanding. Its absence is not proof of revocation.
            // Keep actual cookie/storage deletions mutually exclusive until done.
            val readbackOnly = request.kind == Erase.Location
            val slow = Runnable {
                if (current === token) {
                    if (readbackOnly) finish(ClearResult.UNCONFIRMED)
                    else report(ClearResult.WAITING)
                }
            }
            if (!schedule(slow)) finish(ClearResult.UNCONFIRMED)
            else start(request) { confirmed ->
                finish(if (confirmed) ClearResult.COMPLETED else ClearResult.UNCONFIRMED)
            }
        } catch (_: UnsupportedOperationException) {
            finish(ClearResult.UNSUPPORTED)
        } catch (_: RuntimeException) {
            finish(ClearResult.UNCONFIRMED)
        }
        return true
    }
}
