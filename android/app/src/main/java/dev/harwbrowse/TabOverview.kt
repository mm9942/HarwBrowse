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
    var optimizing by remember {mutableStateOf(false)}
    val c=MaterialTheme.colorScheme
    val matches=tabGroups(overviewSearchRows(rows,active.isPrivate,query),false,false,query,sort,manual).map {it.second.single()}
    val ids=tabGroups(rows,false,false,"",sort,manual).map {it.second.single().id}
    val showChat=chatOpen && "Chat".contains(query.trim(),true)
    val resting=rest.withIndex().filter { (_,entry) ->
        entry.origin.contains(query.trim(),true) || entry.caption.contains(query.trim(),true)
    }
    ScreenPage(if(optimizing) "Optimizer" else "Fensterübersicht",close) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text(if(optimizing) "Ressourcen verwalten" else "${tabs.size} offene Tabs",
                Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            FilledTonalButton({action("new")},enabled=tabs.size<8 && !active.busy) {
                Glyph("plus",Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Neu")
            }
        }
        OverviewNavigation(optimizing,active.isPrivate,{optimizing=false},{optimizing=true},action)
        if(optimizing) {
            Text("${tabs.size} geladen · ${rest.size} ruhend",style=MaterialTheme.typography.titleLarge)
            Text("Ruhende Tabs geben ihre WebView frei. Nur die Startadresse und Gruppenzuordnung bleiben erhalten.",
                color=c.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
            val eligible=tabs.filter {!active.isPrivate && it!==active && !it.isPrivate && !it.pinned && !it.busy && directOrigin(it.origin)==it.origin}
            if(eligible.isEmpty()) Text("Keine inaktiven Tabs zum Ruhen verfügbar.",color=c.onSurfaceVariant)
            eligible.forEach { item ->
                MenuRow("minimize",item.title.ifBlank { item.origin },rest.size<32) {pending=item}
            }
            if(rest.isNotEmpty()) {
                TabHeading("Ruhende Tabs",rest.size)
                rest.forEachIndexed { index,entry ->
                    MenuRow("browser",entry.caption.ifBlank { entry.origin },tabs.size<8){restore(index)}
                }
            }
        } else {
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
            val columns=if(LocalDensity.current.fontScale>1.3f) 1 else 2
            group.chunked(columns).forEach { pair ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    pair.forEach { row ->
                        val item=tabs.first {it.id==row.id}
                        val current=!chatActive && item===active
                        key(row.id) {
                            OverviewCard(row,item,current,tabs.size>1,Modifier.weight(1f),
                                {select(item)},{closeTab(item)},{editing=if(editing==row.id)null else row.id})
                        }
                    }
                    if(pair.size<columns) Spacer(Modifier.weight(1f))
                }
                val row=pair.firstOrNull {it.id==editing}
                if(row!=null) {
                    val item=tabs.first {it.id==row.id}
                    val peers=group.filter {it.pinned==row.pinned}.map {it.id}
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(c.surfaceContainer).padding(12.dp),
                        verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(row.origin,color=c.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Reihenfolge",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                            ActionIcon("up","Hoch",query.isBlank() && peers.first()!=item.id) {order(moveWithinTier(ids,peers,item.id,-1))}
                            ActionIcon("down","Runter",query.isBlank() && peers.last()!=item.id) {order(moveWithinTier(ids,peers,item.id,1))}
                        }
                        if(query.isNotBlank()) Text("Zum Verschieben die Suche löschen.",style=MaterialTheme.typography.bodySmall)
                        MenuRow("minimize","Tab ruhen lassen",!item.isPrivate && directOrigin(row.origin)==row.origin && !item.busy && rest.size<32) {pending=item}
                        Text(if(item.isPrivate)"Private Gruppen und Themen bleiben nur in diesem offenen Tab." else "Gruppen und Themen sind lokal. Sie werden mit der Tab-Anordnung gespeichert.",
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
private fun OverviewNavigation(optimizing:Boolean,privateMode:Boolean,showTabs:()->Unit,showOptimizer:()->Unit,action:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    val entries=buildList<Triple<String,String,()->Unit>> {
        add(Triple("tabs","Tabs",showTabs))
        if(!privateMode) {
            add(Triple("star","Favoriten",{action("favorites")}))
            add(Triple("history","Verlauf",{action("history")}))
        }
        add(Triple("eye","Privacy",{action("privacy")}))
        add(Triple("minimize","Optimizer",showOptimizer))
    }
    val large=LocalDensity.current.fontScale>1.3f
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer)
        .then(if(large)Modifier.horizontalScroll(rememberScrollState()) else Modifier)
        .padding(4.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        entries.forEach { (icon,label,open)->
            val selected=(icon=="tabs" && !optimizing)||(icon=="minimize" && optimizing)
            Column((if(large)Modifier.width(100.dp) else Modifier.weight(1f))
                .heightIn(min=64.dp).clip(RoundedCornerShape(14.dp))
                .background(if(selected)c.primaryContainer else c.surfaceContainer)
                .semantics{this.selected=selected}
                .clickable(role=androidx.compose.ui.semantics.Role.Tab,onClick=open)
                .padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(5.dp)) {
                CompositionLocalProvider(LocalContentColor provides if(selected)c.primary else c.onSurfaceVariant) {
                    Glyph(icon,Modifier.size(21.dp))
                }
                Text(label,style=MaterialTheme.typography.labelSmall,
                    color=if(selected)c.primary else c.onSurfaceVariant,maxLines=1,
                    overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun OverviewCard(row:TabRow,item:Tab,current:Boolean,canClose:Boolean,modifier:Modifier,
    select:()->Unit,close:()->Unit,edit:()->Unit) {
    val c=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(20.dp)
    Surface(modifier,shape=shape,color=if(current)c.primaryContainer else c.surfaceContainer,
        border=BorderStroke(if(current)2.dp else 1.dp,if(current)c.primary else c.outlineVariant)) {
        Column(Modifier.padding(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(row.title.ifBlank {"Tab ${row.created+1}"},Modifier.weight(1f),
                    color=if(current)c.primary else c.onSurface,fontWeight=FontWeight.SemiBold,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                ActionIcon("close","Tab ${row.created+1} schließen",canClose && !item.busy,
                    tint=c.onSurfaceVariant,action=close)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .semantics {selected=current}.clickable(role=androidx.compose.ui.semantics.Role.Button,onClick=select),
                contentAlignment=Alignment.Center) {
                TabImage(item,maxWidth)
            }
            Text(row.origin.removePrefix("https://"),Modifier.padding(top=6.dp),maxLines=1,
                overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(listOf(if(current)"Aktiv" else "",if(item.isPrivate)"Privat" else "",if(item.pinned)"Pin" else "",
                    "${row.visits} Aufrufe").filter {it.isNotBlank()}.joinToString(" · "),
                    Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
                ActionIcon("pin",if(item.pinned)"Lösen" else "Anheften",
                    tint=if(item.pinned)c.primary else c.onSurfaceVariant) {item.pinned=!item.pinned}
                ActionIcon("more","Tab bearbeiten",tint=c.onSurfaceVariant,action=edit)
            }
        }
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
