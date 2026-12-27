package dev.harwbrowse

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import dev.harwbrowse.translation.*
import dev.harwbrowse.translation.Result
import kotlinx.coroutines.*
import java.util.UUID

/** Small presentation contract; the SDK build variant delegates to Harwness
 * rather than creating API clients or reading raw credentials in HarwBrowse. */
internal data class HarwPageChoice(val provider:String,val model:String)
internal data class HarwPageReview(val choice:HarwPageChoice,val endpoint:String,val count:Int,val outputLimit:Int)
internal interface HarwPagePermit:AutoCloseable {
    val review:HarwPageReview
    suspend fun execute(fresh:RenderIr):List<String>
    fun cancel()
}

internal class HarwLocalPagePlan private constructor(
    private val tab:Tab, private val choice:HarwPageChoice, override val grant:WorldGrant,
    private val window:PageWindow, private val until:Long
):ForegroundPageReview {
    private var closed=false
    private var submitted=false
    private var restoredOnly=false
    private var permit:HarwPagePermit?=null
    private var endpoint:String?=null
    private var completed=0
    val completedBatches get()=completed
    val maxBatches=32
    var preview by mutableStateOf<Preview?>(null)
        private set
    val review:HarwPageReview? get()=permit?.review

    companion object {
        /** Explicit same-document public rendering scope, not an agent or crawler. */
        fun start(tab:Tab, choice:HarwPageChoice,target:Target, panelTop:Int):HarwLocalPagePlan? {
            if(!tab.sheet || !tab.pagePrepared || !tab.currentArticle(tab.address) ||
                !ArticleApproval.foregroundEligibleUrl(tab.address,tab.origin)) return null
            val window=PageWindow.read(tab,panelTop) ?: return null
            fun nonce()=UUID.randomUUID().toString()
            val route=TranslationRoute(Destination(nonce(),HARW_LOCAL_ROUTE,choice.model,nonce()),target,Usage(1,4096,0))
            val memory=ScopeStore.Key(ScopeStore.Binding(ScopeStore.Scope("normal",ScopeStore.Kind.Site,tab.origin),
                "und",target.code))
            val grant=WorldGrant(nonce(),tab.address,tab.origin,tab.slot,nonce(),tab.slot.revision,memory,route,
                publicArticle=true,scriptsAllowed=tab.scripts,privacyAllows=tab.currentArticle(tab.address),
                captureAllowed=true,shareWithPage=true,restoreAllowed=true,loadedDocument=true)
            val run=HarwLocalPagePlan(tab,choice,grant,window,SystemClock.elapsedRealtime()+180000L)
            if(!tab.bindPlan(run)) {run.close(); return null}
            return run
        }
    }

    override fun current():WorldGrant? {
        if(closed || tab.slot!==grant.surface || !tab.currentArticle(grant.url)) return null
        if(restoredOnly) return grant.copy(captureAllowed=false,shareWithPage=false)
        if(!tab.sheet || SystemClock.elapsedRealtime()>=until || PageWindow.read(tab,window.panelTop)!=window) return null
        return grant
    }
    override fun moved(top:Int?) {
        if(!closed && !restoredOnly && (top==null || top!=window.panelTop ||
            PageWindow.read(tab,top)!=window)) tab.cancelPlan(this)
    }
    fun stopForUndo() {
        restoredOnly=true
        permit?.cancel()
        permit?.close()
        permit=null
        preview=null
    }
    override fun close() {
        if(closed) return
        closed=true
        permit?.cancel()
        permit?.close()
        permit=null
        preview=null
    }
    private suspend fun transition(start:((WorldState)->Unit)->Unit):WorldState {
        val done=CompletableDeferred<WorldState>()
        start {done.complete(it)}
        return done.await()
    }
    private suspend fun prepareBatch(shown:Preview) {
        check(shown.route==grant.route && shown.count==1 && shown.index==0)
        val pending=checkNotNull(HarwPageProvider.prepare(tab.view.context.applicationContext,"und",
            grant.route.target.code,checkNotNull(shown.renderIr)))
        try {
            check(current()==grant && pending.review.choice==choice &&
                pending.review.count==shown.rows.size && pending.review.outputLimit==4096 &&
                (endpoint==null || pending.review.endpoint==endpoint))
            // Every batch uses the same disclosed exact endpoint and model.
            if(endpoint==null) endpoint=pending.review.endpoint
            permit=pending
            preview=shown
        } catch(e:Throwable) {pending.close(); throw e}
    }
    suspend fun capture() {
        check(!submitted && preview==null && current()==grant)
        val bridge=checkNotNull(tab.article)
        check(transition {bridge.captureDocument(it)}==WorldState.Review)
        check(tab.article===bridge && current()==grant)
        prepareBatch(checkNotNull(bridge.review()))
    }
    /** A single explicit page-level action covers only the frozen document,
     * exact provider, endpoint, target, time and bounded batch budget. */
    suspend fun confirm(first:Preview,progress:(Int)->Unit):Boolean {
        check(!submitted && first===preview && current()==grant)
        submitted=true
        val bridge=checkNotNull(tab.article)
        var shown=first
        while(completed<maxBatches) {
            check(current()==grant && tab.article===bridge)
            val native=checkNotNull(permit)
            try {
                val dispatch=CompletableDeferred<Request?>()
                bridge.approveAndDispatch(shown,{ request ->
                    dispatch.complete(request.takeIf {
                        current()==grant && tab.article===bridge && request.route==grant.route &&
                            request.rows.map {row -> row.id to row.text}==shown.rows.map {row -> row.id to row.text}
                    })
                },{dispatch.complete(null)})
                val request=checkNotNull(dispatch.await())
                check(current()==grant && tab.article===bridge)
                val values=native.execute(checkNotNull(shown.renderIr))
                currentCoroutineContext().ensureActive()
                check(current()==grant && tab.article===bridge && values.size==request.rows.size)
                val result=Result(request.operation,request.digest,request.route.destination.stamp,Outcome.Accepted,
                    request.rows.zip(values).map { (source,text)-> Literal(source.id,text) })
                check(bridge.receive(result)==Phase.Ready && current()==grant)
                val change=checkNotNull(bridge.preview())
                check(current()==grant && transition {bridge.applyReviewed(change,it)}==WorldState.Applied)
                completed++
                progress(completed)
            } finally {
                native.close()
                permit=null
                preview=null
            }
            if(!bridge.moreInQueue || completed==maxBatches) {
                restoredOnly=true
                return !bridge.moreInQueue
            }
            check(current()==grant)
            val state=transition {bridge.captureDocument(it)}
            if(state==WorldState.Applied) {
                restoredOnly=true
                return !bridge.moreInQueue
            }
            check(state==WorldState.Review && tab.article===bridge && current()==grant)
            shown=checkNotNull(bridge.review())
            prepareBatch(shown)
        }
        restoredOnly=true
        return false
    }
}

