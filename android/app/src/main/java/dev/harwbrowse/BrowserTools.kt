package dev.harwbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal const val START_IMMERSIVE="start-immersive"
internal fun androidFullscreen(window:android.view.Window,enabled:Boolean) {
    val controller=androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
    val bars=androidx.core.view.WindowInsetsCompat.Type.systemBars()
    if(enabled) {
        controller.systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(bars)
    } else controller.show(bars)
}

// Immersion hides system bars, not physical display obstructions. Union
// (maximum per edge) preserves safe areas without adding a fixed or double gap.
internal fun browserContentInsets(safeDrawing:WindowInsets,displayCutout:WindowInsets):WindowInsets =
    safeDrawing.union(displayCutout)

// Native WebView text search. No script execution, network search or page export.
@Composable internal fun PageFind(tab:Tab, close:()->Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(0) }
    var index by remember { mutableStateOf(0) }
    BackHandler(onBack=close)
    val slot=tab.slot
    val search=remember(tab,slot) {
        tab.openSearch(slot) {at,total->
            found=total
            index=at
        }
    }
    if(search==null) {
        LaunchedEffect(tab,slot) {close()}
        return
    }
    DisposableEffect(search) {
        onDispose {search.close()}
    }
    LaunchedEffect(search,query) {
        if(query.isNotBlank()) {
            delay(200)
            search.search(query)
        }
    }
    Surface(tonalElevation=4.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            OutlinedTextField(query,{search.clear();found=0;query=it.take(160)},Modifier.fillMaxWidth(),singleLine=true,
                label={Text("Auf dieser Seite suchen")})
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton({search.next(false)},enabled=found>0){Text("↑")}
                TextButton({search.next(true)},enabled=found>0){Text("↓")}
                Text(if(found==0) "0" else "$index / $found",Modifier.padding(top=12.dp))
                TextButton(close){Text("Fertig")}
            }
        }
    }
}

internal enum class PageProviderRoute(val label:String) {
    Shared("Harwness · Modell für Übersetzung"),
    Account("ChatGPT · sichtbarer Ausschnitt"),
    Direct("OpenAI API direkt")
}

internal class DirectDefaults(private val preferences:android.content.SharedPreferences?=null) {
    // The global output language alone is a harmless app-private preference.
    // No source language, URL, text, provider credential or approval is stored.
    private var targetState by mutableStateOf(preferences?.let(TargetPreference::read) ?:Target.Deutsch)
    // Never serialized by DirectProfile or shared with Chat.
    var pageKey by mutableStateOf("")
    var own by mutableStateOf("")
    var linkChat by mutableStateOf(false)
    var target:Target
        get()=targetState
        set(value) {
            if(value==targetState)return
            targetState=value
            preferences?.let {TargetPreference.write(it,value)}
        }
    // Explicit route selection; never fall back to another provider.
    var route by mutableStateOf(PageProviderRoute.Shared)
        private set
    val useHarwProvider get()=route==PageProviderRoute.Shared
    fun select(route:PageProviderRoute) {
        if(route==this.route)return
        if(this.route==PageProviderRoute.Direct) pageKey=""
        this.route=route
    }
    fun directReady(chat:String)=route==PageProviderRoute.Direct &&
        ArticleApproval.validKey(pageKey) && ArticleApproval.validModel(resolve(chat))
    fun resolve(chat:String):String = if(linkChat) chat else own
}

@Composable internal fun DirectPreferences(defaults:DirectDefaults,session:Session) {
    Text("OpenAI · Vorgaben dieser Sitzung")
    PreferenceSwitch("Modell-ID des direkten Chats übernehmen",defaults.linkChat) {defaults.linkChat=it}
    if(!defaults.linkChat) OutlinedTextField(defaults.own,{defaults.own=it.take(128)},
        singleLine=true,label={Text("Eigenes Übersetzungsmodell")})
    else Text(session.model.ifBlank {"Chat-Modell fehlt. Kein automatischer Ersatz."})
    Text("Die Auswahl gilt für neue Anfragen. Schlüssel und Gesprächsinhalte werden nicht übernommen.")
}
