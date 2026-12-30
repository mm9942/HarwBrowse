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
import dev.harwbrowse.account.TranslationAccountOwner
import dev.harwbrowse.account.TranslationProvider
import dev.harwbrowse.translation.*
import dev.harwbrowse.translation.Result
import kotlinx.coroutines.*
import java.util.UUID

/** Small presentation contract; the SDK build variant delegates to Harwness
 * rather than creating API clients or reading raw credentials in HarwBrowse. */
internal data class HarwPageChoice(val provider:String,val model:String,val accountRef:String?=null)
internal data class HarwPageReview(val choice:HarwPageChoice,val endpoint:String,val count:Int,val outputLimit:Int)
internal interface HarwPagePermit:AutoCloseable {
    val review:HarwPageReview
    suspend fun execute(fresh:RenderIr):List<String>
    fun cancel()
}

internal data class HarwDocumentReview(val choice:HarwPageChoice,val endpoint:String,val count:Int,val requests:Int,val inputBytes:Int,val reservedOutputTokens:Int,val parallelism:Int=1)
internal enum class DocumentTaskPhase { Pending,Running,Validated,Retired }
internal data class DocumentTaskStatus(val index:Int,val first:Int,val last:Int,val phase:DocumentTaskPhase)
internal data class DocumentRunProgress(val tasks:List<DocumentTaskStatus>)
internal interface HarwDocumentPermit:AutoCloseable {
    val review:HarwDocumentReview
    fun progress():DocumentRunProgress?=null
    suspend fun execute(fresh:RenderIr,verify:suspend ()->Boolean):List<String>
    fun cancel()
}

internal data class HarwChatReview(val choice:HarwPageChoice,val endpoint:String,val inputBytes:Int)
internal interface HarwChatPermit:AutoCloseable {
    val review:HarwChatReview
    suspend fun execute(freshPrompt:String):String
    fun cancel()
}

/** Whole-document authority is bound to the exact foreground engine and visit,
 * never to a scroll offset, panel height, or visual viewport geometry.
 * The renderer independently revalidates the frozen text before each effect. */
internal fun loadedDocumentLeaseCurrent(closed:Boolean, sameSurface:Boolean, currentArticle:Boolean,
                                        sheet:Boolean, now:Long, until:Long, undoOnly:Boolean):Boolean =
    !closed && sameSurface && currentArticle && (undoOnly || (sheet && now<until))

// A completed inventory or measured excerpt keeps only local undo authority.
// No provider, permit, preview or text is copied out of the existing bridge.
internal class DocumentUndo(
    applied:WorldGrant, private val foreground:(WorldGrant)->Boolean
):ForegroundPageReview {
    override val grant=applied.copy(captureAllowed=false,shareWithPage=false)
    private var retained=false
    private var closed=false

    // Switching tabs can be followed by detach and onPause. A failed
    // identity check is terminal, even if a later document has the same URL.
    fun retain(slot:EngineSlot, address:String, committedUrl:String?, state:WorldState, confirmed:Boolean):Boolean {
        val scoped = grant.loadedDocument ||
            (grant.viewport!=null && grant.route.destination.route==PLAN_ROUTE)
        if(!closed && confirmed && state==WorldState.Applied && scoped &&
            grant.restoreAllowed && WorldPolicy.allowed(grant) && grant.surface===slot &&
            grant.url==address && address==committedUrl) {
            retained=true
            return true
        }
        close()
        return false
    }

    // A detached view may keep its undo, but only the live foreground
    // document can use it. The bridge still checks the exact DOM before undo.
    override fun current():WorldGrant? = grant.takeIf { retained && !closed && foreground(it) }
    override fun moved(top:Int?) = Unit
    override fun close() { closed=true }
}

// Account entitlements and sites with their own review requirements
// never inherit the loaded-page scope of a local API assignment.
internal fun needsExcerpt(url:String,choice:HarwPageChoice) =
    ArticleApproval.requiresForegroundReview(url) || choice.accountRef!=null || choice.provider=="chatgpt-plan"

internal enum class DocumentRunStage { Capture,Prepare,Review,Dispatch,Validate,Apply,Complete }

/** Shared consumer fence for the actual whole-document provider path.
 * Network work is invoked exactly once with the approved frame. A provider
 * can call the guard between its own bounded batches. Recheck renderer source
 * and foreground authority again after the last result, before apply. */
