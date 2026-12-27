package dev.harwbrowse

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

internal object SavedItems {
    fun origins(items:List<String>)=items.filter { directOrigin(it)==it && it.length<=512 }.take(8)
    fun validTabs(items:List<String>)=items.size in 1..8 && origins(items)==items
    fun validDraft(items:List<String>)=items.size==1 && items.single().isNotBlank() &&
        items.single().length<=16000 && items.single().toByteArray().size<=16384 &&
        items.single().toByteArray().toString(Charsets.UTF_8)==items.single()
    val layout=LocalVault("harw.normal.tab-layout.v1") { TabLayout.decode(it)!=null }
    val tabs=LocalVault("harw.normal.tab-origins.v1",::validTabs)
    val draft=LocalVault("harw.normal.chatdraft.v1",::validDraft)
}

@Composable
private fun StoredCopy(name:String,vault:LocalVault,items:List<String>,allowed:Boolean,
                       onRead:(List<String>)->Unit) {
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    var frozen by remember {mutableStateOf(emptyList<String>())}
    val currentRead by rememberUpdatedState(onRead)
    fun perform(action:String) {
        if(busy) return
        busy=true
        val data=if(action=="Ersetzen") frozen else emptyList()
        frozen=emptyList()
        currentRead(emptyList())
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO) {
                    when(action) {
                        "Ersetzen" -> if(vault.save(context,data)) data else null
                        "Löschen" -> if(vault.delete(context)) emptyList() else null
                        else -> vault.read(context)
                    }
                }
                status=when {
                    result==null -> "Nicht bestätigt · Speicher oder Schlüssel nicht verfügbar. Löschung ggf. teilweise."
                    action=="Ersetzen" -> "Gerätekopie gespeichert"
                    action=="Löschen" -> { currentRead(emptyList()); "Gerätekopie gelöscht" }
                    result.isEmpty() -> { currentRead(emptyList()); "Keine Gerätekopie" }
                    else -> { currentRead(result); "Vorschau geladen" }
                }
            } finally { busy=false }
        }
    }
    Text(name,style=MaterialTheme.typography.titleMedium)
    MenuRow("edit","Ersetzen",allowed && !busy) {frozen=items.toList();confirm="Ersetzen"}
    MenuRow("browser","Vorschau laden",!busy) {perform("Laden")}
    MenuRow("close","Gerätekopie löschen",!busy) {confirm="Löschen"}
    if(status.isNotEmpty()) Text(status)
    confirm?.let { action ->
        AlertDialog(onDismissRequest={confirm=null;frozen=emptyList()},title={Text("$name · $action?")},
            text={Text("Nur die verschlüsselte Gerätekopie im normalen Profil ist betroffen. Aktuelle Sitzungsdaten bleiben erhalten.")},
            confirmButton={TextButton({confirm=null; perform(action)},enabled=action!="Ersetzen" || (allowed && frozen==items)) {Text(action)}},
            dismissButton={TextButton({confirm=null;frozen=emptyList()}) {Text("Abbrechen")}})
    }
}

@Composable
internal fun SavedTabs(origins:List<String>,canOpen:Boolean,open:(String)->Unit) {
    var saved by remember { mutableStateOf(emptyList<String>()) }
    Text("Nur HTTPS-Startadressen · keine Pfade, Formulare oder Anmeldedaten. Laden öffnet keine Website.")
    StoredCopy("Tabs · ${origins.size} speicherbar",SavedItems.tabs,origins,SavedItems.validTabs(origins)) { saved=it }
    saved.forEachIndexed { index,url ->
        TextButton({ open(url) },enabled=canOpen) { Text("${index+1} · $url öffnen") }
    }
    if (!canOpen && saved.isNotEmpty()) Text("Zum Öffnen erst einen Tab schließen.")
}

@Composable
internal fun DraftControls(session:Session) {
    val chat=session.current
    // The legacy profile key carries no peer identity or permission.
    if(chat.exchange!=null) return
    var saved by remember(chat) { mutableStateOf("") }
    val data=listOf(chat.draft)
    Text("Ein Entwurf pro normalem Profil. Keine Nachrichten oder API-Einstellungen. Keine Geheimnisse eingeben.")
    StoredCopy("Chat-Entwurf",SavedItems.draft,data,!chat.busy && SavedItems.validDraft(data)) {
        if(session.current===chat && session.pane=="draft") saved=it.singleOrNull().orEmpty()
    }
    if (saved.isNotEmpty()) {
        Text(saved)
        TextButton({
            if(session.current!==chat || session.pane!="draft") return@TextButton
            val fresh=Conversation().also { it.draft=saved }
            session.chats.add(fresh)
            session.current=fresh
            saved=""
        },enabled=session.chats.size<12) { Text("Als neues Gespräch öffnen") }
    }
}

// Explicit, separate from the origin-only archive. Loading is a local preview.
@Composable
internal fun LayoutCopy(tabs:List<DormantTab>,room:Int,append:(List<DormantTab>)->Unit) {
    var preview by remember {mutableStateOf(emptyList<DormantTab>())}
    val fields=TabLayout.encode(tabs)
    Text("Diese Kopie enthält nur die HTTPS-Startadressen der geöffneten Websites, Reihenfolge, Pins und selbst eingegebene Gruppen-, Themen- und Werknamen. Keine Geheimnisse als Namen verwenden.")
    StoredCopy("Tab-Anordnung · ${tabs.size} speicherbar",SavedItems.layout,fields,TabLayout.decode(fields)!=null) {
        preview=TabLayout.decode(it).orEmpty()
    }
    if(preview.isNotEmpty()) {
        preview.forEachIndexed { index,item ->
            Text("${index+1} · ${item.origin}")
            if(item.caption.isNotEmpty()) Text(item.caption,style=MaterialTheme.typography.bodySmall)
        }
        Text("Die Kopie wird an die ruhenden Tabs angehängt. Erst das Öffnen eines einzelnen Tabs verbindet dich mit der Website.")
        if(room<preview.size) Text("Zu wenig Platz für die vollständige Liste.")
        MenuRow("tabs","Als ruhende Tabs übernehmen",room>=preview.size) {
            val approved=preview
            preview=emptyList()
            append(approved)
        }
    }
}
