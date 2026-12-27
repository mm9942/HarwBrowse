package dev.harwbrowse

import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal enum class Target { Deutsch, English }
// Session-local to a single entry point. No Bundle, shared preference or chat fallback.
internal class ManualTranslation {
    private var revision by mutableStateOf(0L)
    private var consent by mutableStateOf<Long?>(null)
    var source by mutableStateOf("")
        private set
    var target by mutableStateOf(Target.Deutsch)
        private set
    var model by mutableStateOf("")
        private set
    var token by mutableStateOf("")
        private set
    var output by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    val eligible get()=!busy && token.isNotBlank() && source.isNotBlank() && model.isNotBlank()
    val approved get()=eligible && consent==revision
    fun approve(value:Boolean) { consent=if(value && eligible) revision else null }
    private fun edit(change:()->Unit) {
        if(busy) return
        consent=null
        revision++
        output=""
        change()
    }
    fun enterSource(value:String)=edit {source=value.take(4000)}
    fun choose(language:Target)=edit {target=language}
    fun enterModel(value:String)=edit {model=value.take(128)}
    fun enterKey(value:String)=edit {token=value.take(512)}
    fun submit(scope:CoroutineScope,send:(String,String,String,Target)->String={k,m,s,t->
        Standalone.translate(k,m,s,t)
    }) {
        if(!approved || !scope.isActive) return
        val key=token
        val input=source
        val modelId=model
        val language=target
        consent=null
        busy=true
        output=""
        scope.launch(start=CoroutineStart.UNDISPATCHED) {
            try {
                output=withContext(Dispatchers.IO) { send(key,modelId,input,language) }
            } catch (e:CancellationException) { throw e }
            catch (_:Exception) { output="Antwort fehlt. Versand und Abrechnung unklar. Keine automatische Wiederholung." }
            finally {busy=false}
        }
    }
}

@Composable
internal fun SessionKey(value:String,change:(String)->Unit,label:String,enabled:Boolean=true) {
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),singleLine=true,enabled=enabled,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),
        visualTransformation=PasswordVisualTransformation(),label={Text(label)})
    if(value.isNotEmpty()) MenuRow("close","Schlüssel vergessen",enabled) {change("")}
}

// Only user-entered literals. No WebView, memory, conversation or tools in this request.
@Composable
internal fun TranslationScreen(t:ManualTranslation,scope:CoroutineScope,external:Boolean=false,close:()->Unit) {
    ScreenPage("Text übersetzen",close) {
            Text("Diese Übersetzung ändert die Website nicht.",color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("OpenAI · api.openai.com · Direkte Verbindung. Nur freigegebenen Text eingeben. Keine Passwörter oder privaten Daten.")
            if (external) {
                Text("Android-Textauswahl · Quelle ungeprüft. Nur mit Erlaubnis der Quelle übersetzen. Keine Rückgabe an die aufrufende App.")
            }
            SessionKey(t.token,t::enterKey,if(external)"Schlüssel für diese Auswahl" else "Schlüssel für Übersetzungen",!t.busy)
            Text(if(external)"Nur für dieses Fenster." else "Nur für diese Sitzung. Der Chat verwendet einen eigenen Schlüssel.")
            OutlinedTextField(t.model,t::enterModel,Modifier.fillMaxWidth(),singleLine=true,
                enabled=!t.busy,label={Text("Übersetzungsmodell · ID")})
            Column {
                Target.entries.forEach { language ->
                    FilterChip(t.target==language,{t.choose(language)},
                        { Text(language.name) },enabled=!t.busy)
                }
            }
            OutlinedTextField(t.source,t::enterSource,Modifier.fillMaxWidth(),
                minLines=3,maxLines=8,enabled=!t.busy,label={Text("Eigener Text · bis 4000 Zeichen")})
            Text("Vorschau · ${t.source.length} Zeichen → ${t.target.name} · Modell ${t.model} · max. 2048 Ausgabetoken")
            Text(t.source)
            Row {
                Checkbox(t.approved,t::approve,enabled=t.eligible)
                Text("Ich darf diesen Text an OpenAI senden und bestätige mögliche API-Kosten.")
            }
            Button({t.submit(scope)},enabled=t.approved) {
                Text(if(t.busy) "Übersetzung läuft …" else "An OpenAI senden")
            }
            if (t.output.isNotBlank()) Text(t.output)
            TextButton({t.enterSource("")},enabled=!t.busy) { Text("Text und Ergebnis löschen") }
    }
}
