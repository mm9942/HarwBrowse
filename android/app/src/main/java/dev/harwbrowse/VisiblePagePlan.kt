package dev.harwbrowse

import android.graphics.Rect
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import dev.harwbrowse.account.*
import dev.harwbrowse.siwc.PlanPageApproval
import dev.harwbrowse.siwc.PlanPageEvidence
import dev.harwbrowse.translation.*
import dev.harwbrowse.translation.Result
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*

// This route never receives the direct API key, its approval, the chat transcript,
// a URL supplied by the page or a claim of public status inferred from DNS.
internal data class PageWindow(
    val left:Int,val top:Int,val width:Int,val height:Int,val x:Int,val y:Int,val panelTop:Int
) {
    fun bounds()=PlanBounds.measure(height,panelTop-top)

    companion object {
        fun read(tab:Tab,panelTop:Int):PageWindow? {
            val v=tab.view
            if(!v.isShown || !v.hasWindowFocus() || !v.isAttachedToWindow ||
                v.alpha!=1f || v.width<=0 || v.height<=0) return null
            val insets=androidx.core.view.ViewCompat.getRootWindowInsets(v) ?: return null
            val ime=androidx.core.view.WindowInsetsCompat.Type.ime()
            if(insets.isVisible(ime) || insets.getInsets(ime).bottom!=0) return null
            val rect=Rect()
            if(!v.getLocalVisibleRect(rect) || rect!=Rect(0,0,v.width,v.height)) return null
            val p=IntArray(2)
            v.getLocationInWindow(p)
            return PageWindow(p[0],p[1],v.width,v.height,v.scrollX,v.scrollY,panelTop)
                .takeIf {it.bounds()!=null}
        }
    }
}

// The native foreground page lease is shared by the separate ChatGPT and
// Harwness local-provider paths. Neither route gains the other's authority.
internal sealed interface ForegroundPageReview {
    val grant: WorldGrant
    fun current(): WorldGrant?
    fun moved(top: Int? = null)
    fun close()
}

internal class VisiblePagePlan private constructor(
    private val tab:Tab, private val account:TranslationAccount, private val choice:TranslationChoice,
    private val provider:ChatGptProvider, override val grant:WorldGrant,
    private val window:PageWindow, private val until:Long, private val accountUntil:Long
): ForegroundPageReview {
    private val evidence=AtomicReference<PlanPageEvidence?>(null)
    private var closed=false
    private var submitted=false
    private var restoredOnly=false
    var preview by mutableStateOf<Preview?>(null)
        private set

    companion object {
        // Called by the native public-content confirmation only. A preview-only
        // profile and a default unregistered provider cannot enter the bridge.
        fun start(tab:Tab, account:TranslationAccount, choice:TranslationChoice,
                  provider:ChatGptProvider, target:Target, panelTop:Int):VisiblePagePlan? {
            if(!tab.sheet || !tab.pagePrepared || !tab.currentArticle(tab.address) ||
                !ArticleApproval.foregroundEligibleUrl(tab.address,tab.origin) ||
                choice.provider!=TranslationProvider.ChatGPT || !account.isCurrent(choice) ||
                !provider.status().canTranslate) return null
            val status=account.owner.accounts.value[choice.provider] ?: return null
            val now=SystemClock.elapsedRealtime()
            if(!status.eligible(now) || status.localPreviewOnly || status.revision!=choice.revision) return null
            val window=PageWindow.read(tab,panelTop) ?: return null
            val route=provider.previewRoute(choice.model,target,Usage(1,2048,0)) ?: return null
            if(route.destination.route!=PLAN_ROUTE || route.destination.model!=choice.model) return null
            val memory=ScopeStore.Key(ScopeStore.Binding(ScopeStore.Scope("normal",ScopeStore.Kind.Site,tab.origin),
                "und",target.code))
            val grant=WorldGrant(UUID.randomUUID().toString(),tab.address,tab.origin,tab.slot,
                UUID.randomUUID().toString(),tab.slot.revision,memory,route,publicArticle=true,
                scriptsAllowed=tab.scripts,privacyAllows=tab.currentArticle(tab.address),
                captureAllowed=true,shareWithPage=true,restoreAllowed=true,viewport=window.bounds() ?: return null)
            val run=VisiblePagePlan(tab,account,choice,provider,grant,window,now+180000L,status.validUntilElapsedMs)
            if(!tab.bindPlan(run)) { run.close(); return null }
            return run
        }
    }

    // Main thread only. IO sees an immutable, immediately revocable snapshot.
    override fun current():WorldGrant? {
        if(closed || tab.slot!==grant.surface || !tab.currentArticle(grant.url)) return null
        if(restoredOnly) return grant.copy(captureAllowed=false,shareWithPage=false)
        if(!tab.sheet || !account.isCurrent(choice) || !provider.status().canTranslate ||
            SystemClock.elapsedRealtime()>=minOf(until,accountUntil) ||
            PageWindow.read(tab,window.panelTop)!=window) return null
        return grant
    }

    override fun moved(top:Int?) {
        if(!closed && !restoredOnly && (top==null || top!=window.panelTop ||
            PageWindow.read(tab,top)!=window)) tab.cancelPlan(this)
    }

    override fun close() {
        if(closed) return
        closed=true
        evidence.set(null)
        provider.clearSelection()
        preview=null
    }

    private suspend fun transition(start:((WorldState)->Unit)->Unit):WorldState {
        val done=CompletableDeferred<WorldState>()
        start {done.complete(it)}
        return done.await()
    }

    suspend fun capture() {
        check(!submitted && preview==null && current()==grant)
        val bridge=checkNotNull(tab.article)
        check(transition {bridge.capturePlan(checkNotNull(grant.viewport),it)}==WorldState.Review)
        check(tab.article===bridge && current()==grant)
        val shown=checkNotNull(bridge.review())
        check(shown.route==grant.route && shown.count==1 && shown.index==0)
        // capturePlan is the ONLY method able to bind PLAN_ROUTE, and returns
        // only rows whose complete glyph boxes fit the unobstructed viewport.
        val aliases=java.util.Collections.unmodifiableSet(shown.rows.map {it.id}.toSet())
        evidence.set(PlanPageEvidence(grant,shown,choice,grant.surface.revision,aliases,until,accountUntil))
        preview=shown
    }

    suspend fun confirm(shown:Preview) {
        check(!submitted && shown===preview && current()==grant)
        submitted=true
        val bridge=checkNotNull(tab.article)
        val approval=checkNotNull(PlanPageApproval.onClick(provider,shown,evidence::get))
        val pending=CompletableDeferred<(suspend ()->Result)?>()
        bridge.approveAndDispatch(shown,{ request ->
            pending.complete(if(current()==grant && tab.article===bridge)
                provider.bindPage(approval,request) else null)
        },{pending.complete(null)})
        val send=checkNotNull(pending.await())
        check(current()==grant && tab.article===bridge)
        val response=send()
        currentCoroutineContext().ensureActive()
        check(current()==grant && tab.article===bridge && response.outcome==Outcome.Accepted)
        check(bridge.receive(response)==Phase.Ready && current()==grant)
        val change=checkNotNull(bridge.preview())
        check(current()==grant && transition {bridge.applyReviewed(change,it)}==WorldState.Applied)
        restoredOnly=true
        evidence.set(null)
        provider.clearSelection()
        preview=null
    }
}

