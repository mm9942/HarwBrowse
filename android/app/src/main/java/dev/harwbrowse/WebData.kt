package dev.harwbrowse

import android.webkit.CookieManager
import androidx.webkit.WebViewFeature
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// WebView data is profile-wide. Share operation state across Activity recreation,
// without retaining any Activity, site name, cookie contents or WebView instance.
internal class WebData(private val scope:BrowserDataScope=NormalDataScope,private val context:android.content.Context?=null) {
    private class State(scope:BrowserDataScope) {
        val clearer=PrivacyDataClearer(start={request,done->clearWebData(request,done,scope)})
        val pendingState=mutableStateOf<Erase?>(null)
        val resultState=mutableStateOf("")
        val presentState=mutableStateOf<Boolean?>(null)
        var retired=false
        var closeStarted=false
    }
    private companion object {val normal=State(NormalDataScope)}
    private val shared=if(scope===NormalDataScope)normal else State(scope)
    private val cookies get()=scope.cookies()
    val label get()=scope.label
    var permitted by mutableStateOf<Boolean?>(null)
        private set
    var requested by mutableStateOf<Boolean?>(null)
        private set
    var present by shared.presentState
        private set
    var supported by mutableStateOf(false)
        private set
    var pending by shared.pendingState
        private set
    var result by shared.resultState
        private set

    // A closing private profile may have a native erase pending. Wait for
    // its actual callback; never issue overlapping clears, and do not reopen
    // a retired profile. Cold-start cleanup handles unconfirmed operations.
    fun retire() {
        if(scope===NormalDataScope)return
        shared.retired=true
        closeIfIdle()
    }
    private fun closeIfIdle() {
        if(!shared.retired || shared.closeStarted || pending!=null)return
        shared.closeStarted=true
        pending=Erase.Sites
        shared.clearer.erase(EraseRequest(Erase.Sites)){response->
            if(response!=ClearResult.WAITING)pending=null
        }
    }

    fun refresh() {
        permitted=runCatching { cookies.acceptCookie() }.getOrNull()
        present=runCatching { cookies.hasCookies() }.getOrNull()
        supported=runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) }.getOrDefault(false)
    }
    fun setPolicy(value:Boolean) {
        if(pending!=null || shared.retired) return
        requested=value
        val ok=runCatching { cookies.setAcceptCookie(value) }.isSuccess
        refresh()
        if(ok && permitted==value && scope===NormalDataScope)context?.let{NormalCookiePersistence.savePolicy(it,value)}
        result=if(ok && permitted==value) "Cookie-Einstellung bestätigt" else "Änderung nicht bestätigt"
    }
    fun erase(kind: Erase) = erase(EraseRequest(kind))

    fun erase(request: EraseRequest) {
        if (pending != null || shared.retired) return
        refresh()
        val kind = request.kind
        if ((kind == Erase.Sites || kind == Erase.Domain) && !supported) {
            result = "Nicht unterstützt"
            return
        }
        pending = kind
        result = "Anfrage läuft …"
        shared.clearer.erase(request) report@{ outcome ->
            if (outcome == ClearResult.WAITING) {
                result = "WebView hat die Löschung noch nicht bestätigt. Du kannst diesen Dialog schließen. " +
                    "Bis zur Rückmeldung bleiben weitere Änderungen gesperrt. Bleibt sie aus, prüfe den Status nach einem vollständigen App-Neustart."
                return@report
            }
            refresh()
            pending = null
            result = when {
                outcome == ClearResult.UNSUPPORTED -> "Nicht unterstützt"
                outcome == ClearResult.UNCONFIRMED && kind == Erase.Location ->
                    "Standortentscheidung nicht bestätigt. Der Standort bleibt im Browser gesperrt."
                outcome == ClearResult.UNCONFIRMED -> "Änderung nicht bestätigt · ggf. teilweise"
                kind == Erase.Location -> "WebView meldet keine Standortfreigabe für diese Adresse."
                kind == Erase.Domain -> "WebView meldet Abschluss für die Website. Einzelne Daten sind nicht überprüfbar."
                present == null -> "Rückmeldung erhalten · Cookie-Status unbekannt"
                present == true -> "Teilweise · Cookies vorhanden oder neu gesetzt"
                kind == Erase.Cookies -> "Aktuell keine Cookies gemeldet"
                else -> "WebView meldet Abschluss · keine Cookies gemeldet. Sonstige Daten nicht einzeln prüfbar."
            }
            closeIfIdle()
        }
    }
}

