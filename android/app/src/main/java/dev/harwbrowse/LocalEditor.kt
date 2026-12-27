package dev.harwbrowse

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal enum class LocalGroup(val wire:String,val label:String,val source:List<String>,val sample:List<String>) {
    Heading("heading","Titel",listOf("The port"),listOf("Der Hafen")),
    Prose("prose","Absatz",listOf("Rain on ","blue"," boats."),listOf("Regen auf ","blauen"," Booten.")),
    Note("footnote","Fußnote",listOf("At dawn."),listOf("Bei Tagesanbruch."));

    fun valid(values:List<String>)=values.size==source.size && values.all { s ->
        s.isNotBlank() && s.length<=128 && s.none { it.isISOControl() || it=='<' || it=='>' || it.isSurrogate() }
    }
    val vault=LocalVault("harw.normal.fixture.port.v1.en.de.$wire",::valid)
}

@Composable
internal fun LocalEditor(context:Context,apply:(LocalGroup,List<String>)->Unit) {
    var group by remember { mutableStateOf(LocalGroup.Prose) }
    var values by remember(group) { mutableStateOf(group.sample) }
    var consent by remember(group,values) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember(group) { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    fun store(action:String) {
        busy=true
        val selected=group
        val copy=values.toList()
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO) {
                    when(action) {
                        "save" -> if (selected.vault.save(context,copy)) copy else null
                        "delete" -> if (selected.vault.delete(context)) emptyList() else null
                        else -> selected.vault.read(context)
                    }
                }
                status=when {
                    result==null -> "Nicht bestätigt · Schlüssel oder Speicher prüfen. Löschen evtl. unvollständig."
                    action=="delete" -> { values=selected.sample; "Gerätekopie gelöscht" }
                    result.isEmpty() -> "Keine Gerätekopie"
                    action=="save" -> "Verschlüsselt gespeichert"
                    else -> { values=result; "Geladen · vor Anwendung prüfen" }
                }
                consent=false
            } finally { busy=false }
        }
    }
    Column(Modifier.padding(horizontal=12.dp)) {
        Text("Eigener Beispieltext · The port · v1",style=MaterialTheme.typography.titleMedium)
        Text("Englisch → Deutsch · Nur dieses Gerät · 0 API-Aufrufe · 0 €")
        Text("Vorgegebene Übersetzung bearbeiten. Kursivschrift und Reihenfolge bleiben erhalten.")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            LocalGroup.entries.forEach { g ->
                FilterChip(group==g,{group=g},{Text(g.label)},enabled=!busy)
            }
        }
        group.source.forEachIndexed { i,source ->
            OutlinedTextField(values[i],{ v -> values=values.toMutableList().also { it[i]=v.take(128) }; status="" },
                Modifier.fillMaxWidth(),singleLine=true,enabled=!busy,label={Text("„$source“")})
        }
        Row {
            Checkbox(consent,{consent=it},enabled=!busy)
            Text("Diese Gruppe im lokalen Beispiel ersetzen")
        }
        Button({ apply(group,values.toList()) },enabled=consent && !busy && group.valid(values)) {
            Text("Gruppe anwenden")
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({store("save")},enabled=!busy && group.valid(values)) {Text("Gerätekopie ersetzen")}
            TextButton({store("load")},enabled=!busy) {Text("Laden")}
            TextButton({store("delete")},enabled=!busy) {Text("Gerätekopie löschen")}
        }
        if(status.isNotEmpty()) Text(status)
    }
}
