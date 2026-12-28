package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Dock { Idle, Expanded, Hidden, Address, Quick, More, Tabs }

@Composable
internal fun BrowserDock(state:Dock,origin:String,count:Int,
                         bubble:Boolean,canNew:Boolean,action:(String)->Unit) {
    val colors=MaterialTheme.colorScheme
    if(state==Dock.Hidden) return
    if(state==Dock.Idle) {
        Box(Modifier.fillMaxWidth().padding(start=10.dp,end=if(bubble)68.dp else 10.dp,top=8.dp,bottom=16.dp),contentAlignment=Alignment.Center) {
            Surface(onClick={action("expand")},shape=CircleShape,color=colors.primaryContainer.copy(alpha=.92f),
                border=BorderStroke(1.dp,colors.outlineVariant),shadowElevation=4.dp,
                modifier=Modifier.semantics { contentDescription="Browser & Tabs" }) {
                Row(Modifier.heightIn(min=48.dp).padding(horizontal=22.dp),
                    horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { Glyph("browser") }
                    Text("Browser & Tabs",fontSize=15.sp,style=MaterialTheme.typography.labelLarge,maxLines=2)
                }
            }
        }
        return
    }
    AddressDockFrame(count, directOrigin(origin)==origin,canNew=canNew,
        menuActive=state==Dock.More,quickActive=state==Dock.Quick,action=action) {
        Row(Modifier.fillMaxWidth().height(52.dp)
            .semantics{contentDescription="Adresse"}.clickable {action("address")}
            ,verticalAlignment=Alignment.CenterVertically) {
            Text(origin.removePrefix("https://").ifBlank {"Adresse oder Suche"},
                Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,
                color=if(origin.isBlank()) colors.onSurfaceVariant else colors.onSurface,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

/** One layout and one outer contour for both normal and editing modes.
 * Visual emphasis is independent of real input focus and the keyboard. */
@Composable
internal fun AddressDockFrame(count:Int,hasSite:Boolean,canNew:Boolean,menuActive:Boolean,quickActive:Boolean,
                              action:(String)->Unit, modifier:Modifier=Modifier,
                              addressContent:@Composable ()->Unit) {
    val c=MaterialTheme.colorScheme
    val height=52.dp
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
        val compact=maxWidth<400.dp
        val narrow=maxWidth<360.dp
        val gap=if(narrow)2.dp else 4.dp
        val edge=if(narrow)8.dp else 10.dp
        val iconWidth=if(narrow)36.dp else if(compact)38.dp else 40.dp
        val cap=if(narrow)44.dp else if(compact)48.dp else 52.dp
        Row(modifier.widthIn(max=620.dp).fillMaxWidth().padding(horizontal=edge,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(gap)) {
            Row(Modifier.weight(1f).height(height).clip(CircleShape)
                .background(c.surfaceContainerLow).border(1.dp,c.primary,CircleShape)
                .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(gap)) {
                DockIcon("plus","Neuer Tab",canNew,iconWidth) {action("new")}
                Box(Modifier.weight(1f).padding(horizontal=if(narrow)4.dp else 6.dp),contentAlignment=Alignment.CenterStart) {addressContent()}
                DockIcon("settings",if(hasSite)"Website-Informationen" else "Einstellungen",true,iconWidth) {
                    action(if(hasSite)"siteInfo" else "settings")
                }
                IconButton({action("more")},Modifier.width(iconWidth).height(48.dp).semantics{
                    contentDescription="Menü";stateDescription=if(menuActive)"Geöffnet" else "Geschlossen"
                },colors=IconButtonDefaults.iconButtonColors(contentColor=c.primary)) {
                    Glyph("menu",Modifier.size(19.dp))
                }
            }
            Surface(onClick={action("tabs")},modifier=Modifier.width(cap).height(height)
                .semantics {contentDescription="Tabs";stateDescription="$count Tabs"},
                shape=RoundedCornerShape(17.dp),color=c.surfaceContainerLow,
                border=BorderStroke(1.dp,c.primary)) {
                Box(contentAlignment=Alignment.Center) {
                    Text("$count",color=c.primary,style=MaterialTheme.typography.titleMedium,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Surface(onClick={action("quick")},modifier=Modifier.width(cap).height(height)
                .semantics{contentDescription="Schnellaktionen";stateDescription=if(quickActive)"Geöffnet" else "Geschlossen"},
                shape=CircleShape,color=if(quickActive)c.primary else c.primaryContainer,
                contentColor=if(quickActive)c.onPrimary else c.primary,
                border=BorderStroke(1.dp,c.primary),shadowElevation=2.dp) {
                Box(contentAlignment=Alignment.Center) {Glyph("menu",Modifier.size(21.dp))}
            }
        }
    }
}

@Composable
private fun DockIcon(icon:String,label:String,enabled:Boolean,width:androidx.compose.ui.unit.Dp,action:()->Unit) {
    IconButton(action,Modifier.width(width).height(48.dp).semantics{contentDescription=label},enabled=enabled,
        colors=IconButtonDefaults.iconButtonColors(contentColor=MaterialTheme.colorScheme.primary,
            disabledContentColor=MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.45f))) {
        Glyph(icon,Modifier.size(20.dp))
    }
}

@Composable
internal fun MenuRow(icon:String,label:String,enabled:Boolean=true,action:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp).clickable(enabled=enabled,onClick=action)
        .padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
        val c=MaterialTheme.colorScheme
        CompositionLocalProvider(LocalContentColor provides if(enabled) c.primary else c.outlineVariant) { Glyph(icon) }
        Text(label,Modifier.weight(1f).padding(horizontal=12.dp),color=if(enabled)c.onSurface else c.onSurfaceVariant)
    }
}

internal fun quickMenuItems(home:Boolean,canSave:Boolean,saved:Boolean,fixture:Boolean,
                            paragraphAvailable:Boolean,mode:ChatView,privateMode:Boolean)=buildList {
    if(!home && !privateMode && canSave) add(Triple(if(saved)"starFilled" else "star",if(saved)"Favorit entfernen" else "Favorit hinzufügen","star"))
    if(!home && !privateMode) add(Triple("history","Lokales Glossar","memory"))
    if(!privateMode)add(mode.chatMenuItem())
    add(Triple("more","Erweitertes Menü","more"))
    if(!home && !privateMode) add(Triple("translate",if(fixture)"Lokale Beispielseite" else if(paragraphAvailable)"Übersetzung und Original" else "Seite übersetzen",if(fixture)"fixture" else "translate"))
    // Bottom-aligned reverse-scrolling menu: the refresh button stays nearest
    // the dock rather than being clipped above the other actions.
    if(!home) add(Triple("refresh","Website neu laden","reload"))
}

/** Separate right-side speed dial. Only native, existing reviewed actions. */
@Composable
internal fun BoxScope.QuickActions(home:Boolean,canSave:Boolean,saved:Boolean,fixture:Boolean,
                                  paragraphAvailable:Boolean,mode:ChatView,privateMode:Boolean,action:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    val items=quickMenuItems(home,canSave,saved,fixture,paragraphAvailable,mode,privateMode)
    Box(Modifier.align(Alignment.BottomCenter).widthIn(max=620.dp).fillMaxWidth()
        .padding(start=10.dp,end=10.dp,top=10.dp,bottom=12.dp),contentAlignment=Alignment.BottomEnd) {
        Column(Modifier.verticalScroll(rememberScrollState(),reverseScrolling=true),
            verticalArrangement=Arrangement.spacedBy(9.dp)) {
            items.forEachIndexed { index,(icon,title,route) -> key(route) {
                val rise=remember {androidx.compose.animation.core.Animatable(0f)}
                LaunchedEffect(Unit) {rise.animateTo(1f,androidx.compose.animation.core.tween(180,(items.lastIndex-index)*18))}
                val hot=icon=="translate"
                val accent=route=="chat" || route=="closeChat" || icon=="more" || icon=="starFilled"
                Surface(onClick={action(route)},modifier=Modifier.size(50.dp).graphicsLayer {
                    alpha=rise.value;translationY=(1f-rise.value)*12.dp.toPx()
                }.semantics {contentDescription=title},shape=CircleShape,
                    color=if(hot)c.primary else if(route=="chat" || route=="closeChat")c.primaryContainer else c.surfaceContainer,
                    contentColor=if(hot)c.onPrimary else if(accent)c.primary else c.onSurface,
                    border=BorderStroke(1.dp,if(icon=="more")c.primary else c.outlineVariant),shadowElevation=3.dp) {
                    Box(contentAlignment=Alignment.Center) {Glyph(icon,Modifier.size(23.dp))}
                }
            } }
        }
    }
}

/**
 * A complete compact menu, with navigation in its own first row rather than
 * permanently consuming address-bar width. Keep every previously exposed route.
 */
internal fun browserMenuItems(home:Boolean,canSave:Boolean,saved:Boolean,fixture:Boolean,
                              paragraphAvailable:Boolean,mode:ChatView,privateMode:Boolean)=buildList {
    if(!home) add(Triple("refresh","Website neu laden","reload"))
    if(!home && !privateMode && canSave) add(Triple(if(saved)"starFilled" else "star",
        if(saved)"Favorit entfernen" else "Favorit hinzufügen","star"))
    if(!privateMode) {
        add(Triple("star","Favoriten","favorites"))
        add(Triple("history","Verlauf","history"))
    }
    if(!home && !privateMode) {
        add(Triple("translate",if(fixture)"Lokale Beispielseite" else if(paragraphAvailable)
            "Übersetzung und Original" else "Seite übersetzen",if(fixture)"fixture" else "translate"))
        add(Triple("history","Lokales Glossar","memory"))
    }
    if(!privateMode) add(mode.chatMenuItem())
    add(Triple("plus","Neuer Tab","new"))
    add(Triple("eye","Privates Profil öffnen","newPrivate"))
    add(Triple("tabs","Tabs verwalten","manage"))
    add(Triple("settings","Einstellungen","settings"))
    add(Triple("close","Tab schließen","close"))
}

@Composable
internal fun BoxScope.BrowserMenu(home:Boolean,canSave:Boolean,saved:Boolean,
                                 canClose:Boolean,fixture:Boolean,paragraphAvailable:Boolean=false,mode:ChatView,back:Boolean,forward:Boolean,canOpen:Boolean,canOpenPrivate:Boolean,privateMode:Boolean,action:(String)->Unit) {
    val colors=MaterialTheme.colorScheme
    val items=browserMenuItems(home,canSave,saved,fixture,paragraphAvailable,mode,privateMode)
    BoxWithConstraints(Modifier.align(Alignment.BottomCenter).widthIn(max=620.dp).fillMaxWidth(),
        contentAlignment=Alignment.BottomEnd) {
        // Preserve the menu's existing width budget (126 dp total side insets)
        // while docking its right edge to the outer quick-action button.
        val edge=if(maxWidth<360.dp)8.dp else 10.dp
        Box(Modifier.fillMaxWidth().padding(start=126.dp-edge,end=edge,top=10.dp,bottom=4.dp),
            contentAlignment=Alignment.BottomEnd) {
            Surface(shape=RoundedCornerShape(22.dp),color=colors.surfaceContainerHigh,
                border=BorderStroke(1.dp,colors.outlineVariant),shadowElevation=4.dp,
                modifier=Modifier.widthIn(max=320.dp)) {
                Column(Modifier.padding(vertical=8.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        MenuNavigation("back","Zurück",back,Modifier.weight(1f)) {action("back")}
                        MenuNavigation("forward","Vorwärts",forward,Modifier.weight(1f)) {action("forward")}
                    }
                    HorizontalDivider(Modifier.padding(horizontal=12.dp,vertical=5.dp),color=colors.outlineVariant)
                    Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())) {
                        items.forEach { (icon,title,route) ->
                            MenuRow(icon,title,when(route) {"close"->canClose;"new"->canOpen;"newPrivate"->canOpenPrivate && PrivateProfileLease.available();else->true}) {action(route)}
                        }
                        if (!home && !fixture && canSave) {
                            HorizontalDivider(Modifier.padding(horizontal=12.dp,vertical=5.dp),color=colors.outlineVariant)
                            MenuRow("settings","Autofill für diese Seite aktivieren") {action("autofill")}
                            MenuRow("settings","Passkeys für diese Seite aktivieren") {action("passkey")}
                            MenuRow("settings","Passwortmanager auswählen") {action("credentialSettings")}
                            MenuRow("close","Seitenfreigaben widerrufen") {action("revoke")}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuNavigation(icon:String,label:String,enabled:Boolean,modifier:Modifier,action:()->Unit) {
    val c=MaterialTheme.colorScheme
    Column(modifier.heightIn(min=56.dp).clip(RoundedCornerShape(12.dp))
        .clickable(enabled=enabled,onClick=action).padding(vertical=7.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)) {
        CompositionLocalProvider(LocalContentColor provides if(enabled)c.primary else c.outlineVariant) {
            Glyph(icon,Modifier.size(20.dp))
        }
        Text(label,style=MaterialTheme.typography.labelMedium,
            color=if(enabled)c.onSurface else c.onSurfaceVariant.copy(alpha=.6f))
    }
}
