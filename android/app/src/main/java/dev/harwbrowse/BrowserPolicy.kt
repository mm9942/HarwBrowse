package dev.harwbrowse

import android.webkit.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.io.ByteArrayInputStream

internal fun resourceGate(demo: Boolean, url: String): WebResourceResponse? =
    if (permitsResource(demo, url)) null else WebResourceResponse(
        "text/plain", "UTF-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(ByteArray(0))
    )

internal object WorkerGate : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
        resourceGate(false, request.url.toString())
}

internal enum class Capability(val label: String, val reason: String) {
    JOBS("Buch- und Kapitelaufträge", "Harw Jobs, geschützte Speicherung und Freigaben fehlen"),
    TOR("Tor und .onion", "Kein geprüfter Browser-Netzweg"),
    VPN("Harw-VPN", "Keine bestätigte VPN-Kopplung"),
    PRIVATE("Private Profile", "Keine getrennten Speicherbereiche"),
    LOGIN("Passkeys und Autofill-Auswahl", "Keine geprüfte Browser-Integration"),
    EXTENSIONS("Erweiterungen", "Kein Erweiterungshost")
}

@Composable
internal fun BlockedFeature(c:Capability) {
    Text(c.label,style=MaterialTheme.typography.titleMedium)
    Text("Nicht verfügbar · "+c.reason,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
