package dev.harwbrowse

import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dev.harw.paired.VpnRouteClient
import dev.harw.paired.VpnRouteWire
import kotlinx.coroutines.*

/** Independent owner observation. No WebView route or protection is changed. */
@Composable
internal fun HarwVpnStatusPanel() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val pin = BuildConfig.HARW_OWNER_CERT_SHA256
    var client by remember { mutableStateOf<VpnRouteClient?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var last by remember { mutableStateOf<VpnRouteWire.Observation?>(null) }
    var status by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            task?.cancel()
            client?.close()
        }
    }
    LaunchedEffect(last) {
        val observation = last ?: return@LaunchedEffect
        delay((observation.expiresElapsedMs-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if(last === observation) {
            last = null
            status = "Status abgelaufen. Erneut prüfen."
        }
    }

    Text("Harw-VPN", style = MaterialTheme.typography.titleMedium)
    if(pin.isBlank()) {
        Text("Keine verifizierte Harw-App-Signatur hinterlegt. VPN-Kopplung bleibt gesperrt.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    OutlinedButton(enabled = task==null,onClick = {
        if(task!=null) return@OutlinedButton
        last=null
        status="Prüfe Harwness …"
        task=scope.launch {
            try {
                val connected=CompletableDeferred<Boolean>()
                val owner=VpnRouteClient.bind(context,pin) { connected.complete(it) }
                    ?: throw IllegalStateException("Owner unavailable")
                client=owner
                val result=withTimeoutOrNull(4000L) {
                    if(!connected.await()) null else withContext(Dispatchers.IO) {owner.observe()}
                }
                currentCoroutineContext().ensureActive()
                last=result?.takeIf{it.fresh(SystemClock.elapsedRealtime())}
                status=if(last==null) "Keine aktuelle, vom Harw-VPN bestätigte App-Regel." else ""
            } catch(cancel:CancellationException) {throw cancel}
            catch(_:Exception) {status="Harw-VPN-Status nicht verfügbar."}
            finally {
                client?.close()
                client=null
                task=null
            }
        }
    }) {Text("Harw-VPN-Status prüfen")}
    last?.let {
        val mode=if(it.mode==VpnRouteWire.Mode.OnionOnly) "Nur Onion" else "Internet und Onion"
        Text("Harw meldet eine aktive, ausdrücklich konfigurierte App-Regel: $mode.")
        Text(if(it.lockdown) "Android-VPN-Sperrmodus ist aktiv." else "Android-VPN-Sperrmodus ist nicht aktiv.",
            style = MaterialTheme.typography.bodySmall)
    }
    if(status.isNotBlank()) Text(status,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Nur Statusprüfung. Keine Änderung des Netzwerkwegs und kein Nachweis einer ausfallsicheren Onion-Verbindung.",
        style = MaterialTheme.typography.bodySmall)
}