@Composable
internal fun WebDataScreen(state:WebData,close:()->Unit) {
    var confirm by remember { mutableStateOf<EraseRequest?>(null) }
    var host by remember { mutableStateOf("") }
    val site = PrivacySite.parse(host)
    LaunchedEffect(state) { state.refresh() }
    val scroll = rememberScrollState()
    val request = confirm
    androidx.activity.compose.BackHandler { if(confirm==null)close() else confirm=null }
    if (request != null) {
        // Show only the frozen target, in a bounded settings screen rather
        // than a nested wrap-content dialog. Cancel restores the exact input.
        val cancel = { confirm = null }
        ScreenPage(request.kind.label+"?",cancel) {
            Text((if(state.label=="Normales Profil")"" else state.label+". ")+request.confirmation(),
                style=MaterialTheme.typography.bodyLarge)
            Button({
                if (confirm === request && state.pending == null) {
                    confirm=null
                    host=""
                    state.erase(request)
                }
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=state.pending==null) {
                Text(if(request.kind==Erase.Location) "Zurücksetzen" else "Jetzt löschen")
            }
            OutlinedButton(cancel,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text("Abbrechen")}
        }
        return
    }
    fun label(value:Boolean?)=when(value) { true->"an"; false->"aus"; null->"unbekannt" }
    ScreenPage("WebView-Daten",close,scrollState=scroll) {
            Text("WebView-Daten · "+state.label+". Drittanbieter-Cookies bleiben je Tab gesperrt.")
            Text("Cookies zulassen · wirksam ${label(state.permitted)}")
            state.requested?.let { Text("Zuletzt angefordert · ${label(it)}") }
            Switch(state.permitted==true,state::setPolicy,enabled=state.permitted!=null && state.pending==null)
            Text("Im normalen Profil bleibt die Einstellung gespeichert. Ausschalten löscht keine vorhandenen Cookies.")
            Text(when(state.present) {true->"Cookies vorhanden";false->"Keine Cookies gemeldet";null->"Bestand unbekannt"})
            TextButton(state::refresh) { Text("Status aktualisieren") }
            Erase.entries.filterNot { it.scoped }.forEach { kind ->
                TextButton({confirm=EraseRequest(kind)},enabled=state.pending==null && (kind==Erase.Cookies || state.supported)) {
                    Text(kind.label)
                }
            }
            if(!state.supported) Text("Umfassende Löschung auf dieser WebView nicht bestätigt.")
            Text("Einzelne Website", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                // An oversized paste must never leave the previous deletion target armed.
                value = host, onValueChange = { host = if (it.length <= 259) it else "" },
                modifier=Modifier.fillMaxWidth(),
                shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                singleLine = true, enabled = state.pending == null,
                label = { Text("Host, z. B. shop.example") },
                isError = host.isNotEmpty() && site == null
            )
            if (host.isNotEmpty() && site == null) Text("Nur Domain und ggf. Port, ohne Pfad oder Zugangsdaten.")
            Erase.entries.filter { it.scoped }.forEach { kind ->
                TextButton(
                    onClick = { if (site != null) confirm = EraseRequest(kind, site) },
                    enabled = state.pending == null && site != null && (kind == Erase.Location || state.supported)
                ) { Text(kind.label) }
            }
            Text(state.result)
            Text("Offene Seiten können erneut Daten anlegen. Verlauf, Favoriten, Entwürfe und gespeicherte Tabs bleiben separat.")
            Button(close,Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text("Fertig")}
    }
}

/** Only configuration and main-frame transport evidence, never cookie values. */
internal data class SitePrivacySnapshot(
    val site:PrivacySite,
    val verifiedHttps:Boolean,
    val thirdPartyCookies:Boolean?,
    val scripts:Boolean
) {
    fun sameAs(other:SitePrivacySnapshot):Boolean =
        site.origin==other.site.origin && verifiedHttps==other.verifiedHttps &&
        thirdPartyCookies==other.thirdPartyCookies && scripts==other.scripts
}

/** Website-scoped controls. Deletion never widens to the whole profile
 * silently, even when per-domain native clearing isn't supported. */
@Composable
internal fun SitePrivacyPanel(
    snapshot:SitePrivacySnapshot,state:WebData,current:()->Boolean,
    canOpen:Boolean,openWithoutScripts:()->Unit
) {
    var confirm by remember(snapshot.site.origin) {mutableStateOf<EraseRequest?>(null)}
    LaunchedEffect(state,snapshot.site.origin) {state.refresh()}
    val c=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        color=c.surfaceContainer) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(snapshot.site.host,style=MaterialTheme.typography.titleLarge)
            Text(if(snapshot.verifiedHttps)"HTTPS · Zertifikat von WebView bestätigt"
                else "Verbindungsstatus noch nicht bestätigt",
                color=if(snapshot.verifiedHttps)c.primary else c.onSurfaceVariant)
            Text(when(snapshot.thirdPartyCookies) {
                false->"Drittanbieter-Cookies blockiert"
                true->"Drittanbieter-Cookies zugelassen"
                null->"Drittanbieter-Cookie-Status unbekannt"
            })
            Text("JavaScript in diesem Tab: "+if(snapshot.scripts)"an" else "aus")
        }
    }
    Text("Cookies und Website-Daten",style=MaterialTheme.typography.titleMedium)
    MenuRow("close","Daten dieser Domain löschen",state.supported && state.pending==null && current()) {
        confirm=EraseRequest(Erase.Domain,snapshot.site)
    }
    if(!state.supported) Text("Diese WebView unterstützt keine bestätigte Domain-Löschung.",style=MaterialTheme.typography.bodySmall)
    Text("Betrifft die zugehörige Domain in "+state.label+", gegebenenfalls auch andere Tabs dieses Profils.",style=MaterialTheme.typography.bodySmall)
    Text("Website-Berechtigungen",style=MaterialTheme.typography.titleMedium)
    Text("Kamera, Mikrofon und Standort sind gesperrt.",color=c.onSurfaceVariant)
    MenuRow("settings","Standortentscheidung zurücksetzen",state.pending==null && current()) {
        confirm=EraseRequest(Erase.Location,snapshot.site)
    }
    if(snapshot.scripts) {
        MenuRow("plus","Website ohne JavaScript öffnen",canOpen && current(),openWithoutScripts)
        Text("Öffnet die Startadresse in einem neuen Tab ohne JavaScript. Der bisherige Tab bleibt erhalten.",
            style=MaterialTheme.typography.bodySmall)
    }
    if(state.result.isNotBlank()) Text(state.result,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
    confirm?.let { request ->
        AlertDialog(onDismissRequest={confirm=null}, title={Text(request.kind.label+"?")},
            text={Text(request.confirmation())},
            confirmButton={TextButton({
                if(confirm===request && current() && state.pending==null) {
                    confirm=null
                    state.erase(request)
                }
            },enabled=current() && state.pending==null &&
                (request.kind==Erase.Location || state.supported)){
                Text(if(request.kind==Erase.Location)"Zurücksetzen" else "Jetzt löschen")
            }},dismissButton={TextButton({confirm=null}){Text("Abbrechen")}})
    }
}
