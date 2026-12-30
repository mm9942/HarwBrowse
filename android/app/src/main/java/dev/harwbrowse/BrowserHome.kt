package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun BrowserHome(
    favorites:List<String>, groups:List<Pair<String,List<Tab>>>, frequent:List<String>,
    open:(String)->Unit, group:(String)->Unit, all:()->Unit, edit:()->Unit,
    recent:List<String> = emptyList(), history:(()->Unit)?=null, settings:(()->Unit)?=null,
    activate:((Tab)->Unit)?=null
) {
    val c=MaterialTheme.colorScheme
    val pages=groups.filter {it.second.isNotEmpty()}
    val loaded=pages.flatMap {it.second}
    val stars=favorites.distinct()
    val often=frequent.distinct().filterNot {it in stars}.take(4)
    // The caller supplies only history that the user has opted to show.
    val latest=recent.distinct().filterNot {it in often || it in stars}.take(4)
    val empty=stars.isEmpty() && pages.isEmpty() && often.isEmpty() && latest.isEmpty()
    var expanded by remember {mutableStateOf<String?>(null)}
    var moreStars by remember {mutableStateOf(false)}

    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface),contentAlignment=Alignment.TopCenter) {
        val narrow=maxWidth<=360.dp
        val edge=if(narrow)14.dp else 18.dp
        val gap=if(narrow)10.dp else 12.dp
        val short=maxHeight<390.dp
        val large=LocalDensity.current.fontScale>1.35f || (narrow && LocalDensity.current.fontScale>1.1f)
        val columns=if(large)2 else 3
        LazyColumn(Modifier.widthIn(max=620.dp).fillMaxSize(),
            contentPadding=PaddingValues(edge,if(short)8.dp else 18.dp,edge,if(empty)18.dp else 48.dp)) {
            if(empty) {
                item {
                    Column(Modifier.fillMaxWidth().then(if(short || large) Modifier else Modifier.fillParentMaxHeight())
                        .padding(vertical=12.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.Center) {
                        Image(painterResource(R.drawable.harw_globe_lion),null,
                            Modifier.size(if(short)52.dp else 84.dp))
                        Text("Neuer Tab",Modifier.padding(top=12.dp).semantics {heading()},
                            fontSize=26.sp,lineHeight=32.sp,fontWeight=FontWeight.SemiBold)
                        if(!short) Text("Mit dem Stern im Menü legst du hier Favoriten ab.",
                            Modifier.widthIn(max=280.dp).padding(top=8.dp),textAlign=TextAlign.Center,
                            color=c.onSurfaceVariant,fontSize=15.sp,lineHeight=22.sp)
                        Spacer(Modifier.height(if(short)12.dp else 24.dp))
                        val links=buildList {
                            add(Triple("star","Favoriten",edit))
                            if(history!=null) add(Triple("history","Verlauf",history))
                            if(settings!=null) add(Triple("settings","Einstellungen",settings))
                        }
                        if(large) Column(Modifier.widthIn(max=320.dp)) {
                            links.forEach { (icon,label,action) -> MenuRow(icon,label,action=action) }
                        } else Row(Modifier.widthIn(max=if(links.size==1)132.dp else 380.dp).fillMaxWidth(),
                            horizontalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterHorizontally)) {
                            links.forEach { (icon,label,action) ->
                                Column(Modifier.weight(1f)
                                    .clip(RoundedCornerShape(16.dp)).clickable(role=UiRole.Button,onClick=action)
                                    .padding(vertical=8.dp,horizontal=2.dp),
                                    horizontalAlignment=Alignment.CenterHorizontally) {
                                    Box(Modifier.size(44.dp).background(c.primaryContainer,CircleShape),
                                        contentAlignment=Alignment.Center) {
                                        CompositionLocalProvider(LocalContentColor provides c.primary) {
                                            Glyph(icon,Modifier.size(22.dp))
                                        }
                                    }
                                    Text(label,Modifier.padding(top=8.dp),fontSize=13.sp,lineHeight=17.sp,
                                        textAlign=TextAlign.Center,color=c.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.harw_globe_lion),null,Modifier.size(32.dp))
                        Text("HarwBrowse",Modifier.weight(1f).padding(start=10.dp).semantics {heading()},
                            fontSize=24.sp,lineHeight=30.sp,fontWeight=FontWeight.SemiBold)
                        if(settings!=null) ActionIcon("settings","Einstellungen",tint=c.onSurfaceVariant,action=settings)
                    }
                }
            }
            if(stars.isNotEmpty()) {
                item { HomeSection("Favoriten","edit","Favoriten bearbeiten",edit) }
                val visible=if(moreStars) stars else stars.take(columns*2)
                items(visible.chunked(columns)) { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom=gap),horizontalArrangement=Arrangement.spacedBy(gap)) {
                        row.forEach { url ->
                            val tab=loaded.firstOrNull {it.origin==url && !it.discarded}
                            val label=url.removePrefix("https://")
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .clickable(role=UiRole.Button) {open(url)}) {
                                BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(16f/9f)
                                    .background(c.surfaceContainer,RoundedCornerShape(10.dp)),
                                    contentAlignment=Alignment.Center) {
                                    if(tab!=null) TabImage(tab,maxWidth)
                                    else Text(label.removePrefix("www.").take(1).uppercase(),fontSize=21.sp,
                                        fontWeight=FontWeight.SemiBold,color=c.primary)
                                }
                                Text(label,Modifier.padding(top=6.dp),fontSize=14.sp,lineHeight=19.sp,
                                    fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        repeat(columns-row.size) {Spacer(Modifier.weight(1f))}
                    }
                }
                if(stars.size>columns*2) item {
                    TextButton(onClick={moreStars=!moreStars},modifier=Modifier.heightIn(min=48.dp)) {
                        Text(if(moreStars)"Weniger anzeigen" else "Alle ${stars.size} Favoriten")
                    }
                }
            }
            if(pages.isNotEmpty()) item {HomeSection("Offene Gruppen","tabs","Alle Seiten",all)}
            items(pages) { (name,members) ->
                val unfold=expanded==name && activate!=null && members.size>1
                val one=members.singleOrNull()
                val title=if(one!=null && name==one.origin) one.title.ifBlank {name.removePrefix("https://")}
                    else name.removePrefix("https://")
                val detail=if(one!=null) {
                    val host=one.origin.removePrefix("https://")
                    if(host==title) "1 offener Tab" else host
                } else "${members.size} offene Tabs"
                HomePageRow(title,detail,members,when {
                    activate==null || one!=null -> "forward"
                    unfold -> "up"
                    else -> "down"
                }) {
                    when {
                        activate==null -> group(name)
                        one!=null -> activate(one)
                        else -> expanded=if(unfold)null else name
                    }
                }
                if(unfold && activate!=null) members.forEach {tab ->
                    key(tab.id) {
                        Box(Modifier.padding(start=16.dp)) {
                            HomePageRow(tab.title.ifBlank {tab.origin.removePrefix("https://")},
                                tab.origin.removePrefix("https://"),listOf(tab),"forward") {activate(tab)}
                        }
                    }
                }
            }
            if(latest.isNotEmpty()) item {HomeSection("Zuletzt besucht","history","Verlauf",history)}
            items(latest) {url -> HomeDestination(url,loaded,open)}
            if(often.isNotEmpty()) item {HomeSection("Häufig besucht","history","Verlauf",if(latest.isEmpty())history else null)}
            items(often) {url -> HomeDestination(url,loaded,open)}
            if(!empty && stars.isEmpty()) item {
                TextButton(onClick=edit,modifier=Modifier.padding(top=12.dp).heightIn(min=48.dp)) {
                    Glyph("star",Modifier.size(18.dp))
                    Text("Favoriten",Modifier.padding(start=8.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeSection(label:String,icon:String,description:String,action:(()->Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top=10.dp).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f).semantics {heading()},fontSize=17.sp,lineHeight=23.sp,
            fontWeight=FontWeight.SemiBold)
        if(action!=null) ActionIcon(icon,description,tint=MaterialTheme.colorScheme.primary,action=action)
    }
}

@Composable
private fun HomeDestination(url:String,loaded:List<Tab>,open:(String)->Unit) {
    val tab=loaded.firstOrNull { it.origin==url && !it.discarded }
    val host=url.removePrefix("https://")
    HomePageRow(host,"",listOfNotNull(tab),"forward") {open(url)}
}

@Composable
private fun HomePageRow(title:String,detail:String,members:List<Tab>,arrow:String,action:()->Unit) {
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min=60.dp).clip(RoundedCornerShape(14.dp))
        .clickable(role=UiRole.Button,onClick=action).padding(top=6.dp,bottom=6.dp,end=8.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(64.dp,44.dp),contentAlignment=Alignment.CenterStart) {
            when(members.size) {
                0 -> Box(Modifier.size(42.dp).background(c.surfaceContainer,RoundedCornerShape(12.dp)),
                    contentAlignment=Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {Glyph("history",Modifier.size(20.dp))}
                }
                1 -> TabImage(members.first(),64.dp)
                else -> members.take(2).withIndex().toList().asReversed().forEach { (i,tab) ->
                    Box(Modifier.offset((i*12).dp,(6-i*12).dp)
                        .border(1.dp,c.outlineVariant,RoundedCornerShape(10.dp))) {TabImage(tab,52.dp)}
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=15.sp,lineHeight=20.sp,
                fontWeight=FontWeight.Medium)
            if(detail.isNotEmpty() && detail!=title)
                Text(detail,color=c.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp,lineHeight=18.sp)
        }
        CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {Glyph(arrow,Modifier.size(18.dp))}
    }
}
