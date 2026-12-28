package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Dock { Idle, Expanded, Hidden, Address, Quick, More, Tabs }

@Composable
internal fun BrowserDock(state:Dock,origin:String,count:Int,
                         bubble:Boolean,action:(String)->Unit) {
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
    AddressDockFrame(count, directOrigin(origin)==origin,
        menuActive=state==Dock.Quick || state==Dock.More, action=action) {
        Row(Modifier.fillMaxWidth().height(52.dp)
            .semantics{contentDescription="Adresse"}.clickable {action("address")}
            .padding(horizontal=3.dp),verticalAlignment=Alignment.CenterVertically) {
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
internal fun AddressDockFrame(count:Int,hasSite:Boolean,menuActive:Boolean,
                              action:(String)->Unit, modifier:Modifier=Modifier,
                              addressContent:@Composable ()->Unit) {
    val c=MaterialTheme.colorScheme
    val height=52.dp
    val gap=4.dp
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
        Row(modifier.widthIn(max=620.dp).fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(gap)) {
            Row(Modifier.weight(1f).height(height).clip(CircleShape)
                .background(c.surfaceContainerLow).border(1.dp,c.primary,CircleShape)
                .padding(horizontal=2.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(gap)) {
                Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart) {addressContent()}
                DockIcon("settings",if(hasSite)"Website-Informationen" else "Einstellungen",true) {
                    action(if(hasSite)"siteInfo" else "settings")
                }
                IconButton({action("quick")},Modifier.size(44.dp).semantics{contentDescription="Menü"}) {
                    Box(Modifier.size(34.dp).background(if(menuActive)c.primary else c.primaryContainer,CircleShape),
                        contentAlignment=Alignment.Center) {
                        CompositionLocalProvider(LocalContentColor provides if(menuActive)c.onPrimary else c.primary) {
                            Glyph("menu",Modifier.size(20.dp))
                        }
                    }
                }
            }
            Surface(onClick={action("tabs")},modifier=Modifier.size(height)
                .semantics {contentDescription="Tabs";stateDescription="$count Tabs"},
                shape=RoundedCornerShape(17.dp),color=c.surfaceContainerLow,
                border=BorderStroke(1.dp,c.primary)) {
                Box(contentAlignment=Alignment.Center) {
                    Text("$count",color=c.primary,style=MaterialTheme.typography.titleMedium,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DockIcon(icon:String,label:String,enabled:Boolean,action:()->Unit) {
    IconButton(action,Modifier.size(44.dp).semantics{contentDescription=label},enabled=enabled,
        colors=IconButtonDefaults.iconButtonColors(contentColor=MaterialTheme.colorScheme.primary)) {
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

/**
 * A single complete menu, with navigation in its own first row rather than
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
    Box(Modifier.align(Alignment.BottomCenter).widthIn(max=620.dp).fillMaxWidth().padding(start=10.dp,end=66.dp,top=10.dp,bottom=4.dp),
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