@Composable internal fun BoxScope.HarwLocalPagePanel(tab:Tab,choice:HarwPageChoice,target:Target,dismiss:()->Unit) {
    var top by remember {mutableStateOf(-1)}
    var run by remember {mutableStateOf<HarwLocalPagePlan?>(null)}
    var task by remember {mutableStateOf<Job?>(null)}
    var status by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val list=rememberScrollState()
    val active=run
    val shown=active?.preview
    var attempted by remember {mutableStateOf(false)}
    var showDetails by remember {mutableStateOf(false)}
    fun close() {
        task?.cancel()
        run?.let {tab.cancelPlan(it)}
        dismiss()
    }
    BackHandler {close()}
    DisposableEffect(tab) { onDispose {task?.cancel();run?.let {tab.cancelPlan(it)}} }
    LaunchedEffect(active) {if(active!=null) {delay(180000L);tab.cancelPlan(active)}}
    LaunchedEffect(top) {
        if(top>0 && !attempted && active==null) {
            attempted=true
            val owner=HarwLocalPagePlan.start(tab,choice,target,top)
            if(owner==null) status="Seite nicht freigegeben."
            else {
                run=owner
                status="Seite wird lokal vorbereitet …"
                task=scope.launch {
                    try { owner.capture();status="" }
                    catch(e:CancellationException) {throw e}
                    catch(_:Exception) {tab.cancelPlan(owner);run=null;status="Seite konnte nicht vorbereitet werden."}
                    finally {task=null}
                }
            }
        }
    }
    Surface(Modifier.align(Alignment.BottomCenter).padding(horizontal=12.dp,vertical=10.dp).fillMaxWidth().fillMaxHeight(.48f)
        .onGloballyPositioned {top=it.positionInWindow().y.toInt();run?.moved(top)},shape=RoundedCornerShape(24.dp),
        color=MaterialTheme.colorScheme.surfaceContainer,tonalElevation=4.dp) {
        Column(Modifier.padding(16.dp).verticalScroll(list),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ganze Seite übersetzen",style=MaterialTheme.typography.titleLarge)
                    Text(tab.origin,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ActionIcon("close","Schließen",action=::close)
            }
            Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(target.name,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                    Text("${choice.provider} / ${choice.model}",style=MaterialTheme.typography.bodyMedium)
                }
            }
            if(shown!=null && task==null) {
                Text("Geeignete öffentliche Texte der geladenen Seite, auch außerhalb des Bildschirms.")
                Text("Anbieter: ${active?.review?.endpoint}. Die Website sieht die Übersetzung. Bis zu 32 Anfragen in 3 Minuten; Kosten möglich. Kein Crawling oder Speichern.",style=MaterialTheme.typography.bodySmall)
                if(ArticleApproval.requiresForegroundReview(tab.address))
                    Text("Nur übersetzen, wenn du dazu berechtigt bist.",style=MaterialTheme.typography.bodySmall)
                TextButton({showDetails=!showDetails}) {Text(if(showDetails) "Vorschau ausblenden" else "Vorschau des ersten Abschnitts")}
                if(showDetails) shown.rows.forEachIndexed {i,row -> Text("${i+1}. ${row.text}",Modifier.padding(vertical=4.dp))}
            }
            if(status.isNotBlank()) Text(status)
            if(task==null && shown!=null && active!=null) Button(onClick={
                task=scope.launch {
                    try {
                        status="Übersetzung läuft …"
                        val complete=active.confirm(shown) {n -> status="$n Abschnitte übersetzt …"}
                        if(!complete) android.widget.Toast.makeText(tab.view.context,
                            "Seite teilweise übersetzt · Anfragelimit erreicht",android.widget.Toast.LENGTH_LONG).show()
                        run=null;dismiss()
                    } catch(e:CancellationException) {throw e}
                    catch(_:Exception) {
                        tab.cancelPlan(active);run=null
                        status=if(active.completedBatches>0) "Teilweise übersetzt · weitere Verarbeitung beendet."
                            else "Übersetzung konnte nicht bestätigt werden."
                    } finally {task=null}
                }
            },modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),enabled=top>0) {Text("Ganze Seite übersetzen")}
            TextButton(::close) {Text(if(task==null)"Schließen" else "Anhalten")}
        }
    }
}
