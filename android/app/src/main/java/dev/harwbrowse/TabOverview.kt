package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun TabOverview(tabs:List<Tab>,rows:List<TabRow>,active:Tab,manual:List<String>,sort:TabSort,
    initialQuery:String,order:(List<String>)->Unit,sorting:(TabSort)->Unit,select:(Tab)->Unit,
    closeTab:(Tab)->Unit,sleep:(Tab)->Unit,rest:List<DormantTab>,restore:(Int)->Unit,
    discard:(Int)->Unit,chatOpen:Boolean,chatActive:Boolean,action:(String)->Unit,close:()->Unit,grouping:OverviewGrouping,groupBy:(OverviewGrouping)->Unit) {
    var query by remember {mutableStateOf(initialQuery)}
    var editing by remember {mutableStateOf<String?>(null)}
    var pending by remember {mutableStateOf<Tab?>(null)}
    var chooseGroup by remember {mutableStateOf(false)}
    var sortingMenu by remember {mutableStateOf(false)}
    val c=MaterialTheme.colorScheme
    val matches=tabGroups(rows,false,false,query,sort,manual).map {it.second.single()}
    val ids=tabGroups(rows,false,false,"",sort,manual).map {it.second.single().id}
    val showChat=chatOpen && "Chat".contains(query.trim(),true)
    val resting=rest.withIndex().filter { (_,entry) ->
        entry.origin.contains(query.trim(),true) || entry.caption.contains(query.trim(),true)
    }
    ScreenPage("Tabs verwalten",close) {
        OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,
            label={Text("Tabs durchsuchen")},leadingIcon={Glyph("search")},shape=RoundedCornerShape(16.dp),
            trailingIcon={if(query.isNotEmpty()) ActionIcon("close","Suche löschen") {query=""}})
        @Composable fun filters(modifier:Modifier) {
            Box(modifier) {
                TabFilter("Gruppieren",if(grouping==OverviewGrouping.Flat)"Keine" else grouping.label) {chooseGroup=true}
                DropdownMenu(chooseGroup,{chooseGroup=false}) {
                    OverviewGrouping.entries.forEach { option ->
                        DropdownMenuItem({Text(option.label)}, {groupBy(option);chooseGroup=false})
                    }
                }
            }
            Box(modifier) {
                TabFilter("Sortieren",if(manual.isEmpty())sort.label else "Manuell") {sortingMenu=true}
                DropdownMenu(sortingMenu,{sortingMenu=false}) {
                    TabSort.entries.forEach { choice ->
                        DropdownMenuItem({Text(choice.label)}, {order(emptyList()); sorting(choice); sortingMenu=false})
                    }
                }
            }
        }
        if(LocalDensity.current.fontScale>1.3f) filters(Modifier.fillMaxWidth())
        else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {filters(Modifier.weight(1f))}
        if(showChat) InternalChatCard(chatActive,action)
        if(matches.isEmpty() && resting.isEmpty() && !showChat)
            Text("Keine passenden Tabs",color=c.onSurfaceVariant)
        overviewGroups(matches,grouping).forEach { (name,group) ->
            if(name.isNotEmpty()) TabHeading(name,group.size)
            group.forEach { row ->
                val peers=group.filter {it.pinned==row.pinned}.map {it.id}
                val item=tabs.first {it.id==row.id}
                val current=!chatActive && item===active
                val open=editing==row.id
                key(row.id) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainer)
                        .background(if(current)c.primary.copy(alpha=.09f) else androidx.compose.ui.graphics.Color.Transparent)) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min=68.dp).semantics {selected=current}
                                .clickable(role=androidx.compose.ui.semantics.Role.Button) {select(item)}.padding(start=8.dp,top=8.dp,bottom=8.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                TabImage(item,48.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(row.title.ifBlank { "Tab ${row.created+1}" },fontSize=14.sp,lineHeight=19.sp,
                                        maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold,
                                        color=if(current)c.primary else c.onSurface)
                                    Text(row.origin.removePrefix("https://"),fontSize=13.sp,lineHeight=18.sp,
                                        maxLines=1,overflow=TextOverflow.Ellipsis,color=c.onSurfaceVariant)
                                    val stats=if(row.visits==1L)"1 Aufruf" else "${row.visits} Aufrufe"
                                    Text(listOf(if(current)"Aktiv" else "",stats,row.category,row.topic,row.workLabel)
                                        .filter {it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.labelSmall,
                                        maxLines=1,overflow=TextOverflow.Ellipsis,color=c.onSurfaceVariant)
                                }
                            }
                            ActionIcon("pin",if(item.pinned)"Lösen" else "Anheften",
                                tint=if(item.pinned)c.primary else c.onSurfaceVariant) {item.pinned=!item.pinned}
                            ActionIcon(if(open)"up" else "more",if(open)"Optionen schließen" else "Tab bearbeiten",
                                tint=if(open)c.primary else c.onSurfaceVariant) {editing=if(open)null else item.id}
                            ActionIcon("close","Tab ${row.created+1} schließen",tabs.size>1 && !item.busy,
                                tint=c.onSurfaceVariant) {closeTab(item)}
                        }
                        if(open) Column(Modifier.padding(horizontal=12.dp,vertical=8.dp),
                            verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            HorizontalDivider(color=c.outlineVariant)
                            Text(row.origin,color=c.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text("Reihenfolge",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                                ActionIcon("up","Hoch",peers.first()!=item.id) {order(moveWithinTier(ids,peers,item.id,-1))}
                                ActionIcon("down","Runter",peers.last()!=item.id) {order(moveWithinTier(ids,peers,item.id,1))}
                            }
                            if(query.isNotBlank()) Text("Zum Verschieben die Suche löschen.",style=MaterialTheme.typography.bodySmall)
                            MenuRow("minimize","Tab ruhen lassen",directOrigin(row.origin)==row.origin && !item.busy && rest.size<32) {pending=item}
                            Text("Gruppennamen bleiben in dieser Sitzung, bis du die Tab-Anordnung ausdrücklich speicherst. Diese Angaben geben keinen Zugriff auf den Übersetzungsspeicher.",
                                style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
                            OutlinedTextField(item.category,{item.category=it.take(40)},Modifier.fillMaxWidth(),
                                label={Text("Eigene Gruppe")},singleLine=true)
                            OutlinedTextField(item.topic,{item.topic=it.take(60)},Modifier.fillMaxWidth(),
                                label={Text("Thema")},singleLine=true)
                            OutlinedTextField(item.workLabel,{item.workLabel=it.take(100)},Modifier.fillMaxWidth(),
                                label={Text("Werk")},singleLine=true)
                            MenuRow("up","Fertig") {editing=null}
                        }
                    }
                }
            }
        }
        if(resting.isNotEmpty()) TabHeading("Ruhende Tabs",resting.size)
        resting.forEach { (i,entry) ->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).heightIn(min=48.dp)
                    .clickable(enabled=tabs.size<8,role=androidx.compose.ui.semantics.Role.Button) {restore(i)}.padding(horizontal=8.dp,vertical=6.dp),
                    verticalArrangement=Arrangement.Center) {
                    Text(entry.origin,style=MaterialTheme.typography.bodyMedium,color=if(tabs.size<8)c.primary else c.onSurfaceVariant)
                    if(entry.caption.isNotEmpty()) Text(entry.caption,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
                }
                ActionIcon("close","Ruhenden Tab entfernen",tint=c.onSurfaceVariant) {discard(i)}
            }
        }
    }
    pending?.let { item ->
        val origin=item.origin
        AlertDialog(onDismissRequest={pending=null},title={Text("Tab ruhen lassen?")},
            text={Text("Die Startadresse $origin, Pins und eigene Gruppennamen bleiben in der Sitzung. Die Seite wird geschlossen. Pfad, Formulare und Navigation gehen verloren.")},
            confirmButton={TextButton({pending=null; if(item.origin==origin) sleep(item)}) {Text("Ruhen lassen")}},
            dismissButton={TextButton({pending=null}) {Text("Abbrechen")}})
    }
}

@Composable
private fun TabHeading(title:String,count:Int) {
    Text("$title · $count",Modifier.padding(top=6.dp).semantics {heading()},
        style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
}

@Composable
private fun TabFilter(label:String,value:String,open:()->Unit) {
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp).clip(RoundedCornerShape(14.dp))
        .background(c.surfaceContainer).clickable(role=androidx.compose.ui.semantics.Role.Button,onClick=open)
        .padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label,style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
            Text(value,style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Glyph("down",Modifier.size(18.dp))
    }
}