internal suspend fun dispatchReviewedDocument(
    frame:RenderIr,
    current:()->Boolean,
    verifySource:suspend ()->Boolean,
    execute:suspend (RenderIr,suspend ()->Boolean)->List<String>,
    apply:suspend (RenderIr,List<String>)->Boolean,
    stage:(DocumentRunStage)->Unit
) {
    suspend fun verified():Boolean {
        currentCoroutineContext().ensureActive()
        if(!current())return false
        val valid=verifySource()
        currentCoroutineContext().ensureActive()
        return valid&&current()
    }
    repeat(2){check(verified())}
    stage(DocumentRunStage.Dispatch)
    val values=execute(frame){verified()}.toList()
    stage(DocumentRunStage.Validate)
    currentCoroutineContext().ensureActive()
    check(values.size==frame.slots.size && verified())
    stage(DocumentRunStage.Apply)
    check(current() && apply(frame,values))
}

internal class HarwLocalPagePlan private constructor(
    private val tab:Tab, private val choice:HarwPageChoice, override val grant:WorldGrant,
    private val until:Long,private val externalOwner:ChatGptProvider?,private val approval:PageAccountApproval,
    private val window:PageWindow?
):ForegroundPageReview {
    private var closed=false
    private var submitted=false
    @Volatile private var automaticGrant:SiteAutoTranslation.Grant?=null
    private var restoredOnly=false
    private var stage=DocumentRunStage.Capture
    private var dispatchFault:TranslationDispatchFault?=null
    private var dispatchDescription:String?=null
    private var permit:HarwDocumentPermit?=null
    private var analysis by mutableStateOf<PageAnalysisJob?>(null)
    val analysisReview:PageAnalysisReview? get()=analysis?.review
    var candidate by mutableStateOf<CandidateReview?>(null)
        private set
    private var decision:CompletableDeferred<Boolean>?=null
    var preview by mutableStateOf<RenderIr?>(null)
        private set
    val review:HarwDocumentReview? get()=permit?.review
    val incomplete get()=tab.article?.incomplete==true
    suspend fun progress():DocumentRunProgress? {
        val native=permit ?:return null
        return try{withContext(Dispatchers.IO){native.progress()}}
        catch(e:CancellationException){throw e}catch(_:Exception){null}
    }
    fun failureNotice():String {
        if(SystemClock.elapsedRealtime()>=until)return "Seitenfreigabe abgelaufen. Kein automatischer Neuversand."
        if(tab.slot!==grant.surface||!tab.currentArticle(grant.url)||!tab.sheet)
            return "Die Seite oder ihre Vordergrundfreigabe hat sich geändert. Kein automatischer Neuversand."
        if(approval.block(choice,externalOwner?.status())!=null || analysis?.accountCurrent()==false)
            return "ChatGPT-Kontofreigabe oder Modellliste geändert. Kein automatischer Neuversand."
        return when(stage){
            DocumentRunStage.Capture->"Die geladenen Textgruppen konnten nicht sicher erfasst werden."
            DocumentRunStage.Prepare->"Modellzuordnung, Verbindung oder IR-Budget konnte nicht bestätigt werden."
            DocumentRunStage.Review->"Die geprüften Textgruppen sind nicht mehr unverändert freigegeben."
            DocumentRunStage.Dispatch->(dispatchDescription?:(dispatchFault?:TranslationDispatchFault.Unknown).message)+" Bereits gesendete Anfragen können Kosten verursachen."
            DocumentRunStage.Validate->"Die Seite oder Modellfreigabe konnte vor der Anwendung nicht bestätigt werden."
            DocumentRunStage.Apply->"Der Renderer konnte den vollständigen IR-Patch nicht bestätigen."
            DocumentRunStage.Complete->"Die Freigabe für weitere Verarbeitung ist beendet."
        }+" Keine automatische Wiederholung."
    }

    companion object {
        /** Explicit same-document public rendering scope, not an agent or crawler. */
        fun start(tab:Tab, choice:HarwPageChoice,target:Target, panelTop:Int,externalOwner:ChatGptProvider?,approval:PageAccountApproval,
                  excerpt:Boolean=false):HarwLocalPagePlan? {
            if(!tab.sheet || !tab.pagePrepared || !tab.currentArticle(tab.address) ||
                !ArticleApproval.foregroundEligibleUrl(tab.address,tab.origin)) return null
            if((choice.provider=="chatgpt-plan")!=(choice.accountRef!=null)) return null
            val measured=PageWindow.read(tab,panelTop) ?: return null
            val window=measured.takeIf {excerpt || needsExcerpt(tab.address,choice)}
            if(approval.block(choice,externalOwner?.status())!=null)return null
            fun nonce()=UUID.randomUUID().toString()
            val route=TranslationRoute(Destination(nonce(),if(choice.accountRef==null)HARW_LOCAL_ROUTE else PLAN_DOCUMENT_ROUTE,
                choice.model,nonce()),target,Usage(1,4096,0))
            val memory=ScopeStore.Key(ScopeStore.Binding(ScopeStore.Scope("normal",ScopeStore.Kind.Site,tab.origin),
                "und",target.code))
            val grant=WorldGrant(nonce(),tab.address,tab.origin,tab.slot,nonce(),tab.slot.revision,memory,route,
                publicArticle=true,scriptsAllowed=tab.scripts,privacyAllows=tab.currentArticle(tab.address),
                captureAllowed=true,shareWithPage=true,restoreAllowed=true,loadedDocument=true,
                viewport=window?.bounds())
            if((window!=null && grant.viewport==null) || DocumentProjection.forGrant(grant)==null) return null
            val run=HarwLocalPagePlan(tab,choice,grant,SystemClock.elapsedRealtime()+180000L,externalOwner,approval,window)
            if(!tab.bindPlan(run)) {run.close(); return null}
            return run
        }
    }

    override fun current():WorldGrant? {
        if(!loadedDocumentLeaseCurrent(closed,tab.slot===grant.surface,tab.currentArticle(grant.url),
                tab.sheet,SystemClock.elapsedRealtime(),until,restoredOnly)) return null
        if(!restoredOnly && window!=null && PageWindow.read(tab,window.panelTop)!=window)return null
        if(!restoredOnly && (analysis?.accountCurrent()==false || automaticGrant?.live()==false))return null
        if(!restoredOnly && choice.accountRef!=null && approval.block(choice,externalOwner?.status())!=null)return null
        return if(restoredOnly) grant.copy(captureAllowed=false,shareWithPage=false) else grant
    }
    override fun moved(top:Int?) {
        // A scroll never widens an excerpt. Loaded inventories can reflow.
        if(!closed && !restoredOnly && ((window!=null && top!=window.panelTop) || current()==null))
            tab.cancelPlan(this)
    }
    // A renderer acknowledgement can race the continuation of confirm().
    // Detach first so suspension and the coroutine cannot close a permit twice.
    private fun releasePermit(cancel:Boolean) {
        val native=permit
        permit=null
        val job=analysis
        analysis=null
        decision?.cancel()
        decision=null
        candidate=null
        job?.close()
        preview=null
        if(native!=null) {
            try { if(cancel) native.cancel() } finally { native.close() }
        }
    }
    fun stopForUndo() {
        restoredOnly=true
        releasePermit(cancel=true)
    }
    override fun close() {
        if(closed) return
        closed=true
        releasePermit(cancel=true)
    }
    private suspend fun transition(start:((WorldState)->Unit)->Unit):WorldState {
        val done=CompletableDeferred<WorldState>()
        start {done.complete(it)}
        return done.await()
    }
    suspend fun capture() {
        stage=DocumentRunStage.Capture
        check(!submitted && preview==null && current()==grant)
        val bridge=checkNotNull(tab.article)
        check(transition {bridge.captureDocument(it)}==WorldState.Review)
        check(tab.article===bridge && current()==grant)
        val shown=checkNotNull(bridge.reviewedDocument())
        stage=DocumentRunStage.Prepare
        val pending=checkNotNull(HarwPageProvider.prepareDocument(tab.view.context.applicationContext,"und",grant.route.target.code,shown,choice,externalOwner) {
            approval.current(choice) && automaticGrant?.live()!=false
        })
        try {
            check(current()==grant && tab.article===bridge && pending.review.choice==choice &&
                pending.review.count==shown.slots.size && pending.review.requests>0)
            permit=pending;preview=shown;stage=DocumentRunStage.Review
        } catch(e:Throwable){pending.close();throw e}
    }
    /** Replace the ordinary unsent permit only after a successful local quote.
     * This route has no site-rule entry point. Each external row leases separately. */
    suspend fun prepareAnalysis(shown:RenderIr,roles:Set<PageAnalysisRole>,configuration:PageRoleConfiguration) {
        check(HarwPageAnalysis.available && roles.isNotEmpty() && configuration.canPrepare(roles))
        check(configuration.withinProjection(roles,window!=null))
        check(!submitted && analysis==null && permit!=null && shown===preview && current()==grant)
        val bridge=checkNotNull(tab.article)
        stage=DocumentRunStage.Prepare
        check(transition {bridge.verifyDocument(shown,it)}==WorldState.Review)
        check(current()==grant && tab.article===bridge && shown===bridge.reviewedDocument())
        val pending=HarwPageAnalysis.prepare(tab.view.context.applicationContext,shown,grant.route.target.code,choice,roles,externalOwner,approval) {
            current()==grant && tab.article===bridge && bridge.reviewedDocument()===shown
        }
        try {
            check(current()==grant && tab.article===bridge && shown===bridge.reviewedDocument())
            check(pending.accountCurrent() && pending.rolesCurrent() && pending.review.frame===shown && pending.review.document.choice==choice &&
                pending.review.target==grant.route.target.code &&
                configuration.matches(roles,pending.review.before + pending.review.checks) &&
                (window!=null || (pending.review.before + pending.review.checks).none {it.choice.accountRef!=null}))
            val original=checkNotNull(permit)
            permit=null
            try {original.cancel()} finally {original.close()}
            analysis=pending
            stage=DocumentRunStage.Review
        } catch(e:Throwable) {pending.close();throw e}
    }

    private suspend fun requestChecks(shown:CandidateReview):Boolean {
        check(current()==grant && submitted && decision==null)
        val answer=CompletableDeferred<Boolean>()
        decision=answer
        candidate=shown
        return try {answer.await()} finally {
            decision=null
            candidate=null
        }
    }

    fun approveChecks(shown:CandidateReview) {
        if(candidate===shown && current()==grant) decision?.complete(true)
    }

    /** Single reviewed document job. Harwness owns the budget partition and
     * validates every model response before the renderer receives one patch. */
    suspend fun confirm(shown:RenderIr,approved:PageAnalysisReview?=null,
                        automatic:SiteAutoTranslation.Grant?=null,localCheck:PageTermCheck?=null,
                        reserve:()->Boolean={false}):Boolean {
        if(automatic!=null) {
            check(window==null && approved==null && analysis==null && automatic.accepts(approval))
            automaticGrant=automatic
        }
        check(!submitted && shown===preview && current()==grant)
        submitted=true
        val bridge=checkNotNull(tab.article)
        val native=permit
        val job=analysis
        val comparison=localCheck?.takeIf { automatic==null && it.startDocument(grant) }
        try {
            check(approved===job?.review && (job==null)==(native!=null))
            dispatchReviewedDocument(shown,
                current={current()==grant && tab.article===bridge},
                verifySource={ (job==null || job.rolesCurrent()) &&
                    transition{bridge.verifyDocument(shown,it)}==WorldState.Review &&
                    (job==null || job.rolesCurrent()) },
                execute={fresh,verify->
                    // Reserve only after the renderer has verified the original source twice.
                    if(automatic!=null)check(current()==grant && reserve())
                    if(job==null) checkNotNull(native).execute(fresh,verify)
                    else job.executeReviewed(checkNotNull(approved),capture={
                        check(verify())
                        checkNotNull(bridge.reviewedDocument())
                    },approveChecks=::requestChecks)
                },
                apply={fresh,values-> (job==null || job.rolesCurrent()) && current()==grant &&
                    tab.article===bridge && transition { done ->
                        bridge.applyDocument(fresh,values,done) { proof ->
                            if(tab.article===bridge && current()===grant)
                                comparison?.documentApplied(grant,fresh,proof)
                        }
                    }==WorldState.Applied},
                stage={stage=it}
            )
            restoredOnly=true;stage=DocumentRunStage.Complete
            return !bridge.incomplete
        } catch(e:CancellationException) {throw e}
        catch(e:Exception) {
            if(stage==DocumentRunStage.Dispatch) {
                val fault=(e as? TranslationDispatchException)?.fault?:TranslationDispatchFault.Unknown
                dispatchFault=fault
                val detailed=e as? TranslationDispatchException
                dispatchDescription=detailed?.description
                if(!tab.isPrivate)BrowserExitDiagnostics.noteTranslationFault(tab.view.context,fault,detailed)
            }
            throw e
        } finally {releasePermit(cancel=false)}
    }
}

