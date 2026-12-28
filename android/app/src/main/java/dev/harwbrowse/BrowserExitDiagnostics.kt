package dev.harwbrowse

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Local, bounded diagnostics for this app only. No URLs, page text, traces,
 * provider credentials or private-profile activity. Never uploads anything. */
internal object BrowserExitDiagnostics {
    private const val STORE="browser-runtime-diagnostics"
    fun noteReload(context:Context) {
        runCatching {context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putLong("reloadAt",System.currentTimeMillis()).apply()}
    }
    fun noteRenderer(context:Context,crashed:Boolean,priority:Int) {
        runCatching {context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putLong("rendererAt",System.currentTimeMillis()).putBoolean("rendererCrash",crashed)
            .putInt("rendererPriority",priority).apply()}
    }
    fun noteTranslationFault(context:Context,fault:TranslationDispatchFault) {
        runCatching {context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putLong("translationFaultAt",System.currentTimeMillis())
            .putString("translationFault",fault.name).apply()}
    }
    fun reason(value:Int):String=when(value) {
        ApplicationExitInfo.REASON_CRASH->"Java/Kotlin-Absturz"
        ApplicationExitInfo.REASON_CRASH_NATIVE->"Nativer Absturz"
        ApplicationExitInfo.REASON_LOW_MEMORY->"Speicherdruck"
        ApplicationExitInfo.REASON_ANR->"ANR"
        ApplicationExitInfo.REASON_SIGNALED->"Signal"
        ApplicationExitInfo.REASON_USER_REQUESTED->"Vom Benutzer beendet"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED->"Abhängiger Prozess beendet"
        else->"Android-Grund $value"
    }
    fun report(context:Context,webviewVersion:String):String=buildString {
        appendLine("HarwBrowse ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.SDK_INT}")
        appendLine("System WebView: $webviewVersion")
        val format=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.MEDIUM)
        fun date(value:Long)=format.format(Date(value))
        val prefs=context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        val reload=prefs.getLong("reloadAt",0)
        if(reload>0)appendLine("Letztes manuelles Neuladen: ${date(reload)}")
        val renderer=prefs.getLong("rendererAt",0)
        if(renderer>0)appendLine("WebView-Renderer: ${date(renderer)} · " +
            (if(prefs.getBoolean("rendererCrash",false))"Absturz" else "vom System beendet") +
            " · Priorität ${prefs.getInt("rendererPriority",0)}")
        val translation=prefs.getLong("translationFaultAt",0)
        val fault=TranslationDispatchFault.entries.firstOrNull {it.name==prefs.getString("translationFault",null)}
        if(translation>0 && fault!=null)appendLine("Letzte Modellphase: ${date(translation)} · ${fault.name} · ${fault.message}")
        if(Build.VERSION.SDK_INT<30)appendLine("Android-Prozessdiagnose erst ab API 30 verfügbar.")
        else {
            val exits=runCatching {context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName,0,3)}.getOrNull()
            if(exits.isNullOrEmpty())appendLine("Android: keine Prozessbeendigungen verfügbar.")
            else exits.take(3).forEach {e->appendLine("${date(e.timestamp)} · ${reason(e.reason)} · Status ${e.status}")}
        }
        append("Nur lokale Prozessmetadaten; kein Nachweis der genauen Ursache.")
    }
}

@Composable
internal fun BrowserExitDiagnosticsPanel() {
    val context=LocalContext.current
    var report by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(Unit) {
        val webview=runCatching {androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context)?.versionName}
            .getOrNull()?.take(64)?.filter {it.isLetterOrDigit() || it in ".-_"} ?: "unbekannt"
        report=withContext(Dispatchers.IO){BrowserExitDiagnostics.report(context.applicationContext,webview)}
    }
    Text("Lokale Absturzdiagnose",style=MaterialTheme.typography.titleMedium)
    Text(report ?: "Android-Prozessdiagnose wird gelesen …")
    Text("Browserdaten, URLs und private Tabs werden nicht protokolliert. Nichts wird automatisch versendet.",color=MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick={report?.let {text->
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("HarwBrowse-Diagnose",text))
    }},enabled=report!=null){Text("Diagnose kopieren")}
}
