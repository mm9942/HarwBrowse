package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import java.text.Normalizer
import java.util.Locale
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ScreenPage(title:String,close:()->Unit,scrollState:ScrollState=rememberScrollState(),content:@Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max=620.dp).fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                ActionIcon("back","Zurück",action=close)
                Text(title,Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleLarge,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            Column(Modifier.widthIn(max=620.dp).fillMaxWidth().weight(1f).verticalScroll(scrollState)
                .padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                content()
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

internal val preferenceItems=listOf(
    Triple("tabs","tabs","Tabs und Gruppierung"),
    Triple("home","home","Neuer Tab und Anzeige"),
    Triple("find","browser","Auf dieser Seite suchen"),
    Triple("permissions","eye","Website-Berechtigungen"),
    Triple("routes","browser","Verbindungen und Schutzprofile"),
    Triple("memory","history","Übersetzungsspeicher"),
    Triple("privacy","eye","Datenschutz und JavaScript"),
    Triple("storage","settings","Cookies und Website-Daten"),
    Triple("history","history","Verlauf"),
    Triple("favorites","star","Favoriten"),
    Triple("model","translate","Übersetzung und Modelle"),
    Triple("chat","chat","Chat und API"),
    Triple("sdk","more","Harwness und Verbindungen"),
    Triple("extensions","more","Erweiterungen"),
    Triple("login","eye","Passkeys und Autofill"),
    Triple("diagnostics","more","Browser-Diagnose")
)

// Private browsing must not open the normal profile's saved browsing,
// AI, credential or layout data through either a menu or a settings search.
internal fun settingAllowed(route:String,privateMode:Boolean):Boolean =
    !privateMode || route !in setOf("tabs","history","favorites","memory","model","chat","sdk","login","diagnostics")

// Closing the selected tab in the overview can change profiles before Back.
internal fun popAllowedSetting(stack:MutableList<String>,privateMode:Boolean):String {
    while(stack.isNotEmpty()) {
        val route=stack.removeAt(stack.lastIndex)
        if(settingAllowed(route,privateMode))return route
    }
    return ""
}

@Composable
internal fun SettingsHome(open:(String)->Unit,close:()->Unit,privateMode:Boolean=false) {
    var query by remember {mutableStateOf("")}
    val c=MaterialTheme.colorScheme
    val focus=LocalFocusManager.current
    val sections=remember {
        listOf(
            "Browser" to listOf("home","tabs","favorites","history","find"),
            "Harwness" to listOf("model","chat","memory","sdk"),
            "Datenschutz und Sicherheit" to listOf("privacy","routes","permissions","storage","login"),
            "Erweiterungen" to listOf("extensions","diagnostics")
        )
    }
    val details=remember {
        mapOf(
            "home" to "Adressleiste, Suchmaschine und Vollbild",
            "model" to "Konto, Anbieter und Zielsprache"
        )
    }
    val aliases=remember {
        mapOf(
            "tabs" to "gruppen domain sortieren anheften ruhende",
            "home" to "startseite häufig besucht zuletzt verlauf suche vorschläge online-vorschläge autovervollständigung duckduckgo omnibox",
            "favorites" to "lesezeichen bookmarks",
            "history" to "chronik besuchte seiten",
            "find" to "seitensuche text finden",
            "privacy" to "skripte scripts",
            "routes" to "netzwerk direkt tor vpn",
            "permissions" to "kamera mikrofon standort",
            "storage" to "speicher browserdaten löschen",
            "login" to "passwort anmeldung ausfülldienst",
            "model" to "seitenübersetzung übersetzungsprofil chatgpt openai api-schlüssel konten anmelden anmeldung verbinden login",
            "chat" to "gespräche assistent",
            "memory" to "glossar begriffe",
            "sdk" to "verbindung"
        )
    }
    val marks=remember {Regex("\\p{M}+") }
    fun fold(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
        .replace(marks,"").lowercase(Locale.ROOT)
        .replace("ß","ss")
    val terms=fold(query).split(' ').filter {it.isNotBlank()}
    val routes=preferenceItems.filter {settingAllowed(it.first,privateMode)}.associateBy {it.first}
    // Do not hide new destinations introduced by the account or provider owners.
    val more=routes.keys - sections.flatMap {it.second}.toSet()
    val visible=(sections+("Weitere Einstellungen" to more.toList())).mapNotNull { (section,keys) ->
        val rows=keys.mapNotNull {routes[it]}.filter { (route,_,label) ->
            val words="$section $label ${details[route].orEmpty()} ${aliases[route].orEmpty()}".lowercase(Locale.ROOT)
            val index=fold(words+" "+words.replace("ä","ae").replace("ö","oe").replace("ü","ue"))
            terms.all {it in index}
        }
        if(rows.isEmpty())null else section to rows
    }
    ScreenPage("Einstellungen",close) {
        OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,
            placeholder={Text("Einstellungen durchsuchen",maxLines=1,overflow=TextOverflow.Ellipsis)},
            shape=RoundedCornerShape(18.dp),leadingIcon={Glyph("search",Modifier.size(20.dp))},
            trailingIcon={if(query.isNotEmpty()) ActionIcon("close","Suche leeren") {query=""}},
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
            keyboardActions=KeyboardActions(onDone={focus.clearFocus()}))
        if(visible.isEmpty()) {
            Text("Keine passenden Einstellungen",Modifier.padding(top=16.dp),style=MaterialTheme.typography.titleMedium)
            Text("Versuche „Vollbild“ oder „Passkeys“.",color=c.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
        }
        visible.forEach { (section,items) ->
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(items.size!=1 || items.first().third!=section) {
                    Text(section,Modifier.padding(start=10.dp,top=6.dp).semantics {heading()},
                        style=MaterialTheme.typography.titleSmall,color=c.primary)
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainerLow)) {
                    items.forEachIndexed { index,(route,icon,title) ->
                        if(index>0) HorizontalDivider(Modifier.padding(start=44.dp),color=c.outlineVariant.copy(alpha=.5f))
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button) {
                            focus.clearFocus()
                            open(route)
                        }.padding(horizontal=12.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            CompositionLocalProvider(LocalContentColor provides c.primary) {Glyph(icon,Modifier.size(20.dp))}
                            Column(Modifier.weight(1f)) {
                                Text(title,fontSize=15.sp,lineHeight=21.sp)
                                details[route]?.let {
                                    Text(it,fontSize=13.sp,lineHeight=18.sp,color=c.onSurfaceVariant)
                                }
                            }
                            CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {Glyph("forward",Modifier.size(16.dp))}
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PreferenceSwitch(label:String,value:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).toggleable(value,role=Role.Switch,onValueChange=change),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f).padding(end=12.dp),fontSize=15.sp,lineHeight=21.sp)
        Switch(value,null)
    }
}
