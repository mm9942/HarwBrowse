package dev.harwbrowse

import androidx.compose.material3.*
import androidx.compose.runtime.*
import dev.harwbrowse.tabs.TabLedger
import dev.harwbrowse.tabs.TabLedgerPersistence
import kotlinx.coroutines.launch

// Manual checkpoint only. No page path, document title, history or WebView state.
@Composable
internal fun LedgerControls(storage: TabLedgerPersistence, current: List<DormantTab>, sleeping: List<DormantTab>,
    adopt:(TabLedger, Boolean)->Boolean) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val live by rememberUpdatedState(current)
    val liveSleeping by rememberUpdatedState(sleeping)
    val adoptLatest by rememberUpdatedState(adopt)
    fun allowed(row: DormantTab) = directOrigin(row.origin)==row.origin &&
        allowsNavigation(false,row.origin) && TabLayout.decode(TabLayout.encode(listOf(row)))!=null

    Text("Verschlüsselte Tab-Kopie",style=MaterialTheme.typography.titleMedium)
    Text("Nur HTTPS-Ursprünge, eigene Gruppen, Beschriftungen und Pins. Kein automatisches Laden.")
    MenuRow("tabs","Aktuelle Tabs sichern (${current.size})",!busy && current.isNotEmpty()) {pending="save"}
    MenuRow("history","Als ruhende Tabs laden",!busy) {pending="load"}
    MenuRow("close","Kopie und Schlüssel löschen",!busy) {pending="delete"}
    if(message.isNotEmpty()) Text(message)
    if(pending.isEmpty()) return
    val action=pending
    val frozen=remember(action) {current.toList()}
    val before=remember(action) {sleeping.toList()}
    val question=when(action) {
        "save" -> "Gespeicherte Kopie durch diese Tabs ersetzen?\n"+frozen.joinToString("\n") {it.origin}
        "load" -> "Die ${before.size} ruhenden Tabs durch die gesicherte Liste ersetzen? Aktive Tabs bleiben offen."
        else -> "Nur diese verschlüsselte Kopie und ihren Geräteschlüssel löschen?"
    }
    AlertDialog(onDismissRequest={pending=""},text={Text(question)},
        dismissButton={TextButton({pending=""}) {Text("Abbrechen")}},
        confirmButton={TextButton({
            pending=""
            busy=true
            scope.launch {
                try {
                    if(action=="delete") {
                        message=if(storage.disable()) "Kopie gelöscht" else "Löschung unvollständig. Erneut versuchen."
                        return@launch
                    }
                    val restored=storage.enable(::allowed)
                    message=when {
                        restored==null -> "Kopie nicht lesbar. Keine Änderung."
                        action=="load" -> {
                            val rows=restored.snapshot(TabLedger.GroupBy.NONE).groups.map {it.children.single().layout}
                            when {
                                rows.isEmpty() -> "Keine Kopie vorhanden"
                                rows.size>32 || liveSleeping!=before -> "Ruhende Tabs unverändert"
                                !adoptLatest(restored,false) -> "Auswahl geändert"
                                else -> "${rows.size} ruhende Tabs geladen"
                            }
                        }
                        frozen!=live || frozen.isEmpty() || !frozen.all(::allowed) -> "Auswahl geändert oder nicht zulässig"
                        else -> {
                            if(adoptLatest(restored,true) && storage.save(restored)) "Kopie gesichert" else "Speichern fehlgeschlagen"
                        }
                    }
                } finally { busy=false }
            }
        }) {Text("Bestätigen")}})
}
