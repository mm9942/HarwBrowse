package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The existing origin-scoped privacy policy stays intact: no path,
 * query, login tokens, or page text become a history entry here. */
@Composable
internal fun SavedOriginList(origins:List<String>,history:Boolean,open:(String)->Unit,
                             historyDetails:Map<String,OriginVisit> = emptyMap(),remove:(String)->Unit) {
    var search by remember {mutableStateOf("")}
    val c=MaterialTheme.colorScheme
    val filtered=origins.filter {it.contains(search.trim(),ignoreCase=true)}
    OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,
        leadingIcon={Glyph("search")},label={Text(if(history)"Verlauf durchsuchen" else "Favoriten durchsuchen")},
        trailingIcon={if(search.isNotEmpty())ActionIcon("close","Suche löschen"){search=""}},
        shape=RoundedCornerShape(18.dp))
    Text(if(history)"Zuletzt besuchte Websites" else "${origins.size} Favoriten",style=MaterialTheme.typography.titleMedium)
    if(filtered.isEmpty()) {
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),color=c.surfaceContainerLow) {
            Column(Modifier.padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalContentColor provides c.primary) {
                    Glyph(if(history)"history" else "star",Modifier.size(30.dp))
                }
                Text(if(search.isNotBlank())"Keine Treffer" else if(history)"Noch kein Verlauf" else "Noch keine Favoriten")
                if(search.isBlank()) Text(if(history)"Websites erscheinen hier bei aktivierter Verlaufsaufnahme."
                    else "Füge Seiten mit dem Stern im Browsermenü hinzu.",
                    style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            }
        }
    }
    filtered.forEach {origin->
        key(origin) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceContainer),
                verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min=64.dp)
                    .clickable(role=Role.Button){open(origin)}.padding(12.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Surface(shape=RoundedCornerShape(12.dp),color=c.primaryContainer) {
                        Box(Modifier.size(40.dp),contentAlignment=Alignment.Center) {
                            Text(origin.substringAfter("://").take(1).uppercase(),color=c.primary)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(origin.substringAfter("://"),maxLines=1,overflow=TextOverflow.Ellipsis)
                        val visit=historyDetails[origin]
                        Text(if(visit!=null&&visit.lastVisited>0L)
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                                .format(java.util.Date(visit.lastVisited))+" · "+visit.count+" Aufrufe"
                            else origin,style=MaterialTheme.typography.labelSmall,
                            color=c.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                ActionIcon("close",if(history)"Aus Verlauf entfernen" else "Favorit entfernen"){remove(origin)}
            }
        }
    }
}

@Composable
internal fun SavedStorageDisclosure(content:@Composable ColumnScope.()->Unit) {
    var expanded by remember {mutableStateOf(false)}
    HorizontalDivider()
    MenuRow(if(expanded)"up" else "down","Gerätespeicher und Datenschutz"){expanded=!expanded}
    if(expanded) Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
}