@Composable internal fun BoxScope.HarwLocalPagePanel(tab:Tab,choice:HarwPageChoice,target:Target,dismiss:()->Unit,externalOwner:ChatGptProvider?=null,siteAuto:SiteAutoTranslation?=null,automatic:SiteAutoTranslation.Grant?=null,enableAutoInitially:Boolean=false,
    accountOwner:TranslationAccountOwner,openModels:()->Unit,excerpt:Boolean=false,
    localCheck:PageTermCheck?=null,onComparison:()->Unit=dismiss) {
    val visibleOnly=excerpt || needsExcerpt(tab.address,choice)
    val accounts by accountOwner.accounts.collectAsState()
    val account=accounts[TranslationProvider.ChatGPT]
    // A new account snapshot must invalidate the original choice. Never
    // recapture the two revisions on recomposition under an open review.
    val approval=remember(tab,choice,externalOwner,accountOwner) {
        val states=accountOwner.accounts
        PageAccountApproval({externalOwner?.status()},
            {states.value[TranslationProvider.ChatGPT]},SystemClock::elapsedRealtime,states)
    }
    val origin=remember(tab){tab.origin}
    val slot=remember(tab){tab.slot}
    val openedGrant=remember(siteAuto,origin,target,choice) {
        automatic ?: siteAuto?.grant(origin)?.takeIf {it.target==target && it.choice==choice}
    }
    var completed by remember {mutableStateOf(false)}
    fun pauseUnfinished() { if(!completed)siteAuto?.pause(openedGrant) }
    var top by remember {mutableStateOf(-1)}
    var run by remember {mutableStateOf<HarwLocalPagePlan?>(null)}
    var task by remember {mutableStateOf<Job?>(null)}
    var status by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val list=rememberScrollState()
    val active=run
    val shown=active?.preview
    var attempted by remember {mutableStateOf(false)}
    var autoDispatched by remember {mutableStateOf(false)}
    var selectedRoles by remember(active) {mutableStateOf(emptySet<PageAnalysisRole>())}
    val manualRoles=HarwPageAnalysis.available
    var discoveredRoles by remember(active) { mutableStateOf<PageRoleConfiguration?>(null) }
    val roleConfiguration=remember(discoveredRoles,approval,account) {
        discoveredRoles?.recheck(approval,externalOwner?.status())
    }
    LaunchedEffect(active,account) {
        if(active!=null && active.current()==null && run===active) {
            status=active.failureNotice()
            pauseUnfinished()
            task?.cancel()
            tab.cancelPlan(active,showNotice=false)
            run=null
        }
    }
    var roleConfigurationFailed by remember(active) { mutableStateOf(false) }
    val rolesReady=!manualRoles || roleConfiguration!=null
    val projectionAllowed=roleConfiguration?.withinProjection(selectedRoles,visibleOnly) ?: selectedRoles.isEmpty()
    val executableSelection=projectionAllowed && (roleConfiguration?.canPrepare(selectedRoles) ?: selectedRoles.isEmpty())
    LaunchedEffect(active,manualRoles) {
        if(active!=null && manualRoles) {
            try {
                val configuration=HarwPageAnalysis.configuration(tab.view.context.applicationContext,externalOwner,approval)
                selectedRoles=configuration.configured
                discoveredRoles=configuration
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {pauseUnfinished();roleConfigurationFailed=true}
        }
    }
    val aggregate=active?.analysisReview
    val candidate=active?.candidate
    var enableAuto by remember {mutableStateOf(enableAutoInitially)}
    var showDetails by remember {mutableStateOf(false)}
    var progress by remember(active){mutableStateOf<DocumentRunProgress?>(null)}
    LaunchedEffect(active,task) {
        while(active!=null && task!=null) {
            progress=active.progress()
            delay(250)
        }
    }
    fun dispatch(owner:HarwLocalPagePlan,frame:RenderIr,approved:PageAnalysisReview?=null,
                 auto:SiteAutoTranslation.Grant?=null,enableOnSuccess:Boolean=false) {
        if(approved!==owner.analysisReview || (approved!=null && (!manualRoles || auto!=null)))return
        if(task!=null||run!==owner||owner.preview!==frame)return
        val reviewed=owner.review
        val prior=siteAuto?.grant(origin)
        val related=siteAuto?.providerGrants(choice).orEmpty()
        task=scope.launch {
            try {
                status="Übersetzung läuft …"
                val comparison=localCheck?.takeIf { auto==null && owner.grant.route.destination.route==HARW_LOCAL_ROUTE }
                val complete=owner.confirm(frame,approved,auto,comparison) {
                    auto!=null && reviewed!=null && run===owner && tab.slot===slot &&
                        siteAuto?.reserve(origin,target,slot,reviewed,auto,approval)==true
                }
                currentCoroutineContext().ensureActive()
                check(run===owner && tab.slot===slot && tab.origin==origin)
                completed=true
                if(enableOnSuccess && approved==null && auto==null && siteAuto!=null && reviewed!=null &&
                    siteAuto.grant(origin)===prior && !siteAuto.enable(origin,target,reviewed,approval)) {
                    android.widget.Toast.makeText(tab.view.context,
                        "Automatik nicht aktiviert. Prüfe Konto und Seitenlimit.",android.widget.Toast.LENGTH_LONG).show()
                }
                if(!complete) android.widget.Toast.makeText(tab.view.context,
                    "Teilweise übersetzt. Einige Textgruppen bleiben im Original.",android.widget.Toast.LENGTH_LONG).show()
                run=null
                val bridge=tab.article
                if(comparison!=null && bridge?.state==WorldState.Applied &&
                    comparison.documentReport(slot,tab.address,bridge.confirmedTextCount)!=null)
                    onComparison()
                else dismiss()
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {
                if((e as? TranslationDispatchException)?.fault in setOf(TranslationDispatchFault.PlanUsageLimit,TranslationDispatchFault.PlanUnavailable,
                    TranslationDispatchFault.PlanAuth,TranslationDispatchFault.PlanPolicy,TranslationDispatchFault.PlanNotEligible))
                    related.forEach {siteAuto?.pause(it)}
                tab.cancelPlan(owner);run=null
                status=if(approved==null)"Übersetzung konnte nicht bestätigt werden."
                    else "Übersetzung oder Überprüfung nicht bestätigt. Bereits gesendete Anfragen können Kosten verursachen."
            } finally {pauseUnfinished();task=null}
        }
    }
    LaunchedEffect(automatic,active,shown,task,roleConfiguration,roleConfigurationFailed) {
        if(!visibleOnly&&automatic!=null&&aggregate==null&&!autoDispatched&&active!=null&&shown!=null&&task==null&&top>0 &&
            (rolesReady||roleConfigurationFailed)) {
            autoDispatched=true
            val reviewed=active.review
            val automaticRolesClear=if(!manualRoles) true else try {
                roleConfiguration?.permitsExistingAutoRule()==true &&
                    HarwPageAnalysis.configuration(tab.view.context.applicationContext,externalOwner,approval).permitsExistingAutoRule()
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {false}
            if(automaticRolesClear && run===active && task==null &&
                reviewed!=null && active.current()==active.grant && tab.slot===slot &&
                siteAuto?.canReserve(origin,target,slot,reviewed,automatic,approval)==true) {
                dispatch(active,shown,auto=automatic)
            } else {
                siteAuto?.pause(automatic)
                enableAuto=siteAuto?.prefers(tab.origin,target)==true
                status=if(!automaticRolesClear)
                    "Automatik pausiert: Zusatzrollen müssen für diese Seite geprüft und freigegeben werden."
                else "Automatik pausiert. Prüfe Anbieter und Seitenbudget vor dem manuellen Übersetzen."
            }
        }
    }
    fun close() {
        pauseUnfinished()
        task?.cancel()
        run?.let {tab.cancelPlan(it,showNotice=false)}
        dismiss()
    }
    BackHandler {close()}
    DisposableEffect(tab) { onDispose {pauseUnfinished();task?.cancel();run?.let {tab.cancelPlan(it,showNotice=false)}} }
    LaunchedEffect(active) {if(active!=null) {delay(180000L);pauseUnfinished();tab.cancelPlan(active)}}
    val imeBottom=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    LaunchedEffect(top,imeBottom) {
        if(imeBottom==0 && top>0 && !attempted && active==null) {
            attempted=true
            val owner=HarwLocalPagePlan.start(tab,choice,target,top,externalOwner,approval,visibleOnly)
            if(owner==null) {pauseUnfinished();status="Seite nicht freigegeben."}
            else {
                run=owner
                status="Seite wird lokal vorbereitet …"
                task=scope.launch {
                    try { owner.capture();status="" }
                    catch(e:CancellationException) {throw e}
                    catch(_:Exception) {pauseUnfinished();tab.cancelPlan(owner);run=null;status="Seite konnte nicht vorbereitet werden."}
                    finally {task=null}
                }
            }
        }
    }
    if(visibleOnly) ReviewBackdrop(::close)
    Surface(Modifier.align(Alignment.BottomCenter).padding(horizontal=12.dp,vertical=10.dp).fillMaxWidth().fillMaxHeight(.48f)
        .onGloballyPositioned {top=it.positionInWindow().y.toInt();run?.moved(top)},shape=RoundedCornerShape(24.dp),
        color=MaterialTheme.colorScheme.surfaceContainer,tonalElevation=4.dp) {
        Column(Modifier.padding(16.dp).verticalScroll(list),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if(visibleOnly)"Sichtbarer Ausschnitt" else "Ganze Seite übersetzen",style=MaterialTheme.typography.titleLarge)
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
                if(visibleOnly) {
                    Text("Nur diese sichtbaren Texte werden gesendet. Die Website kann die Übersetzung lesen.")
                    shown.slots.forEachIndexed { i,slot -> Text("${i+1}. ${slot.text}") }
                } else Text("Geeignete öffentliche Texte der geladenen Seite, auch außerhalb des Bildschirms. Die Website kann die Übersetzung lesen.")
                if(manualRoles && aggregate==null) {
                    Text("Zusatzrollen für diese Seite",style=MaterialTheme.typography.titleSmall)
                    if(roleConfigurationFailed) Text("Rollenauswahl konnte nicht geladen werden. Öffne die Seite erneut oder prüfe die Anbieter.")
                    else if(roleConfiguration==null) Text("Modellzuordnungen werden lokal geprüft …")
                    val configuration=roleConfiguration
                    PageAnalysisRole.entries.forEach {role->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(role.title)
                                if(configuration!=null) {
                                    val option=configuration[role]
                                    if(option==null) Text("Nicht eingerichtet",style=MaterialTheme.typography.bodySmall)
                                    option?.label?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                                    option?.blocked?.let {
                                        Text(it.notice,style=MaterialTheme.typography.bodySmall,
                                            color=MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            Switch(checked=role in selectedRoles,enabled=configuration!=null &&
                                (role in configuration.executable || role in selectedRoles),onCheckedChange={checked->
                                selectedRoles=if(checked)selectedRoles+role else selectedRoles-role
                                if(checked)enableAuto=false
                            })
                        }
                    }
                    if(!projectionAllowed) Text("ChatGPT benötigt einen sichtbaren Ausschnitt. Öffne die Ausschnittprüfung oder schalte die betroffene Zusatzrolle für diese Seite aus.",
                        style=MaterialTheme.typography.bodySmall)
                    else if(!executableSelection) Text("Schalte gesperrte Rollen für diese Seite aus oder ändere die Zuordnung.",
                        style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={if(task==null && run===active) {close();openModels()}}) {
                        Text("Modelle und Konto verwalten")
                    }
                }
                if(aggregate!=null) PageAnalysisReviewPanel(aggregate)
                else if(selectedRoles.isEmpty()) active?.review?.let {r->
                    Text("${r.count} Textbausteine · ${r.requests} Modellanfrage"+if(r.requests==1)"" else "n",style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
                    if(r.requests>1)Text(if(r.parallelism>1)"Bis zu ${r.parallelism} gleichzeitig · positionsgebunden"
                        else "Nacheinander · Kontolimit oder Anbietergrenze",style=MaterialTheme.typography.bodySmall)
                    Text("Anbieter: ${r.endpoint}. Nur IR-Text; keine neuen Website-Aufrufe. Kosten möglich.",style=MaterialTheme.typography.bodySmall)
                    if(choice.accountRef!=null)Text("Nutzt deinen ChatGPT-Tarif. Das Ausgabelimit wird lokal geprüft und ist keine Kostengarantie.",
                        style=MaterialTheme.typography.bodySmall)
                }
                if(active?.incomplete==true)Text("Einige Textgruppen sind geschützt oder überschreiten das Seitenlimit und bleiben im Original.",style=MaterialTheme.typography.bodySmall)
                if(ArticleApproval.requiresForegroundReview(tab.address))
                    Text("Nur übersetzen, wenn du dazu berechtigt bist.",style=MaterialTheme.typography.bodySmall)
                if(!visibleOnly && aggregate==null) {
                    TextButton({showDetails=!showDetails}) {Text(if(showDetails) "Vorschau ausblenden" else "Alle ${shown.slots.size} Textstellen ansehen")}
                    if(showDetails) shown.slots.forEachIndexed {i,row -> Text("${i+1}. ${row.text}",Modifier.padding(vertical=4.dp))}
                }
            }
            if(candidate!=null && aggregate!=null && active!=null) {
                PageAnalysisReviewPanel(aggregate,candidate)
                Button(onClick={active.approveChecks(candidate)},modifier=Modifier.fillMaxWidth()) {
                    Text("Überprüfung freigeben und bei Erfolg anwenden")
                }
            } else if(status.isNotBlank()) Text(status)
            if(task!=null) progress?.let {current->
                val validated=current.tasks.count{it.phase==DocumentTaskPhase.Validated}
                val running=current.tasks.count{it.phase==DocumentTaskPhase.Running}
                Text("$validated von ${current.tasks.size} Antwortgruppen geprüft · $running in Arbeit",style=MaterialTheme.typography.titleSmall)
                if(current.tasks.isNotEmpty())
                    LinearProgressIndicator(progress={validated.toFloat()/current.tasks.size},modifier=Modifier.fillMaxWidth())
                if(current.tasks.size>1) {
                    TextButton({showDetails=!showDetails}){Text(if(showDetails)"Bereiche ausblenden" else "Bereiche anzeigen")}
                    if(showDetails)current.tasks.forEach {group->
                        Text("Bereich ${group.index+1} · Text ${group.first}–${group.last} · "+when(group.phase){
                            DocumentTaskPhase.Pending->"wartet"
                            DocumentTaskPhase.Running->"in Arbeit"
                            DocumentTaskPhase.Validated->"geprüft"
                            DocumentTaskPhase.Retired->"verworfen"
                        },style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if(task==null && shown!=null && active!=null) {
                if(!visibleOnly && siteAuto!=null && rolesReady && selectedRoles.isEmpty() && aggregate==null && (!manualRoles||roleConfiguration?.permitsExistingAutoRule()==true)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Diese Website immer übersetzen",style=MaterialTheme.typography.titleSmall)
                            Text("Website-Regel wird verschlüsselt gespeichert. Anbieter in jeder App-Sitzung neu bestätigen. Bis zu 32 automatische Modellanfragen; Kosten möglich.",style=MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked=enableAuto||siteAuto.prefers(tab.origin,target),onCheckedChange={checked->
                            enableAuto=checked
                            if(!checked)siteAuto.disable(tab.origin)
                        })
                    }
                }
                Button(onClick={
                    if(task==null && run===active && rolesReady && executableSelection) {
                        if(aggregate!=null) dispatch(active,shown,aggregate)
                        else if(selectedRoles.isNotEmpty()) {
                            if(manualRoles && roleConfiguration!=null) {
                                val roles=selectedRoles
                                status="Anbieter und Gesamtbudget werden lokal geprüft …"
                                task=scope.launch {
                                    try {active.prepareAnalysis(shown,roles,roleConfiguration);status=""}
                                    catch(e:CancellationException) {throw e}
                                    catch(_:Exception) {
                                        pauseUnfinished();tab.cancelPlan(active);run=null
                                        status="Rollen nicht vorbereitet. Prüfe Modelle, Konto, API-Schlüssel und Textumfang. Keine Anfrage gesendet."
                                    } finally {task=null}
                                }
                            }
                        } else {
                            val arm=!visibleOnly && (!manualRoles||roleConfiguration?.permitsExistingAutoRule()==true) &&
                                (enableAuto||siteAuto?.prefers(origin,target)==true)
                            dispatch(active,shown,enableOnSuccess=arm)
                        }
                    }
                },modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),enabled=top>0 && rolesReady && executableSelection) {
                    Text(when {
                        aggregate!=null->"Anfragen für diese Seite freigeben"
                        selectedRoles.isNotEmpty()->"Anfragen und Limits prüfen"
                        !visibleOnly && siteAuto!=null && (!manualRoles||roleConfiguration?.permitsExistingAutoRule()==true) &&
                            (enableAuto||siteAuto.prefers(origin,target))->"Übersetzen und Automatik bestätigen"
                        visibleOnly->"Diesen Ausschnitt übersetzen"
                        else->"Ganze Seite übersetzen"
                    })
                }
            }
            TextButton(::close) {Text(if(task==null)"Schließen" else "Anhalten")}
        }
    }
}