// Stop a tap through a review from focusing a form or changing the page.
// Back and the labelled close button remain available to accessibility.
@Composable internal fun BoxScope.ReviewBackdrop(onDismiss:()->Unit) {
    Box(Modifier.matchParentSize().clickable(interactionSource=remember { MutableInteractionSource() },
        indication=null,onClick=onDismiss).clearAndSetSemantics {})
}

// A fixed height keeps the reviewed viewport unchanged while the native
// excerpts scroll. Page scroll, zoom or resize cancels the pending approval.
@Composable internal fun BoxScope.VisiblePlanPanel(tab:Tab,account:TranslationAccount,
    choice:TranslationChoice,provider:ChatGptProvider,target:Target,dismiss:()->Unit) {
    var top by remember {mutableStateOf(-1)}
    var run by remember {mutableStateOf<VisiblePagePlan?>(null)}
    var task by remember {mutableStateOf<Job?>(null)}
    var status by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val list=rememberScrollState()
    val linked by account.owner.accounts.collectAsState()
    val active=run
    val preview=active?.preview
    fun close() {
        task?.cancel()
        active?.let {tab.cancelPlan(it)}
        dismiss()
    }
    BackHandler {close()}
    DisposableEffect(tab) {
        onDispose {
            task?.cancel()
            run?.let {tab.cancelPlan(it)}
        }
    }
    LaunchedEffect(active,linked,choice) {
        if(active!=null) {
            if(!account.isCurrent(choice)) tab.cancelPlan(active)
            else {
                val until=linked[choice.provider]?.validUntilElapsedMs ?: 0L
                delay((until-SystemClock.elapsedRealtime()).coerceIn(0L,180000L))
                tab.cancelPlan(active)
            }
        }
    }
    if(active!=null) ReviewBackdrop(::close)
    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.48f)
        .onGloballyPositioned {
            top=it.positionInWindow().y.toInt()
            run?.moved(top)
        },tonalElevation=4.dp) {
        Column(Modifier.padding(14.dp).verticalScroll(list)) {
            Text(tab.origin,style=MaterialTheme.typography.titleMedium)
            Text("ChatGPT · Konto "+choice.accountNumber+" · "+choice.model+" · "+target.name)
            if(preview==null) {
                Text("Ich bestätige, dass die sichtbaren Texte öffentlich sind und ich sie übersetzen lassen darf. Die Vorschau bleibt auf diesem Gerät.")
                ArticleApproval.siteReviewNotice(tab.address)?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
            } else {
                if(tab.article?.incomplete==true) Text("Weitere Textstellen bleiben im Original.")
                Text("Nur diese Texte gehen an ChatGPT. Die Website kann die Übersetzung lesen. Eine Anfrage verbraucht Plankontingent. Es gibt keine garantierte Kostengrenze.")
                preview.rows.forEachIndexed {i,row -> Text((i+1).toString()+". "+row.text,Modifier.padding(vertical=6.dp))}
            }
            if(status.isNotEmpty()) Text(status)
            if(task==null && account.isCurrent(choice)) {
                Button(onClick={
                    if(task==null) {
                        val owner=active ?: VisiblePagePlan.start(tab,account,choice,provider,target,top)
                        if(owner==null) status="Keine gültige Freigabe für diesen Ausschnitt."
                        else {
                            run=owner
                            task=scope.launch {
                                try {
                                    if(preview==null) {
                                        status="Ausschnitt wird geprüft …"
                                        owner.capture()
                                        status=""
                                        list.scrollTo(0)
                                    } else {
                                        status="Übersetzung läuft …"
                                        owner.confirm(preview)
                                        run=null
                                        dismiss()
                                    }
                                } catch(e:CancellationException) {throw e}
                                catch(_:Exception) {tab.cancelPlan(owner)}
                                finally {task=null}
                            }
                        }
                    }
                },enabled=top>0 && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)==0) {Text(if(preview==null) "Sichtbare Texte prüfen" else "Seite übersetzen")}
            }
            TextButton({close()}) {Text(if(task==null)"Schließen" else "Anhalten")}
        }
    }
}
