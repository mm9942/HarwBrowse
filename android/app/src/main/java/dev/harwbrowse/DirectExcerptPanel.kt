package dev.harwbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.harwbrowse.translation.*
import kotlinx.coroutines.*

internal fun directEstimate(model:String)=when(model) {
    DirectPageProtocol.STRUCTURED -> " Schätzung bis 0,27 USD je Anfrage zum hinterlegten Tarif, keine garantierte Preisgrenze."
    DirectPageProtocol.LEGACY -> " Schätzung bis 0,43 USD je Anfrage zum hinterlegten Tarif, keine garantierte Preisgrenze."
    else -> " Der Preis hängt vom gewählten Modell ab."
}

// Mounted only by the reader's explicit local review action. Keep the native
// panel at a fixed height while reviewing and while the DOM write is pending.
// The full document and provider credentials never enter the review UI.
@Composable internal fun BoxScope.DirectExcerptPanel(
    tab:Tab,slot:EngineSlot,url:String,origin:String,model:String,target:Target,access:String,
    terms:PageTermCheck?,directTransport:(String,String,()->Unit)->String,current:(String)->Boolean,dismiss:()->Unit,finished:(String,Boolean)->Unit
) {
    val key=remember {access}
    val frozenModel=remember {model}
    val stillSelected by rememberUpdatedState(current)
    val end by rememberUpdatedState(finished)
    var top by remember {mutableIntStateOf(-1)}
    var frozen by remember {mutableStateOf<PageWindow?>(null)}
    var owner by remember {mutableStateOf<ArticleApproval?>(null)}
    var review by remember {mutableStateOf<Pair<Document,Preview>?>(null)}
    var comparison by remember {mutableStateOf<PageTermCheck?>(null)}
    var displayNotes by remember {mutableStateOf(false)}
    var status by remember {mutableStateOf("Sichtbarer Lesetext wird auf diesem Gerät geprüft …")}
    var active by remember {mutableStateOf<PageRun?>(null)}
    var task by remember {mutableStateOf<Job?>(null)}
    var completed by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val scroll=rememberScrollState()
    val ime=WindowInsets.ime.getBottom(LocalDensity.current)>0

    fun ready()=stillSelected(key) && model==frozenModel && tab.currentArticle(url) &&
        tab.slot===slot && tab.origin==origin && tab.paired==null && !tab.pairedRunning
    fun stop() {
        if(completed) return
        active?.stop()
        task?.cancel()
        review=null
        comparison?.clear()
        owner?.let { permit ->
            permit.stopSending()
            if(tab.permission===permit && tab.article?.hasConfirmedUndo!=true) tab.revoke()
        }
    }
    fun close() {
        stop()
        dismiss()
    }
    BackHandler {close()}
    DisposableEffect(tab,slot) { onDispose { stop() } }
    LaunchedEffect(top,ime) {
        if(top<=0 || completed) return@LaunchedEffect
        if(frozen!=null) {
            if(ime || PageWindow.read(tab,top)!=frozen) close()
            return@LaunchedEffect
        }
        if(ime) return@LaunchedEffect
        val window=PageWindow.read(tab,top)
        val permission=window?.takeIf {ready()}?.let {
            ArticleApproval.issue(slot,url,origin,frozenModel,target,true,tab.scripts,true,true,it)
        }
        if(permission==null || !tab.authorizeArticle(permission)) {
            permission?.revoke()
            completed=true
            end("Kein sicher messbarer Ausschnitt. Schließe die Tastatur und prüfe die aktuelle Seite.",false)
            return@LaunchedEffect
        }
        frozen=window
        owner=permission
        val bridge=checkNotNull(tab.article)
        val state=CompletableDeferred<WorldState>()
        bridge.capturePlan(checkNotNull(permission.initial.viewport)) { state.complete(it) }
        val snapshot=if(state.await()==WorldState.Review && ready() &&
            tab.permission===permission && tab.article===bridge) bridge.reviewedPage() else null
        if(snapshot==null || !permission.showExcerpt(snapshot,window)) {
            if(tab.permission===permission) {
                completed=true
                if(!tab.releaseEmpty(bridge)) tab.revoke()
                end("Kein geeigneter Lesetext im sichtbaren Ausschnitt. Es wurde nichts gesendet.",false)
            }
            return@LaunchedEffect
        }
        comparison=terms?.takeIf {it.start(permission.initial)}
        review=snapshot
        status=""
    }
    LaunchedEffect(owner) {
        val permit=owner ?: return@LaunchedEffect
        delay(PageAllowance.DURATION)
        if(!completed && tab.permission===permit) close()
    }
    LaunchedEffect(model,access,terms) {
        if(!completed && (model!=frozenModel || access!=key ||
                comparison!=null && comparison!==terms)) close()
    }

    ReviewBackdrop(::close)
    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.48f)
        .onGloballyPositioned { coordinates ->
            val measured=coordinates.positionInWindow().y.toInt()
            if(!completed && frozen!=null && measured!=frozen?.panelTop) close()
            top=measured
        },tonalElevation=4.dp) {
        Column(Modifier.padding(horizontal=16.dp,vertical=10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Ausschnitt · "+target.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                TextButton({close()}) {Text(if(task==null) "Schließen" else "Anhalten")}
            }
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                Text(origin,style=MaterialTheme.typography.labelLarge)
                Text("OpenAI API · "+frozenModel)
                val pair=review
                val permit=owner
                if(pair!=null && permit!=null && task==null) {
                    val (document,shown)=pair
                    Text("Nur die folgenden Lesestellen gehen an OpenAI. Die Website kann die Übersetzung lesen. Eine Anfrage mit bis zu 2.048 Ausgabetoken."+directEstimate(frozenModel),
                        style=MaterialTheme.typography.bodySmall)
                    shown.rows.forEachIndexed {i,row ->
                        Text((i+1).toString()+". "+row.text,Modifier.padding(vertical=6.dp))
                    }
                    val check=comparison
                    if(check!=null && check===terms && permit.reviewing(document,shown)) {
                        TextButton({displayNotes=!displayNotes}) {
                            Text(if(displayNotes)"Lokale Notizen schließen" else "Gewählten Glossarabschnitt ansehen")
                        }
                        if(displayNotes) {
                            Text("Eigene Einträge · bleiben auf diesem Gerät. Der gewählte Abschnitt kann Handlung vorwegnehmen.",
                                style=MaterialTheme.typography.bodySmall)
                            val notes=check.excerptNotes(permit,pair)
                            if(notes.isEmpty()) Text("Keine passenden Einzelstellen.")
                            notes.forEach { Text(it.kind+" · "+it.source+" → "+it.value) }
                        }
                    }
                    Button(onClick={
                        if(task!=null || completed) return@Button
                        val bridge=tab.article
                        val measured=PageWindow.read(tab,top)
                        if(!ready() || measured==null || tab.permission!==permit || bridge==null ||
                            !bridge.ownsOriginal(document) || !permit.confirmExcerpt(shown,slot,measured)) {
                            close()
                            return@Button
                        }
                        val run=PageRun(tab,bridge,permit,key,{ready()},directTransport)
                        active=run
                        review=null
                        task=scope.launch {
                            try {
                                val outcome=run.run(check,pair) { status=it }
                                if(tab.permission===permit && tab.article===bridge) {
                                    val confirmed=outcome==PageRunOutcome.Excerpt && bridge.hasConfirmedUndo
                                    val message=permit.notice(bridge.confirmedTextCount,bridge.changedTextCount)
                                        ?: "Übertragung unbestätigt. Keine automatische Wiederholung."
                                    run.stop()
                                    completed=true
                                    end(message,confirmed && check!=null)
                                }
                            } catch(e:CancellationException) {throw e}
                            catch(_:Exception) {
                                if(tab.permission===permit) {
                                    run.stop()
                                    completed=true
                                    end("Anfrage unbestätigt. Kosten möglich. Keine automatische Wiederholung.",false)
                                }
                            } finally {
                                run.stop()
                                task=null
                            }
                        }
                    },enabled=!ime && top>0,modifier=Modifier.fillMaxWidth()) {
                        Text("Nur diese Texte kostenpflichtig übersetzen")
                    }
                }
                if(status.isNotEmpty()) Text(status)
            }
        }
    }
}
