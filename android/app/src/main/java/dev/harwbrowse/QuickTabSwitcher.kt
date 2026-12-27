package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.unit.Dp

@Composable
internal fun TabImage(tab:Tab,width:androidx.compose.ui.unit.Dp) {
    val c=MaterialTheme.colorScheme
    val image=if(tab.demo)tab.preview else tab.siteIcon
    Box(Modifier.width(width).aspectRatio(16f/9f)
        .clip(RoundedCornerShape(10.dp)).background(c.surfaceContainerLow),contentAlignment=Alignment.Center) {
        if(image!=null && !image.isRecycled)
            Image(image.asImageBitmap(),null,if(tab.demo)Modifier.fillMaxSize() else Modifier.size(24.dp))
        else if(directOrigin(tab.origin)==tab.origin) Text(tab.origin.removePrefix("https://").take(1).uppercase(),color=c.primary)
        else CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {Glyph("browser",Modifier.size(20.dp))}
    }
}

@Composable
internal fun BoxScope.QuickTabSwitcher(tabs:List<Tab>,active:Tab,rows:List<TabRow>,grouped:Boolean,
    sleeping:List<DormantTab>,chatOpen:Boolean,chatActive:Boolean,select:(Tab)->Unit,close:(Tab)->Unit,restore:(Int)->Unit,action:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    val byId=tabs.associateBy {it.id}
    val groups=quickProjection(rows,grouped)
    val selectedGroup=if(chatActive && chatOpen) groups.size else
        groups.indexOfFirst { group -> group.any {it.id==active.id} }.coerceAtLeast(0)
    var expanded by remember(grouped) { mutableStateOf<String?>(null) }
    var showRest by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.align(Alignment.BottomStart).padding(horizontal=12.dp,vertical=16.dp)
        .widthIn(max=352.dp).fillMaxWidth()) {
        val scale=LocalDensity.current.fontScale
        val cap=if(maxHeight<440.dp) maxHeight else maxOf(320.dp,maxHeight*.67f)
        val compact=cap<300.dp || scale>1.3f
        val narrow=maxWidth<=346.dp || scale>1.3f
        val tiny=maxWidth<=336.dp || scale>1.3f
        // At small heights, use one continuous scroll instead of starving the loaded list.
        val scrollAll=cap<204.dp || (scale>1.5f && cap<268.dp)
        // In very short windows the header is a lazy item preceding the domain groups.
        val firstVisible=if(scrollAll && selectedGroup>0) selectedGroup+1 else selectedGroup
        val list=rememberLazyListState(initialFirstVisibleItemIndex=firstVisible)
        // Expanding the last visible group should reveal its children. Anchor to the
        // active older child when it is deeper than the available list viewport.
        LaunchedEffect(expanded) {
            val id=expanded ?: return@LaunchedEffect
            val index=groups.indexOfFirst {quickKey(it.first(),grouped)==id}
            if(index<0 || groups[index].size<2) return@LaunchedEffect
            val selected=if(chatActive) -1 else groups[index].indexOfFirst {it.id==active.id}
            val start=index + (if(scrollAll)1 else 0)
            val childIndex=maxOf(1,selected)
            val target=start+childIndex
            val childKey="child/"+groups[index][childIndex].id
            fun fullyVisible():Boolean {
                val info=list.layoutInfo
                val child=info.visibleItemsInfo.firstOrNull {it.key==childKey} ?: return false
                return child.offset>=info.viewportStartOffset && child.offset+child.size<=info.viewportEndOffset
            }
            if(!fullyVisible()) {
                list.scrollToItem(start)
                if(selected>0 && !fullyVisible()) list.scrollToItem(target)
            }
        }
        @Composable fun header() {
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Offene Tabs",Modifier.weight(1f).padding(start=6.dp).semantics {heading()},
                    fontSize=16.sp,lineHeight=21.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                ActionIcon("close","Übersicht schließen") {action("idle")}
            }
        }
        @Composable fun footer() {
            HorizontalDivider(color=c.outlineVariant.copy(alpha=.65f))
            Row(Modifier.fillMaxWidth().padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Row(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(14.dp))
                    .clickable(role=androidx.compose.ui.semantics.Role.Button) {action("manage")}.padding(horizontal=10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    CompositionLocalProvider(LocalContentColor provides c.primary) {Glyph("tabs",Modifier.size(20.dp))}
                    Text("Tabs verwalten",Modifier.weight(1f),fontSize=14.sp,lineHeight=20.sp,
                        fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                IconButton({action("new")},Modifier.size(48.dp).semantics {contentDescription="Tab hinzufügen"},
                    enabled=tabs.size<8 && !active.busy,
                    colors=IconButtonDefaults.iconButtonColors(contentColor=c.primary)) {
                    Box(Modifier.size(36.dp).background(c.primaryContainer,CircleShape),contentAlignment=Alignment.Center) {
                        Glyph("plus",Modifier.size(22.dp))
                    }
                }
            }
        }
        @Composable fun sleepingRows() {
            HorizontalDivider(color=c.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).semantics {
                stateDescription=if(showRest)"Ausgeklappt" else "Eingeklappt"
            }.clickable(role=androidx.compose.ui.semantics.Role.Button) {showRest=!showRest}.padding(horizontal=10.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Text("Ruhende Tabs · ${sleeping.size}",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,
                    color=if(showRest)c.primary else c.onSurfaceVariant)
                Glyph(if(showRest)"up" else "down",Modifier.size(18.dp))
            }
            if(showRest) {
                if(tabs.size>=8) Text("Zum Öffnen zuerst einen Tab schließen.",
                    Modifier.padding(horizontal=10.dp,vertical=4.dp),style=MaterialTheme.typography.bodySmall,
                    color=c.onSurfaceVariant)
                val area=if(compact) Modifier else Modifier.heightIn(max=minOf(maxHeight*.28f-48.dp,cap-240.dp))
                    .verticalScroll(rememberScrollState())
                Column(area) {
                    sleeping.forEachIndexed { i,item ->
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                            .clickable(enabled=tabs.size<8,role=UiRole.Button,onClickLabel="Tab wieder öffnen") {restore(i)}
                            .padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {
                                Glyph("history",Modifier.size(18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.origin.removePrefix("https://"),fontSize=14.sp,lineHeight=18.sp,
                                    color=if(tabs.size<8)c.onSurface else c.onSurfaceVariant,
                                    maxLines=1,overflow=TextOverflow.Ellipsis)
                                if(item.caption.isNotEmpty()) Text(item.caption,fontSize=13.sp,lineHeight=17.sp,
                                    color=c.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if(tabs.size<8) Glyph("forward",Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        Surface(Modifier.fillMaxWidth().heightIn(max=cap),shape=RoundedCornerShape(24.dp),
            color=c.surfaceContainer,border=BorderStroke(1.dp,c.outlineVariant.copy(alpha=.65f)),shadowElevation=2.dp) {
            Column(Modifier.padding(horizontal=10.dp)) {
                if(!scrollAll) header()
                LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth(),state=list) {
                    if(scrollAll) item {header()}
                    groups.forEach { group ->
                        val id=quickKey(group.first(),grouped)
                        val open=group.size>1 && expanded==id
                        val sibling=group.firstOrNull { !chatActive && it.id==active.id }
                        item(key=id) {
                            val tab=byId[group.first().id] ?: return@item
                            val width=when {
                                group.size>1 -> if(tiny)44.dp else 66.dp
                                narrow -> 64.dp
                                else -> 88.dp
                            }
                            QuickTabRow(group.first(),tab,width,sibling?.id==tab.id,tabs.size>1,
                                {select(tab)},{close(tab)},others=group.size-1,open=open,
                                activeChild=sibling?.takeIf { !open && it.id!=tab.id },
                                toggle={expanded=if(open)null else id})
                        }
                        if(open) group.drop(1).forEach { row ->
                            item(key="child/"+row.id) {
                                val tab=byId[row.id] ?: return@item
                                QuickTabRow(row,tab,52.dp,sibling?.id==row.id,tabs.size>1,
                                    {select(tab)},{close(tab)},child=true)
                            }
                        }
                    }
                    if(chatOpen) item(key=CHAT_TAB_ID) {InternalChatCard(chatActive,action)}
                    if(compact && sleeping.isNotEmpty()) item {sleepingRows()}
                    if(scrollAll) item {footer()}
                }
                if(!compact && sleeping.isNotEmpty()) sleepingRows()
                if(!scrollAll) footer()
            }
        }
    }
}

@Composable
private fun QuickTabRow(row:TabRow,tab:Tab,width:Dp,current:Boolean,canClose:Boolean,
    select:()->Unit,close:()->Unit,child:Boolean=false,others:Int=0,open:Boolean=false,
    activeChild:TabRow?=null,toggle:()->Unit={}) {
    val c=MaterialTheme.colorScheme
    val origin=row.origin.removePrefix("https://")
    val blank=!tab.demo && tab.address.isBlank() && row.origin=="Neuer Tab" && row.title.isBlank()
    val title=if(blank)"Tab ${row.created+1}" else row.title.ifBlank {origin.ifBlank {"Tab ${row.created+1}"}}
    val site=origin.takeIf { !blank && it.isNotBlank() && !title.equals(it,ignoreCase=true) }
    val activeLabel=activeChild?.let { "Tab ${it.created+1} aktiv" }
    Row(Modifier.fillMaxWidth().padding(start=if(child)12.dp else 0.dp,bottom=2.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(if(current || activeChild!=null)c.primary.copy(alpha=.09f) else Color.Transparent),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min=if(child || blank)48.dp else 54.dp).semantics {
                selected=current
                if(blank) stateDescription="Neuer Tab"
            }
            .clickable(role=androidx.compose.ui.semantics.Role.Button,onClick=select).padding(start=8.dp,top=3.dp,bottom=3.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Box {
                if(blank) Box(Modifier.size(32.dp),contentAlignment=Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides if(current)c.primary else c.onSurfaceVariant) {
                        Glyph("browser",Modifier.size(20.dp))
                    }
                } else TabImage(tab,width)
                if(current && !blank) Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(9.dp)
                    .background(c.primary,CircleShape).border(1.dp,c.surface,CircleShape))
                if(row.pinned) Box(Modifier.size(18.dp).background(c.primaryContainer,CircleShape),
                    contentAlignment=Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides c.primary) {
                        Glyph("pin",Modifier.size(13.dp).semantics {contentDescription="Angeheftet"})
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title,fontSize=14.sp,lineHeight=18.sp,
                    fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=if(current)c.primary else c.onSurface)
                if(site!=null) Text(site,fontSize=13.sp,lineHeight=17.sp,maxLines=1,
                    overflow=TextOverflow.Ellipsis,color=c.onSurfaceVariant)
                if(activeLabel!=null) Text(activeLabel,color=c.primary,fontSize=12.sp,lineHeight=16.sp)
            }
        }
        if(others>0) {
            val angle by animateFloatAsState(if(open)180f else 0f,label="Tabgruppe")
            IconButton(toggle,Modifier.size(48.dp).semantics {
                contentDescription=if(open)"Gruppe schließen" else "Weitere Tabs anzeigen"
                val count=if(others==1)"Ein weiterer Tab" else "$others weitere Tabs"
                stateDescription=count + (if(open)" · Ausgeklappt" else " · Eingeklappt")
            }) {
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("+$others",fontSize=12.sp,lineHeight=15.sp,color=c.primary,maxLines=1)
                    Glyph("down",Modifier.size(16.dp).rotate(angle))
                }
            }
        }
        if(canClose) ActionIcon("close","Tab ${row.created+1} schließen",!tab.busy,
            tint=c.onSurfaceVariant,action=close)
    }
}

internal const val CHAT_TAB_ID="internal/chat"

@Composable
internal fun InternalChatCard(active:Boolean,action:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(bottom=2.dp).clip(RoundedCornerShape(14.dp))
        .background(if(active)c.primary.copy(alpha=.09f) else Color.Transparent),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min=48.dp).semantics {selected=active}
            .clickable(role=androidx.compose.ui.semantics.Role.Button) {action("chat")}.padding(horizontal=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(32.dp).background(c.primaryContainer,CircleShape),contentAlignment=Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides c.primary) {Glyph("chat",Modifier.size(20.dp))}
            }
            Text("Chat",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=if(active)c.primary else c.onSurface)
        }
        ActionIcon("close","Chat-Tab schließen",tint=c.onSurfaceVariant) {action("closeChat")}
    }
}
