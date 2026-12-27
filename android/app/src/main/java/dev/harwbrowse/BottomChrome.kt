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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.*
import androidx.compose.ui.platform.LocalDensity

internal enum class Dock { Idle, Expanded, Hidden, Address, Quick, More, Tabs }

@Composable
internal fun BrowserDock(state:Dock,origin:String,address:String,count:Int,back:Boolean,forward:Boolean,
                         canOpen:Boolean,navigate:(String)->Boolean,bubble:Boolean,action:(String)->Unit) {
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact=maxWidth<540.dp
        val side=if(maxWidth<=360.dp) 4.dp else 7.dp
        Surface(color=colors.surfaceContainerLow,shape=RoundedCornerShape(25.dp),
            border=BorderStroke(1.dp,colors.outlineVariant),shadowElevation=3.dp,
            modifier=Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=8.dp)) {
            Column(horizontalAlignment=Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max=620.dp).fillMaxWidth()
                    .padding(horizontal=side,vertical=4.dp)) {
                    if(state==Dock.Address) {
                        AddressEditor(address,navigate) {action("dismiss")}
                    } else {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(if(compact) 2.dp else 4.dp)) {
                            DockIcon("plus","Neuer Tab",canOpen,compact) {action("new")}
                            AddressPill(origin,Modifier.weight(1f),{action("address")},{action("siteInfo")})
                            DockIcon("back","Zurück",back,compact) {action("back")}
                            DockIcon("forward","Vor",forward,compact) {action("forward")}
                            IconButton({action("tabs")},Modifier.width(if(compact)42.dp else 48.dp).height(48.dp).semantics {contentDescription="Tabs";stateDescription="$count Tabs"}) {
                                Box(Modifier.size(25.dp).border(1.8.dp,colors.primary,RoundedCornerShape(6.dp)),
                                    contentAlignment=Alignment.Center) {
                                    Text("$count",color=colors.primary,fontSize=(13f/LocalDensity.current.fontScale).sp,
                                        lineHeight=(18f/LocalDensity.current.fontScale).sp)
                                }
                            }
                            IconButton({action("quick")},Modifier.width(if(compact)44.dp else 48.dp).height(48.dp).semantics {contentDescription="Menü"}) {
                                val active=state==Dock.Quick || state==Dock.More
                                Box(Modifier.size(42.dp).background(if(active) colors.primary else colors.primaryContainer,CircleShape),
                                    contentAlignment=Alignment.Center) {
                                    CompositionLocalProvider(LocalContentColor provides if(active) colors.onPrimary else colors.primary) { Glyph("menu") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockIcon(icon:String,label:String,enabled:Boolean,compact:Boolean,action:()->Unit) {
    IconButton(action,Modifier.width(if(compact)38.dp else 48.dp).height(48.dp)
        .semantics{contentDescription=label},enabled=enabled) {Glyph(icon,Modifier.size(21.dp))}
}

@Composable
private fun AddressPill(origin:String,modifier:Modifier,open:()->Unit,site:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val hasSite=directOrigin(origin)==origin
    Row(modifier.heightIn(min=52.dp).clip(CircleShape)
        .background(colors.surfaceContainer).border(1.dp,colors.outlineVariant,CircleShape),
        verticalAlignment=Alignment.CenterVertically) {
        if(hasSite) {
            IconButton(site,Modifier.width(38.dp).height(48.dp)
                .semantics{contentDescription="Website-Informationen"}) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                    Glyph("settings",Modifier.size(19.dp))
                }
            }
        }
        Row(Modifier.weight(1f).heightIn(min=52.dp)
            .semantics{contentDescription="Adresse"}.clickable(onClick=open)
            .padding(start=if(hasSite)2.dp else 10.dp,end=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            if(origin.isBlank()) CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                Glyph("search",Modifier.size(18.dp))
            }
            Text(origin.removePrefix("https://").ifBlank {"Adresse"},Modifier.weight(1f),
                style=MaterialTheme.typography.bodyMedium,
                color=if(origin.isBlank())colors.onSurfaceVariant else colors.onSurface,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AddressEditor(address:String,navigate:(String)->Boolean,dismiss:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val focus=remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(address,androidx.compose.ui.text.TextRange(0,address.length))) }
    var invalid by remember { mutableStateOf(false) }
    fun go() { invalid=!navigate(value.text.trim()) }
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clip(CircleShape)
        .background(colors.surfaceContainer)
        .border(1.dp,if(invalid) colors.error else colors.primary,CircleShape)
        .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
        ActionIcon("close","Adresse schließen",action=dismiss)
        androidx.compose.foundation.text.BasicTextField(value,{value=it;invalid=false},
            Modifier.weight(1f).heightIn(min=48.dp).focusRequester(focus)
                .semantics {contentDescription="Vollständige Adresse"},
            textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),
            singleLine=true,cursorBrush=androidx.compose.ui.graphics.SolidColor(colors.primary),
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Go),
            keyboardActions=KeyboardActions(onGo={go()}),
            decorationBox={inner ->
                Box(Modifier.fillMaxWidth().padding(vertical=8.dp),contentAlignment=Alignment.CenterStart) {
                    if(value.text.isEmpty()) Text("Adresse",color=colors.onSurfaceVariant,
                        style=MaterialTheme.typography.bodyLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                    inner()
                }
            })
        ActionIcon("forward","Öffnen",tint=colors.primary) {go()}
    }
    if(invalid) Text("HTTPS-Ziel nicht verfügbar",Modifier.padding(start=16.dp,top=4.dp),
        color=colors.error,style=MaterialTheme.typography.labelSmall)
    LaunchedEffect(Unit) {focus.requestFocus()}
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
    if(!home && canSave) add(Triple(if(saved)"starFilled" else "star",if(saved)"Favorit entfernen" else "Favorit hinzufügen","star"))
    if(!home) add(Triple("history","Lokales Glossar","memory"))
    if(!privateMode)add(mode.chatMenuItem())
    add(Triple("more","Erweitertes Menü","more"))
    if(!home) add(Triple("translate",if(fixture)"Lokale Beispielseite" else if(paragraphAvailable)"Übersetzung und Original" else "Seite übersetzen",if(fixture)"fixture" else "translate"))
    // Bottom-aligned reverse-scrolling menu: the refresh button stays nearest
    // the dock rather than being clipped above the other actions.
    if(!home) add(Triple("refresh","Website neu laden","reload"))
}

@Composable
internal fun BoxScope.BrowserMenu(quick:Boolean,home:Boolean,canSave:Boolean,saved:Boolean,
                                 canClose:Boolean,canDemo:Boolean,fixture:Boolean,paragraphAvailable:Boolean=false,mode:ChatView,back:Boolean,forward:Boolean,canOpen:Boolean,privateMode:Boolean,action:(String)->Unit) {
    val colors=MaterialTheme.colorScheme
    val items=if(quick) quickMenuItems(home,canSave,saved,fixture,paragraphAvailable,mode,privateMode) else listOf(
        Triple("back","Zurück","back"),Triple("forward","Vor","forward"),
        Triple("home","Startseite","home"),Triple("eye","Privates Profil öffnen","newPrivate"),Triple("tabs","Tabs verwalten","manage"),
        Triple("star","Favoriten","favorites"),Triple("history","Verlauf","history"),
        mode.chatMenuItem(),
        Triple("settings","Einstellungen","settings"),Triple("close","Tab schließen","close")).filterNot {privateMode && it.third in setOf("chat","closeChat")}
    Box(Modifier.align(Alignment.BottomCenter).widthIn(max=620.dp).fillMaxWidth().padding(start=10.dp,end=10.dp,top=10.dp,bottom=20.dp),
        contentAlignment=Alignment.BottomEnd) {
        if(quick) Column(Modifier.verticalScroll(rememberScrollState(),reverseScrolling=true),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items.forEachIndexed { index,(icon,title,route) ->
                val rise=remember {androidx.compose.animation.core.Animatable(0f)}
                LaunchedEffect(Unit) {
                    rise.animateTo(1f,androidx.compose.animation.core.tween(210,(items.lastIndex-index)*20))
                }
                val hot=icon=="translate"
                Surface(onClick={action(route)},modifier=Modifier.size(50.dp).graphicsLayer {alpha=rise.value;translationY=(1f-rise.value)*16.dp.toPx()}.semantics { contentDescription=title },
                    shape=CircleShape,color=if(hot)colors.primary else if(route=="chat" || route=="closeChat")colors.primaryContainer else colors.surfaceContainer,
                    contentColor=if(hot)colors.onPrimary else if(icon=="more" || icon=="starFilled")colors.primary else colors.onSurface,
                    border=BorderStroke(1.dp,if(icon=="more")colors.primary else colors.outlineVariant),shadowElevation=3.dp) {
                    Box(contentAlignment=Alignment.Center) {Glyph(icon)}
                }
            }
        } else Surface(shape=RoundedCornerShape(24.dp),color=colors.surfaceContainer,modifier=Modifier.widthIn(max=320.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=8.dp)) {
                if (!home) MenuRow("refresh","Website neu laden") {action("reload")}
                if (!home && !fixture)
                    MenuRow("translate",if(paragraphAvailable)"Übersetzung und Original" else "Seite übersetzen") {action("translate")}
                if (!home && !fixture && canSave) {
                    MenuRow("settings","Autofill für diese Seite aktivieren") {action("autofill")}
                    MenuRow("settings","Passkeys für diese Seite aktivieren") {action("passkey")}
                    MenuRow("settings","Passwortmanager auswählen") {action("credentialSettings")}
                    MenuRow("close","Seitenfreigaben widerrufen") {action("revoke")}
                }
                items.forEach { (icon,title,route) ->
                    MenuRow(icon,title,when(route) {"close"->canClose;"back"->back;"forward"->forward;"newPrivate"->canOpen && PrivateProfileLease.available();else->true}) {action(route)}
                }
            }
        }
    }
}
