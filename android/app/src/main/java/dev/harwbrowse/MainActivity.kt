package dev.harwbrowse

import dev.harwbrowse.account.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import dev.harwbrowse.translation.IsolatedWorldArticleBridge
import dev.harwbrowse.translation.ApprovedPageVisit
import dev.harwbrowse.translation.translateVisit
import dev.harwbrowse.translation.WorldGrant
import dev.harwbrowse.translation.WorldPolicy
import dev.harwbrowse.translation.WorldState
import dev.harwbrowse.translation.HARW_LOCAL_ROUTE
import android.widget.Toast
import dev.harwbrowse.tabs.TabLedger
import dev.harwbrowse.translation.BridgeState
import dev.harwbrowse.translation.TrustedPageTranslationBridge
import dev.harwbrowse.translation.PagePath
import dev.harwbrowse.translation.Literal


internal class Tab(private val context: Context, val demo: Boolean, private val networkReady: Boolean, val scripts:Boolean, private val historyLog:OriginHistory, private val privateProfile:PrivateProfileLease?=null) : BrowserEnginePort {
    val isPrivate:Boolean get()=privateProfile!=null
    val privateData:WebData? get()=privateProfile?.data
    val id = UUID.randomUUID().toString()
    var pinned by mutableStateOf(false)
    var category by mutableStateOf("")
    var topic by mutableStateOf("")
    var workLabel by mutableStateOf("")
    var visits by mutableStateOf(0L)
    var selected by mutableStateOf(0L)
    var title by mutableStateOf("")
    var siteIcon by mutableStateOf<Bitmap?>(null)
        private set
    var preview by mutableStateOf<Bitmap?>(null)
    private val compiler = SurfaceCompiler(id)
    var slot by mutableStateOf(compiler.observe(false))
        private set
    var origin by mutableStateOf(if (demo) "Lokale Demo" else if (networkReady) "Neuer Tab" else "Offline · Worker-Schutz fehlt")
        private set
    private var failed = false
    var address by mutableStateOf("")
    private var recoveryUrl by mutableStateOf<String?>(null)
    val restoredPending get()=recoveryUrl!=null
    fun prepareRecovered(row:RecoveryTab):Boolean {
        if(isPrivate||demo||closed||discarded||address.isNotEmpty()||
            (ActiveSessionCodec.safeUrl(row.url)!=row.url && directOrigin(row.url)!=row.url))return false
        pinned=row.pinned;category=row.category;topic=row.topic;workLabel=row.workLabel
        if(row.url.isNotEmpty()) {
            address=row.url;origin=directOrigin(row.url)?:return false
            recoveryUrl=row.url;ready=false
        }
        return true
    }
    fun resumeRecovered():Boolean {
        val expected=recoveryUrl?:return false
        if(address!=expected||!tryNavigate(expected))return false
        recoveryUrl=null
        return true
    }
    var status by mutableStateOf("Original")
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var back by mutableStateOf(false)
    var forward by mutableStateOf(false)
    private var epoch = 0L
    private var closed = false
    var discarded by mutableStateOf(false)
        private set
    var rendererFailed by mutableStateOf(false)
        private set
    var article by mutableStateOf<IsolatedWorldArticleBridge?>(null)
        private set
    var permission by mutableStateOf<ArticleApproval?>(null)
        private set
    var sheet by mutableStateOf(false)
    private var autoOffered:EngineSlot?=null
    // An explicit "open to review" gesture does not spend a remembered
    // provider rule. Keep redirects and SPA entries manual until a new visit.
    private var manualDocument=false
    private var autoPending:EngineSlot?=null
    fun requestAutoTranslation():Boolean {
        if(manualDocument||autoOffered===slot||sheet||article!=null||!pagePrepared||ArticleApproval.requiresForegroundReview(address))return false
        // Model/page capture and native credential access are mutually exclusive.
        if(view.credentials.active!=null&&!checkBroker(view.credentials.invalidate()))return false
        if(!currentArticle(address)||
            !ArticleApproval.foregroundEligibleUrl(address,origin))return false
        autoOffered=slot;autoPending=slot;sheet=true
        return true
    }
    fun takeAutoTranslation():Boolean {
        val pending=autoPending
        autoPending=null
        return pending===slot&&sheet
    }
    // Only a finished touch-scroll can request another viewport. Text reflow,
    // renderer scripts and programmatic scroll callbacks never issue a request.
    var viewportGesture by mutableStateOf(0L)
        private set
    fun scrolledByUser() {
        if(sheet && article!=null && ready && view.isShown && view.hasWindowFocus()) viewportGesture++
    }
    val localAccess=LocalAccessController()
    private val document=DocumentLifecycle()
    private val searchHost by lazy {
        NativePageSearch.Host(view) {
            slot.takeIf {ready && !discarded && !closed && view.isShown}
        }
    }
    fun openSearch(expected:EngineSlot,report:(Int,Int)->Unit)=searchHost.open(expected,report)
    private fun invalidateDocument(target:String?, traversal:Boolean=false) {
        undoneSlot=null
        searchHost.reset()
        document.prepare(target,traversal)
        ready=false
        committedUrl=null
        title=""
        siteIcon=null
    }
    private fun publishPage(v:WebView) {
        if(!document.ready || closed || failed || discarded || ready || v.url!=address) return
        title=runCatching {v.title}.getOrNull().orEmpty().filterNot {it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'}.take(80)
        siteIcon=runCatching {v.favicon}.getOrNull()?.takeIf { !it.isRecycled && it.width in 1..512 && it.height in 1..512 }
        slot=compiler.observe(false)
        ready=true
    }
    private var committedUrl:String?=null
    fun currentArticle(url:String):Boolean = !isPrivate && !closed && !demo && !discarded && !busy &&
        !failed && ready && networkReady && view.rendererUsable && scripts && view.credentials.active==null && view.settings.javaScriptEnabled &&
        !view.settings.blockNetworkLoads && view.isShown && view.hasWindowFocus() &&
        view.certificate!=null && view.url==url && address==url && committedUrl==url &&
        directOrigin(url)==origin
    fun sitePrivacy(expected:EngineSlot):SitePrivacySnapshot? {
        if(closed || demo || discarded || !view.rendererUsable || expected!==slot || directOrigin(address)!=origin) return null
        val site=PrivacySite.parse(origin.removePrefix("https://"))?.takeIf{it.origin==origin} ?: return null
        return SitePrivacySnapshot(site,
            ready && !failed && committedUrl==address && view.url==address && view.certificate!=null,
            runCatching {(privateProfile?.cookies() ?: CookieManager.getInstance()).acceptThirdPartyCookies(view)}.getOrNull(),
            view.settings.javaScriptEnabled)
    }
    private var planSession:ForegroundPageReview?=null
    var paired by mutableStateOf<ApprovedPageVisit?>(null)
        private set
    var pairedRunning by mutableStateOf(false)
        private set

    fun dismissTranslation() {
        if (pairedRunning) dropArticle() else sheet=false
    }
    fun bindPlan(run:ForegroundPageReview):Boolean {
        val grant=run.grant
        val bridge=standby ?: return false
        if(!sheet || !pagePrepared || !currentArticle(grant.url) || grant.surface!==slot ||
            grant.origin!=origin || grant.url!=expectedPage || !dev.harwbrowse.translation.foregroundLiteralRoute(grant.route.destination.route) ||
            article!=null || permission!=null || paired!=null || planSession!=null || run.current()!=grant) return false
        planSession=run
        if(!bridge.bindCurrent(grant,slot)) {
            planSession=null
            return false
        }
        standby=null
        article=bridge
        return true
    }
    fun cancelPlan(run:ForegroundPageReview,showNotice:Boolean=true) {
        if(planSession!==run) return
        if(run is HarwLocalPagePlan && article?.hasConfirmedUndo==true) {
            run.stopForUndo()
            return
        }
        if(article?.state==WorldState.Applied) return
        val uncertain=article?.state in listOf(WorldState.Applying,WorldState.Restoring)
        val reason=if(uncertain)"Änderung unklar. Keine Wiederholung."
            else (run as? HarwLocalPagePlan)?.failureNotice() ?: "Ausschnitt nicht mehr freigegeben. Keine automatische Wiederholung."
        dropArticle()
        if(showNotice||uncertain)Toast.makeText(context,reason,Toast.LENGTH_LONG).show()
    }
    fun viewportChanged() {
        planSession?.moved()
        val owner=permission ?: return
        if(owner.initial.viewport!=null && !owner.halted && article?.state!=WorldState.Applied &&
            !owner.onScreen(this)) {
            owner.stopSending()
            article?.invalidate()
        }
    }
    val planTarget get()=planSession?.grant?.route?.target
    val planModel get()=planSession?.grant?.route?.destination?.model
    val planIsHarwLocal get()=planSession?.grant?.route?.destination?.route==HARW_LOCAL_ROUTE
    private var standby by mutableStateOf<IsolatedWorldArticleBridge?>(null)
    // A successful local undo retires the isolated JS world. Remember only
    // the exact engine generation, never the old authority or page content.
    private var undoneSlot by mutableStateOf<EngineSlot?>(null)
    fun canReopenOriginal(expected:EngineSlot,url:String):Boolean =
        sheet && undoneSlot===expected && slot===expected && article==null &&
        permission==null && paired==null && planSession==null && standby==null &&
        currentArticle(url) && ArticleApproval.eligibleUrl(url,origin)

    private var expectedPage:String?=null
    private var preparedEpoch:Long?=null
    val pagePrepared get()=standby?.state==WorldState.Ready && preparedEpoch==slot.epoch
    fun canReviewInNewTab(expected:EngineSlot,url:String):Boolean =
        sheet && expected===slot && !isPrivate && !closed && !demo && !discarded && !busy &&
        !failed && networkReady && ready && scripts && view.rendererUsable &&
        view.credentials.active==null && view.settings.javaScriptEnabled && !view.settings.blockNetworkLoads &&
        view.isShown && view.hasWindowFocus() && view.certificate!=null && address==url &&
        document.offersSeparateVisit(url,view.url,committedUrl) && directOrigin(url)==origin &&
        article==null && permission==null && paired==null && planSession==null &&
        ArticleApproval.foregroundEligibleUrl(url,origin) && IsolatedWorldArticleBridge.supported()

    fun channelProblem(url:String):String {
        if(canReviewInNewTab(slot,url)) return "Diese Ansicht hat keinen eigenen bestätigten Seitenaufruf."
        if(!currentArticle(url)) return "Die HTTPS-Seite ist noch nicht sicher im Vordergrund bestätigt."
        if(!IsolatedWorldArticleBridge.supported()) {
            val version=runCatching {androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context)?.versionName}
                .getOrNull()?.take(64) ?: "unbekannt"
            return "Android System WebView ($version) unterstützt noch keine isolierten JavaScript-Kanäle. Aktualisiere WebView im Play Store."
        }
        return if(standby?.state==WorldState.Waiting && expectedPage==url && preparedEpoch==slot.epoch)
            "Der isolierte Kanal hat noch nicht geantwortet. Öffne die Seite bei Bedarf erneut."
        else "Der isolierte Kanal wurde für dieses Dokument nicht eingerichtet. Öffne die Seite erneut."
    }
    fun canRetryChannel(expected:EngineSlot,url:String):Boolean = sheet && slot===expected &&
        !pagePrepared && currentArticle(url) && ArticleApproval.foregroundEligibleUrl(url,origin) &&
        article==null && permission==null && paired==null && planSession==null && IsolatedWorldArticleBridge.supported()
    fun retryChannel(expected:EngineSlot,url:String,selected:()->Boolean):Boolean {
        if(!selected() || !canRetryChannel(expected,url)) return false
        // Explicit fresh GET; never replay a POST or silently transfer page data.
        return navigateDirect(url) { selected() && slot===expected && currentArticle(url) }
    }
    private fun retireStandby() {
        val old=standby
        standby=null
        expectedPage=null
        preparedEpoch=null
        runCatching {old?.invalidate()}
    }
    private fun preparePage(raw:String) {
        retireStandby()
        if(isPrivate || demo || !scripts || !networkReady || closed || discarded) return
        val pin=directOrigin(raw) ?: return
        val target=if(raw==pin) "$pin/" else raw
        if(!ArticleApproval.foregroundEligibleUrl(target,pin)) return
        val bridge=IsolatedWorldArticleBridge.prepare(view,target,pin,
            active={ currentArticle(target) && preparedEpoch==slot.epoch },
            rendererUsable={!closed&&!discarded&&view.rendererUsable}) {
            val owner=paired
            val plan=planSession
            if(plan!=null) plan.current()
            else if(owner!=null) owner.current()?.takeIf {
                it.surface===slot && it.url==target && permission==null &&
                    (it==owner.grant || (owner is BinderPageVisit &&
                        !it.captureAllowed && !it.shareWithPage && WorldPolicy.matches(owner.grant,it,true)))
            } else permission?.takeIf {it.initial.surface===slot && it.initial.url==target && it.onScreen(this)}?.live(slot)
        }
        if(bridge.state!=WorldState.Waiting) return
        standby=bridge
        expectedPage=target
        bridge.onInvalidated={
            if(standby===bridge) standby=null
            if(article===bridge) {
                undoneSlot=if(currentArticle(target))
                    permission?.restoredSurface(bridge.state,bridge.sections,slot,target) else null
                val owner=planSession as? HarwLocalPagePlan
                val notice=when(bridge.state) {
                    WorldState.Restored -> "Original wiederhergestellt"
                    WorldState.Unknown -> "Änderung unklar. Keine automatische Wiederholung."
                    WorldState.NativePanel -> owner?.failureNotice()?:"Kein geeigneter sichtbarer Text gefunden."
                    else -> owner?.failureNotice()?:"Seite geändert. Übersetzung beendet."
                }
                article=null
                releasePermit()
                Toast.makeText(context,notice,Toast.LENGTH_LONG).show()
            }
        }
    }
    fun authorizeArticle(issuer:ArticleApproval):Boolean {
        val grant=issuer.initial
        val bridge=standby ?: return false
        if(!sheet || !pagePrepared || !currentArticle(grant.url) || grant.surface!==slot || !issuer.onScreen(this) ||
            grant.origin!=origin || article!=null || permission!=null || paired!=null || grant.url!=expectedPage) return false
        permission=issuer
        if(!bridge.bindCurrent(grant,slot)) {
            permission=null
            issuer.revoke()
            return false
        }
        standby=null
        article=bridge
        return true
    }
    // Native-only callback, never a deep link, intent argument or WebView API.
    // Owner approval and exact capture must both survive the asynchronous job.
    suspend fun translateRegisteredPage(visit:ApprovedPageVisit):WorldState {
        check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
        val grant=visit.grant
        val bridge=standby
        if(bridge==null || !pagePrepared || !sheet || grant.surface!=slot ||
            grant.origin!=origin || grant.url!=expectedPage || !currentArticle(grant.url) ||
            permission!=null || article!=null || paired!=null || visit.current()!=grant ||
            !ArticleApproval.eligibleUrl(grant.url,grant.origin) ||
            dev.harwbrowse.translation.foregroundLiteralRoute(grant.route.destination.route) ||
            grant.route.destination.route=="https://api.openai.com/v1/responses") {
            visit.revoke()
            return WorldState.Stale
        }
        paired=visit
        var done=false
        try {
            if(!bridge.bindCurrent(grant,slot)) return WorldState.Stale
            standby=null
            article=bridge
            pairedRunning=true
            val result=bridge.translateVisit(visit,foreground={
                sheet && article===bridge && paired===visit && permission==null &&
                    slot==grant.surface && origin==grant.origin && currentArticle(grant.url)
            })
            val samePage=paired===visit && article===bridge && sheet && slot==grant.surface &&
                currentArticle(grant.url) && visit.current()==grant
            val restoreOnly=grant.restoreAllowed && bridge.hasConfirmedUndo
            done=samePage && (result==WorldState.Applied || (result==WorldState.Stale && restoreOnly))
            return when {
                result==WorldState.Unknown -> WorldState.Unknown
                !samePage -> WorldState.Stale
                else -> result
            }
        } finally {
            if(paired===visit) {
                pairedRunning=false
                if(!done) dropArticle()
            }
        }
    }
    fun releaseEmpty(bridge:IsolatedWorldArticleBridge):Boolean {
        if(article!==bridge || !bridge.releaseEmpty()) return false
        permission?.revoke()
        permission=null
        article=null
        standby=bridge
        return true
    }
    private fun releasePermit() {
        // Detach all leases before calling potentially re-entrant native or
        // provider cancellation. One failed cleanup must not preserve another.
        val plan=planSession;planSession=null
        val grant=permission;permission=null
        val owner=paired;pairedRunning=false;paired=null
        sheet=false
        autoPending=null
        runCatching {localAccess.dismiss()}
        runCatching {plan?.close()}
        runCatching {grant?.revoke()}
        runCatching {owner?.revoke()}
    }
    private fun dropArticle() {
        val old=article;article=null
        releasePermit()
        runCatching {old?.invalidate()}
    }
    private fun checkBroker(status: CredentialStatus?): Boolean {
        if (status == CredentialStatus.DISCARD_VIEW && !discarded) {
            discarded = true
            dropArticle()
            runCatching {view.visibility=android.view.View.GONE}
            runCatching {if(view.rendererUsable)view.stopLoading()}
        }
        return !discarded && !closed
    }
    private fun preservePageUndo():Boolean {
        val bridge=article ?: return false
        if(failed || paired!=null || pairedRunning) return false
        permission?.let {
            return bridge.hasConfirmedUndo && it.initial.url==address && address==committedUrl && it.preserveUndo(slot)
        }
        if(!ready) return false
        val owner=planSession ?: return false
        val undo=when(owner) {
            is DocumentUndo -> owner
            is HarwLocalPagePlan, is VisiblePagePlan -> DocumentUndo(owner.grant) { slot===it.surface && currentArticle(it.url) }
        }
        if(!undo.retain(slot,address,committedUrl,bridge.state,bridge.hasConfirmedUndo)) return false
        if(owner!==undo) {
            // Detach the provider before invoking potentially reentrant cleanup.
            planSession=undo
            runCatching {owner.close()}
        }
        return true
    }
    // Leaving the foreground revokes transmission immediately. Only an
    // acknowledged local undo may survive, never a pending or paired write.
    fun suspendUi(preserveNativeCredentials:Boolean=false) {
        runtime.cancelPendingReload()
        if(closed||discarded||!view.rendererUsable)return
        if(preservePageUndo()) {
            localAccess.dismiss()
            sheet=false
            checkBroker(view.credentials.invalidate())
        } else if(preserveNativeCredentials && view.credentials.active!=null) {
            // Android may pause the Activity while its own credential selector is
            // open. Never preserve a translation grant or a tab after detachment.
            editor?.cancelRestore()
            dropArticle()
        } else revoke()
    }
    fun revoke(): Boolean {
        if(closed||discarded||!view.rendererUsable)return false
        editor?.cancelRestore()
        dropArticle()
        return !closed && checkBroker(view.credentials.invalidate())
    }
    fun refreshCredentialDefaults(visible:Boolean=true) {
        if(closed||discarded||!view.rendererUsable)return
        val allowed=visible&&!demo&&!isPrivate&&ready&&!failed&&!busy&&article==null&&!sheet&&
            committedUrl==address&&view.url==address
        checkBroker(view.credentials.applyDefaults(address,CredentialPreferences.read(context),allowed))
    }
    fun credentialStatus(kind: SiteCredential) {
        if(isPrivate||demo)return
        val previous=CredentialPreferences.read(context)
        CredentialPreferences.set(context,kind,!previous.allows(kind))
        refreshCredentialDefaults()
    }
    val view: CredentialWebView = CredentialWebView(context,privateProfile).apply {
        settings.apply {
            if(!demo) configureReadingViewport()
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            blockNetworkLoads = demo || !networkReady
            javaScriptEnabled = scripts
            domStorageEnabled = !demo
        }
        (privateProfile?.cookies() ?: CookieManager.getInstance()).setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if(closed || discarded) return true
                val target=r.url.toString()
                if (r.isForMainFrame) {
                    runtime.cancelPendingReload()
                    if(!this@Tab.revoke() || !allowsNavigation(demo,target)) return true
                    preparePage(target)
                }
                return !allowsNavigation(demo,target)
            }

            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) =
                resourceGate(demo, r.url.toString())

            override fun onPageCommitVisible(v: WebView, url: String) {
                if (!demo && !closed && !discarded && !failed && v.url == url) {
                    origin=document.commit(url,v.url) ?: return
                    committedUrl=url
                    if (v.isShown && article == null && !checkBroker(credentials.commit(url))) return
                    historyLog.committed(origin)
                    publishPage(v)
                }
            }

            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if(closed || discarded) return
                if (r.isForMainFrame && (demo || document.error(r.url.toString()))) {
                    retireStandby()
                    invalidateDocument(null)
                    revoke()
                    failed = true
                    origin = "Ladefehler"
                }
            }

            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                runCatching {handler.cancel()}
                if(closed || discarded) return
                retireStandby()
                invalidateDocument(null)
                revoke()
                failed = true
                origin = "Zertifikatsfehler"
            }

            override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean {
                // Android explicitly requires disposing this unusable WebView.
                // Returning false would allow the renderer crash to kill the app.
                if(!isPrivate && !demo && !rendererFailed)runCatching {
                    BrowserExitDiagnostics.noteRenderer(context,detail.didCrash(),detail.rendererPriorityAtExit())
                }
                rendererGone(v)
                return true
            }

            override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) {
                if(closed || discarded) return
                runtime.cancelPendingReload()
                if(!revoke()) {
                    if(!closed&&!discarded&&view.rendererUsable)runCatching {v.stopLoading()}
                    return
                }
                invalidateDocument(null)
                if(preparedEpoch!=null || expectedPage!=url) retireStandby()
                failed = false
                if (!demo) {
                    origin = "Wird geladen …"
                    if (!document.start(url)) {
                        failed = true
                        origin = "Ziel blockiert"
                        runCatching {v.stopLoading()}
                        return
                    }
                }
                slot = compiler.observe(true)
                if(standby!=null) preparedEpoch=slot.epoch
                siteIcon = null
                preview = null
                this@Tab.title = ""
                ready = false
                if (!demo) address = url
            }

            override fun onScaleChanged(v:WebView,oldScale:Float,newScale:Float) {
                if(!closed&&!discarded&&oldScale!=newScale) viewportChanged()
            }

            override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) {
                if(closed || discarded) return
                if(!demo) {
                    if(closed || discarded || failed || v.url!=url) return
                    val index=runCatching {
                        val list=v.copyBackForwardList()
                        list.currentIndex.takeIf { it in 0 until list.size &&
                            list.getItemAtIndex(it)?.url==url && v.url==url } ?: -1
                    }.getOrDefault(-1)
                    val leased=article!=null || permission!=null || planSession!=null ||
                        paired!=null || credentials.active!=null || sheet
                    if(address!=url || document.displacesCapture(url,v.url,index,leased)) {
                        if(!revoke()) return
                        retireStandby()
                        committedUrl=null
                        undoneSlot=null
                        searchHost.reset()
                        ready=false
                        this@Tab.title=""
                        siteIcon=null
                    }
                    if(!document.history(url,v.url,index)) return
                    address=url
                    document.origin?.let {origin=it}
                    publishPage(v)
                }
                back = runCatching {v.canGoBack()}.getOrDefault(false)
                forward = runCatching {v.canGoForward()}.getOrDefault(false)
            }

            override fun onPageFinished(v: WebView, url: String) {
                if(closed || discarded || failed) return
                if(!demo && !document.finish(url,v.url)) return
                back = runCatching {v.canGoBack()}.getOrDefault(false)
                forward = runCatching {v.canGoForward()}.getOrDefault(false)
                if(!demo) {
                    publishPage(v)
                    if(!isPrivate)NormalCookiePersistence.request()
                    return
                }
                this@Tab.title = v.title.orEmpty().filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }.take(80)
                slot = compiler.observe(false)
                ready = true
                // The authored header precedes every form. Never capture other pages.
                if (demo && v.width > 0 && v.scrollY == 0) {
                    val density = v.resources.displayMetrics.density
                    val bitmap = Bitmap.createBitmap(240, 72, Bitmap.Config.ARGB_8888)
                    val scale = maxOf(240f / v.width, 1f / density)
                    Canvas(bitmap).apply {
                        scale(scale, scale)
                        clipRect(0f, 0f, v.width.toFloat(), 72f * density)
                        v.draw(this)
                    }
                    preview = bitmap
                }
            }
        }
    }

    private val runtime=WebRuntime(view,scripts,
        { !demo && networkReady && !closed && !discarded && !busy && view.rendererUsable },
        { revoke() },{ target ->
            invalidateDocument(target,traversal=target!=null)
            preparePage(target ?: address)
        },{ navigationFailed() })
    override fun navigate(address: String) { tryNavigate(address) }

    // Reopen via a fresh GET, never WebView.reload (which could replay a
    // form submission). No provider, model, key, DOM or approval is reused.
    fun reopenForTranslation(expected:EngineSlot,url:String,halted:ArticleApproval?,
                             selected:()->Boolean):Boolean {
        if(!selected() || !sheet || slot!==expected || !currentArticle(url) ||
            !ArticleApproval.eligibleUrl(url,origin) || standby!=null || paired!=null || planSession!=null)
            return false
        if(halted==null) {
            if(!canReopenOriginal(expected,url)) return false
        } else {
            val old=article ?: return false
            if(permission!==halted || halted.initial.surface!==expected || halted.initial.url!=url ||
                !canReloadStoppedPage(old.state,old.sections,halted.halted)) return false
        }
        return navigateDirect(url) { selected() && slot===expected && currentArticle(url) }
    }

    fun tryNavigate(url:String,manualReview:Boolean=false):Boolean {
        val accepted=navigateDirect(url,null)
        if(accepted) manualDocument=manualReview
        return accepted
    }

    private fun navigateDirect(url:String,reopening:(()->Boolean)?):Boolean {
        runtime.cancelPendingReload()
        return try {
            if(closed||discarded||busy||!networkReady||demo||!view.rendererUsable||!allowsNavigation(false,url)||!revoke())return false
            if(!runtime.admits(url)) return false
            if(reopening!=null) {
                if(!reopening()) return false
                preparePage(url)
                if(standby?.state!=WorldState.Waiting || expectedPage!=url ||
                    !runtime.admits(url) || !reopening()) {
                    retireStandby()
                    return false
                }
            }
            invalidateDocument(url)
            if(reopening==null) preparePage(url) else manualDocument=true
            view.loadUrl(url)
            recoveryUrl=null
            address = url
            origin = "Wird geladen …"
            siteIcon = null
            true
        } catch (_:RuntimeException) {
            navigationFailed()
            false
        }
    }
    private fun navigationFailed(){
        if(closed||discarded)return
        runCatching {retireStandby()}
        runCatching {dropArticle()}
        invalidateDocument(null)
        failed=true;origin="Ladefehler"
    }
    private fun move(offset: Int) {
        runtime.cancelPendingReload()
        if(!demo) {
            runtime.run(if(offset<0) WebRuntime.Action.BACK else WebRuntime.Action.FORWARD,address)
            return
        }
        if (!revoke()) return
        val history = view.copyBackForwardList()
        val index = history.currentIndex + offset
        if (index !in 0 until history.size) return
        val url = history.getItemAtIndex(index)?.url ?: return
        if (allowsNavigation(demo, url) || demo && url == "https://fixture.invalid/") {
            view.goBackOrForward(offset)
        }
    }
    override fun previous() = move(-1)
    override fun next() = move(1)
    override fun reload() {
        if(restoredPending) {resumeRecovered();return}
        if(!demo) {
            val expected=address
            if(!runtime.enqueueReload(expected,
                {if(!isPrivate)BrowserExitDiagnostics.noteReload(context);invalidateDocument(null);retireStandby()},
                {preparePage(expected)},
                { work -> android.os.Handler(android.os.Looper.getMainLooper()).post {work()} }))
                Toast.makeText(context,"Website konnte nicht neu geladen werden.",Toast.LENGTH_SHORT).show()
            return
        }
        if (!revoke()) return
        if (!BuildConfig.DEBUG || !scripts || !view.settings.javaScriptEnabled) return
        editor?.cancelRestore()
        editor?.revoke()
        editor=null
        ready = false
        status = "Original"
        epoch++
        fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        val script = asset("slots.js") + "\n" + asset("routes.js") +
            "\nwindow.router=makeRouter('$id','$epoch');router.mount();"
        val html = asset("demo.html").replace("</html>", "<script>$script</script></html>")
        view.loadDataWithBaseURL("https://fixture.invalid/", html, "text/html", "UTF-8", null)
    }

    private var editor: TrustedPageTranslationBridge? = null
    fun editFixture(group: LocalGroup, values: List<String>): Boolean {
        if (!demo || closed || !ready || busy || !scripts || status!="Original") return false
        val bridge=TrustedPageTranslationBridge(this)
        val edits=values.mapIndexed { i,value -> Literal("n$i",value) }
        if(bridge.review(PagePath.ReviewedFixture,group,edits)!=BridgeState.Review) return false
        val shown=bridge.preview() ?: return false
        if(shown.proposed.map { it.text }!=values || shown.group!=group) return false
        editor=bridge
        return bridge.approve(shown)==BridgeState.Applying
    }
    fun restoreFixture() {
        val edited=editor
        if(edited==null) toggle()
        else if(edited.restore()!=BridgeState.Restoring && status!="Original") status="Fehler · neu laden"
    }

    fun toggle(literary: Boolean = false, group:LocalGroup?=null, values:List<String> = emptyList()) {
        if (!scripts || !view.settings.javaScriptEnabled) return
        if (group!=null && (!group.valid(values) || status!="Original")) return
        if (!demo || !ready || busy || closed) return
        busy = true
        val expected = epoch
        fun poll(left: Int) {
            if (closed || expected != epoch) return
            view.evaluateJavascript("window.result") { value ->
                if (closed || expected != epoch) return@evaluateJavascript
                if (value == "null" && left > 0) {
                    view.postDelayed({ poll(left - 1) }, 50)
                } else {
                    status = when (value) {
                        "\"de\"" -> "Deutsch"
                        "\"original\"" -> "Original"
                        else -> "Fehler · neu laden"
                    }
                    busy = false
                    editor?.observe()
                }
            }
        }
        val operation=if (group==null) "router.toggle($literary)" else {
            val data=org.json.JSONObject().put("version",1).put("tab",id).put("epoch",epoch.toString())
                .put("role",group.wire).put("values",org.json.JSONArray(values))
            val encoded=android.util.Base64.encodeToString(data.toString().toByteArray(),android.util.Base64.NO_WRAP)
            "router.reviewed(JSON.parse(new TextDecoder().decode(Uint8Array.from(atob('$encoded'),c=>c.charCodeAt(0)))))"
        }
        view.evaluateJavascript(
            "window.result=null;$operation.then(x=>window.result=x,()=>window.result='error');void 0"
        ) { poll(60) }
    }

    private fun rendererGone(v:WebView) {
        if(rendererFailed || v!==view)return
        closed=true;rendererFailed=true;discarded=true;failed=true;ready=false;busy=false
        runtime.cancelPendingReload()
        origin="WebView beendet";committedUrl=null
        runCatching {document.close()}
        runCatching {searchHost.rendererGone()}
        // Clear all local OS-autofill pins before detaching the dead renderer.
        runCatching {view.retireRenderer()}
        // The dead renderer cannot be touched even to unregister listeners.
        val oldStandby=standby;val oldArticle=article
        standby=null;article=null;expectedPage=null;preparedEpoch=null
        runCatching {oldStandby?.rendererGone()}
        runCatching {oldArticle?.rendererGone()}
        runCatching {releasePermit()}
        runCatching {editor?.cancelRestore();editor?.revoke()};editor=null
        // A Compose AndroidView still owns an attached view until onRelease.
        // Never destroy it inside the renderer's native callback, while that
        // holder may still issue layout or detach callbacks. Inactive views
        // already detached have no such owner; queue the same final release.
        if(v.parent==null)releaseHostedView(v)
        runCatching {Toast.makeText(context,"WebView wurde beendet. Die App bleibt geöffnet; öffne die Seite erneut.",Toast.LENGTH_LONG).show()}
    }

    private var rendererReleasePosted=false
    fun releaseHostedView(v:WebView) {
        if(v!==view || !rendererFailed || rendererReleasePosted)return
        rendererReleasePosted=true
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {(v.parent as? android.view.ViewGroup)?.removeView(v)}
            runCatching {v.destroy()}
            runCatching {privateProfile?.retire()}
        }
    }

    fun dispose() {
        runtime.cancelPendingReload()
        if (closed) {if(rendererFailed)releaseHostedView(view);return}
        closed = true
        runCatching {searchHost.dispose()}
        runCatching {document.close()}
        runCatching {retireStandby()}
        busy=false
        runCatching {dropArticle()}
        runCatching {editor?.cancelRestore();editor?.revoke()}
        editor=null
        runCatching {if(view.rendererUsable)view.credentials.close()}
        runCatching {if(view.rendererUsable)view.stopLoading()}
        runCatching {(view.parent as? android.view.ViewGroup)?.removeView(view)}
        runCatching {view.destroy()}
        runCatching {privateProfile?.retire()}
    }
}

class MainActivity : ComponentActivity() {
    private val startup = WorkerStartup()
    private var networkReady = false
    private val historyLog=OriginHistory()
    private val chatSession=Session()
    private val restoredStatus = RestoredJobStatus()
    private var statusScreen: (() -> Boolean)? = null
    private var binderStatus: BinderRestoredStatus? = null
    private var binderPage: BinderPageVisit? = null
    private var ownerPageVisible: ((Tab) -> Boolean)? = null

    internal suspend fun receiveReviewedBinderPage(review: ReviewedBinderPage): WorldState {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val grant: WorldGrant = review.grant
        val target = tabs.singleOrNull { tab ->
            ownerPageVisible?.invoke(tab) == true && tab.sheet && tab.pagePrepared &&
                tab.slot === grant.surface && tab.currentArticle(grant.url) &&
                tab.permission == null && tab.planTarget == null
        }
        if (BuildConfig.HARW_OWNER_CERT_SHA256.isEmpty() || binderPage != null ||
            binderStatus != null || target == null || !WorldPolicy.allowed(grant) ||
            !grant.captureAllowed || !grant.shareWithPage || !grant.restoreAllowed ||
            grant.route.destination.route.isBlank() ||
            !ArticleApproval.eligibleUrl(grant.url,grant.origin) ||
            dev.harwbrowse.translation.foregroundLiteralRoute(grant.route.destination.route) ||
            grant.route.destination.route=="https://api.openai.com/v1/responses") {
            review.close()
            return WorldState.Stale
        }
        val visit = BinderPageVisit(this, target, review, grant) {
            ownerPageVisible?.invoke(target) == true && hasWindowFocus() &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        }
        binderPage = visit
        var undo = false
        try {
            visit.watch()
            val state = target.translateRegisteredPage(visit)
            if (state == WorldState.Applied && target.paired === visit) undo = visit.keepUndo()
            if (ownerPageVisible?.invoke(target) == true && state in setOf(WorldState.Unknown, WorldState.Stale)) {
                val notice = if (state == WorldState.Unknown)
                    "Auftrag unbestätigt. Den bestehenden Auftrag über Harw prüfen."
                else "Seitenfreigabe beendet. Für eine neue Verbindung ist eine neue Harw-Freigabe erforderlich."
                android.widget.Toast.makeText(this, notice, android.widget.Toast.LENGTH_LONG).show()
            }
            return state
        } finally {
            if (!undo) visit.revoke()
            if (binderPage === visit) binderPage = null
        }
    }

    internal suspend fun receiveRestoredBinderOffer(offer: RestoredBinderOffer): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val screen = statusScreen
        val handle = runCatching { offer.correlation }.getOrNull()
        if (screen == null || !screen() || binderStatus != null || binderPage != null ||
            restoredStatus.active != null || handle == null) {
            offer.close()
            return false
        }
        lateinit var reader: BinderRestoredStatus
        reader = BinderRestoredStatus(this, offer, handle,
            visible = { statusScreen === screen && screen() },
            release = { if (binderStatus === reader) binderStatus = null })
        binderStatus = reader
        var accepted = false
        try {
            accepted = reader.open() && receiveRestoredStatus(reader)
            return accepted
        } finally {
            if (!accepted) reader.close()
        }
    }

    // Only an authenticated, restored registration can reach this native handoff.
    // No launch extra, URL, saved instance state or WebView message is accepted.
    // Takes ownership, including on rejection.
    internal fun receiveRestoredStatus(reader: RestoredStatusReader): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val screen = statusScreen
        return restoredStatus.attach(reader) {
            screen != null && screen === statusScreen && screen() &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                hasWindowFocus() && !isFinishing && !isDestroyed
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            binderPage?.revoke()
            binderStatus?.close()
            restoredStatus.detach()
        } else {
            window.decorView.post {
                if(hasWindowFocus()) tabs.firstOrNull {ownerPageVisible?.invoke(it)==true}
                    ?.refreshCredentialDefaults()
            }
        }
    }

    private var presentChat:((EnrolledChat)->Boolean)?=null

    // Native foreground handoff only. Never create a route from launch extras.
    internal fun receiveEnrolledChat(route:EnrolledChat):Boolean {
        check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
        if(!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
            !hasWindowFocus() || isFinishing || isDestroyed) return false
        return presentChat?.invoke(route)==true
    }
    private val tabs = mutableStateListOf<Tab>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,false)
        androidFullscreen(window,getSharedPreferences("browser-options",MODE_PRIVATE).getBoolean(START_IMMERSIVE,true))
        networkReady = startup.start() == WorkerStartup.Status.INSTALLED
        PrivateProfileLease.cleanupCold()
        NormalCookiePersistence.restorePolicy(this)
        tabs.add(Tab(this, false, networkReady,getSharedPreferences("browser-options",MODE_PRIVATE).getBoolean("scripts",true),historyLog))
        setContent {
            val scheme = darkColorScheme(
                surface = Color(0xFF0E0D11), onSurface = Color(0xFFFFF5F9),
                surfaceContainer = Color(0xFF19161E), surfaceContainerLow = Color(0xFF151218),
                onSurfaceVariant = Color(0xFFC6B7C5), outlineVariant = Color(0xFF463746),
                primaryContainer = Color(0xFF421E36), tertiaryContainer = Color(0xFF172D25),
                onTertiaryContainer = Color(0xFFC4F0E0),
                primary = Color(0xFFFF80C2), onPrimary = Color(0xFF2B0920)
            )
            MaterialTheme(colorScheme = scheme, shapes = Shapes(
                extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                small = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                medium = androidx.compose.foundation.shape.RoundedCornerShape(22.dp))) {
                Surface(Modifier.fillMaxSize()) { Browser() }
            }
        }
    }

    @Composable private fun Browser() {
        var tab by remember { mutableStateOf(tabs.first()) }
        val storage=remember { dev.harwbrowse.tabs.TabLedgerPersistence(applicationContext) }
        var ledger by remember { mutableStateOf(TabLedger()) }
        var grouping by remember {mutableStateOf(OverviewGrouping.Flat)}
        DisposableEffect(storage) {
            onDispose {
                ledger.cancelWake()
                CoroutineScope(Dispatchers.Main.immediate).launch { storage.release() }
            }
        }
        val engines=remember { mutableMapOf<String,TabLedger.Id>() }
        val dispatch = remember { NavigationDispatch() }
        DisposableEffect(tab,tab.slot) { onDispose { dispatch.invalidate() } }
        val options=remember { getSharedPreferences("browser-options",MODE_PRIVATE) }
        var scripts by remember { mutableStateOf(options.getBoolean("scripts",true)) }
        var selectionCounter by remember { mutableStateOf(0L) }
        var manualOrder by remember { mutableStateOf(emptyList<String>()) }
        var restoredOrder by remember {mutableStateOf(emptyList<TabLedger.Id>())}
        var sort by remember { mutableStateOf(TabSort.Newest) }
        var overviewEdited by remember { mutableStateOf(false) }
        fun closeTab(item:Tab) {
            if (item.busy || tabs.size<=1 || !tabs.remove(item)) return
            dispatch.invalidate()
            item.revoke()
            manualOrder=manualOrder.filterNot { it==item.id }
            if (item===tab) tab=tabs.last()
            window.decorView.post { item.dispose() }
        }
        fun createBrowserTab(demo:Boolean,allowScripts:Boolean,privateMode:Boolean):Tab? {
            val lease=if(privateMode) PrivateProfileLease.create() ?: return null else null
            return try {
                Tab(this,demo,networkReady,allowScripts,if(privateMode)OriginHistory() else historyLog,lease)
            } catch (_:RuntimeException) {
                lease?.retire()
                null
            }
        }
        fun open(demo:Boolean,disableScripts:Boolean=false,privateMode:Boolean=tab.isPrivate):Boolean {
            if(tabs.size>=8 || tab.busy || demo && (!BuildConfig.DEBUG || !scripts || privateMode)) return false
            val next=createBrowserTab(demo,scripts && !disableScripts,privateMode) ?: run {
                Toast.makeText(this,"Getrenntes Profil konnte nicht eingerichtet werden.",Toast.LENGTH_LONG).show()
                return false
            }
            dispatch.invalidate()
            tab.suspendUi()
            tab=next
            selectionCounter++
            tab.selected=selectionCounter
            tabs.add(tab)
            if(demo)tab.reload()
            return true
        }
        var normalMode by remember { mutableStateOf(ChatView.Web) }
        // Read the active profile even on implicit tab changes (close/discard).
        // A post-composition effect would expose the old panel for one frame.
        val mode by remember { derivedStateOf { normalMode.forProfile(tab.isPrivate) } }
        var chatOpen by remember {mutableStateOf(false)}
        val chat = mode == ChatView.Full
        val prefs = remember { getSharedPreferences("translation-preview", MODE_PRIVATE) }
        var profile by remember { mutableStateOf(readProfile(prefs)) }
        var settings by remember { mutableStateOf(false) }
        val webData=remember { WebData(context=this@MainActivity) }
        val session=chatSession
        val defaults=remember(options) {DirectDefaults(options)}
        val siteAuto=remember {SiteAutoTranslation(restorationPending=true)}
        LaunchedEffect(siteAuto) {
            val vault=SiteTranslationPreferenceCodec.vault
            val restored=withContext(Dispatchers.IO){vault.read(applicationContext)}
            if(siteAuto.restorePreferences(restored)) {
                var saved=restored
                snapshotFlow {siteAuto.preferenceSnapshot()}.collect {next ->
                    if(next!=null&&next!=saved) {
                        val ok=withContext(Dispatchers.IO){vault.save(applicationContext,next)}
                        siteAuto.noteStorageResult(ok)
                        if(ok)saved=next
                    }
                }
            }
        }
        // This free local open-source distribution uses its own registrations.
        // No sign-in or network request is started until the user chooses Connect.
        val plan=remember {ChatGptProvider.eligibleLocalApp(applicationContext)}
        val external=remember {externalBrowser()}
        val account=rememberChatGptAccount(lifecycle,plan,options,external)
        var immersive by remember {mutableStateOf(options.getBoolean(START_IMMERSIVE,true))}
        var finding by remember(tab,tab.slot) { mutableStateOf(false) }
        val scope=rememberCoroutineScope()
        var grouped by remember {mutableStateOf(prefs.getBoolean("grouped",true))}
        val historyStore=remember {OriginHistoryPersistence(historyLog,
            read={withContext(Dispatchers.IO){OriginHistoryCodec.vault.read(applicationContext)}},
            legacy={withContext(Dispatchers.IO){Favorites.history.read(applicationContext)}},
            save={rows->withContext(Dispatchers.IO){OriginHistoryCodec.vault.save(applicationContext,rows)}},
            erase={withContext(Dispatchers.IO){Favorites.history.delete(applicationContext)&&OriginHistoryCodec.vault.delete(applicationContext)}},
            clearPending={prefs.getBoolean("origin-history-clear-pending",false)},
            markClearPending={pending->prefs.edit().putBoolean("origin-history-clear-pending",pending).commit()},
            recordingPaused={prefs.getBoolean("origin-history-recording-paused",false)},
            writeRecordingPaused={paused->prefs.edit().putBoolean("origin-history-recording-paused",paused).commit()})}
        LaunchedEffect(historyStore){
            historyStore.initialize()
            snapshotFlow{historyLog.snapshot() to historyStore.clearRequest}.collect{(snapshot,request)->
                historyStore.persist(snapshot,request)
            }
        }
        val recoveryStore=remember {ActiveSessionPersistence.device(applicationContext)}
        var restoreEnabled by remember {mutableStateOf(true)}
        var restoreReady by remember {mutableStateOf(false)}
        var restoreDeferred by remember {mutableStateOf(false)}
        var restoreRetry by remember {mutableStateOf(0)}
        var pendingReload by remember {mutableStateOf<Tab?>(null)}
        val favoriteStore=remember {PersistentFavorites(
            read={withContext(Dispatchers.IO){Favorites.saved.read(applicationContext)}},
            save={rows->withContext(Dispatchers.IO){Favorites.saved.save(applicationContext,rows)}})}
        val favorites=favoriteStore.entries
        LaunchedEffect(favoriteStore) {favoriteStore.load()}
        fun changeFavorite(action:suspend ()->Boolean) {
            scope.launch {if(!action())Toast.makeText(this@MainActivity,"Favorit konnte nicht gespeichert werden.",Toast.LENGTH_SHORT).show()}
        }
        var confirmFavoritesClear by remember {mutableStateOf(false)}
        if(confirmFavoritesClear) AlertDialog(onDismissRequest={confirmFavoritesClear=false},
            title={Text("Alle Favoriten entfernen?")},
            confirmButton={TextButton({confirmFavoritesClear=false;if(!tab.isPrivate)changeFavorite{favoriteStore.clear()}}){Text("Entfernen")}},
            dismissButton={TextButton({confirmFavoritesClear=false}){Text("Abbrechen")}})
        LaunchedEffect(session) {
            val loaded=withContext(Dispatchers.IO){ChatHistoryCodec.vault.read(applicationContext)}?.let(ChatHistoryCodec::decode)
            if(loaded==null || !session.restoreHistory(loaded)) {
                session.historyNotice="Lokaler Verlauf nicht verfügbar; vorhandene Daten bleiben unverändert."
                return@LaunchedEffect
            }
            var saved=loaded
            snapshotFlow {session.historySnapshot()}.collect {snapshot->
                if(snapshot!=saved) {
                    val payload=runCatching{ChatHistoryCodec.encode(snapshot)}.getOrNull()
                    if(payload!=null && withContext(Dispatchers.IO){ChatHistoryCodec.vault.save(applicationContext,payload)}) {
                        saved=snapshot;session.historyNotice=""
                    } else session.historyNotice="Verlauf konnte nicht gespeichert werden."
                }
            }
        }
        var sleepers by remember {mutableStateOf(emptyList<TabLedger.Row>())}
        val renderedSleepers=sleepers
        val sleeping=renderedSleepers.map {it.layout}
        fun refreshSleeping() {
            sleepers=ledger.snapshot(TabLedger.GroupBy.NONE,TabLedger.Sort.MANUAL).groups
                .map {it.representative}.filter {it.state==TabLedger.State.SLEEPING}
        }
        var dock by remember {mutableStateOf(Dock.Expanded)}
        var page by remember {mutableStateOf("")}
        val stack=remember {mutableStateListOf<String>()}
        var filter by remember {mutableStateOf("")}
        var confirmClear by remember {mutableStateOf(false)}
        var dataOpen by remember {mutableStateOf(false)}
        var siteVisit by remember {mutableStateOf<Pair<Tab,EngineSlot>?>(null)}
        val home=!tab.demo && tab.address.isEmpty()
        // Observe the actual committed navigation/isolated channel. No page
        // fetching, no background tab processing, no retry after a dismissal.
        LaunchedEffect(tab,tab.slot,tab.ready,tab.pagePrepared,tab.origin,defaults.target,
            siteAuto.offer(tab.origin,defaults.target),defaults.useHarwProvider,chat,page,settings,dataOpen,finding,dock) {
            if(defaults.useHarwProvider && siteAuto.offer(tab.origin,defaults.target) && !home && !chat &&
                page.isEmpty()&&!settings&&!dataOpen&&!finding&&dock in setOf(Dock.Idle,Dock.Expanded)&&hasWindowFocus()) {
                if(tab.requestAutoTranslation()&&!siteAuto.wants(tab.origin,defaults.target))siteAuto.noteReviewOffered(tab.origin)
            }
        }
        LaunchedEffect(tab,tab.slot,tab.ready,tab.sheet,tab.article,tab.busy,mode,page,settings,dataOpen,finding) {
            if(!home)tab.refreshCredentialDefaults(mode in setOf(ChatView.Web,ChatView.Bubble)&&
                page.isEmpty()&&!settings&&!dataOpen&&!finding)
        }
        val rows=tabs.mapIndexed { i,item ->
            TabRow(item.id,item.origin,if(item.isPrivate)"Privat · "+item.title.ifBlank{"Tab ${i+1}"} else item.title,i,item.selected,item.visits,item.pinned,item.category,item.topic,item.workLabel,item.isPrivate)
        }
        val normalRows=rows.filterNot{it.privateScope}
        val record=historyLog.enabled
        val selectedTab=tab.id
        fun activeSnapshot()=ActiveSessionCodec.capture(restoreEnabled,tabs.map {item->
            if(item.isPrivate||item.demo)RecoverySource("",item.isPrivate,item.demo,false)
            else RecoverySource(item.address,false,false,item.scripts,item.pinned,item.category,item.topic,item.workLabel,item.id)
        },tabs.indexOf(tab),manualOrder,sort,grouping)
        SideEffect {
            ledger.recordSelections(record)
            for(key in engines.keys.toList()) if(normalRows.none {it.id==key}) engines.remove(key)?.let {ledger.close(it)}
            normalRows.forEach { row ->
                val layout=DormantTab(row.origin,row.pinned,row.category,row.topic,row.workLabel)
                val id=engines.getOrPut(row.id) { ledger.open(layout,select=false) }
                ledger.update(id,layout)
            }
            engines[selectedTab]?.let {ledger.activate(it)}
            val stats=ledger.snapshot(TabLedger.GroupBy.NONE).groups.associate {it.representative.id to it.representative.visits}
            tabs.forEach {item -> item.visits=engines[item.id]?.let { stats[it] } ?: 0L}
        }
        var frequentVisible by remember {mutableStateOf(prefs.getBoolean("frequent",true))}
        val tabById=tabs.associateBy {it.id}
        val groups=homeGroups(normalRows,tab.id,manualOrder,record && frequentVisible).map { (label, members) ->
            label to members.mapNotNull {tabById[it.id]}
        }
        val frequent=if(historyLog.enabled && frequentVisible) historyLog.frequent() else emptyList()
        fun dismiss() {dock=if(mode==ChatView.Full) Dock.Idle else if(!tab.demo && tab.address.isEmpty()) Dock.Expanded else Dock.Idle}
        fun leavePage() {
            page=popAllowedSetting(stack,tab.isPrivate)
        }
        fun show(name:String) {
            if(!settingAllowed(name,tab.isPrivate)) {
                Toast.makeText(this@MainActivity,"Wechsle dafür in einen normalen Tab.",Toast.LENGTH_SHORT).show()
                dismiss()
                return
            }
            if(page.isNotEmpty() && page!=name) stack.add(page)
            page=name
            dismiss()
        }
        fun activate(item:Tab) {
            if(item !in tabs || tab.busy) return
            dispatch.invalidate()
            if(item!==tab) {
                tab.suspendUi()
                dataOpen=false;confirmClear=false;confirmFavoritesClear=false
                siteVisit=null
            }
            selectionCounter++
            item.selected=selectionCounter
            tab=item
            if(item.restoredPending)item.resumeRecovered()
            page=""
            stack.clear()
            normalMode=if(mode==ChatView.Full) ChatView.Bubble else mode
            dock=if(!item.demo && item.address.isEmpty()) Dock.Expanded else Dock.Idle
        }
        // Hydrate only after a verified read. Never replace a tab the user
        // started while the encrypted vault was opening. Restored unselected
        // tabs are lazy placeholders; only the selected tab performs a GET.
        LaunchedEffect(recoveryStore) {
            val loaded = recoveryStore.load() ?: return@LaunchedEffect
            restoreEnabled = loaded.enabled

            fun mayReplace(initial: Tab): Boolean =
                tabs.size == 1 && tabs.first() === initial && initial.address.isEmpty() &&
                    !initial.isPrivate && !initial.demo && page.isEmpty() &&
                    mode == ChatView.Web && dock != Dock.Address

            snapshotFlow {
                val initial = tab
                Triple(initial, tabs.size, mayReplace(initial)) to restoreRetry
            }.collect { (request, _) ->
                val (initial, count, replace) = request
                if (restoreReady || tab !== initial || tabs.size != count || mayReplace(initial) != replace)
                    return@collect
                var resumed: Tab? = null
                var replaced: Tab? = null
                val result = recoveryStore.retryRestoration(
                    capacity = if (replace) 8 else 8 - count,
                    create = { row -> createBrowserTab(false, row.scripts && scripts, false) },
                    prepare = { item, row ->
                        try { item.prepareRecovered(row) } catch (_: RuntimeException) { false }
                    },
                    dispose = { item -> item.dispose() },
                    install = install@{ snapshot, candidates ->
                        if (tab !== initial || tabs.size != count || mayReplace(initial) != replace)
                            return@install false
                        val restoredOrder = if (overviewEdited) null else snapshot.restoredOrder(candidates.map { it.id })
                        val selected = if (replace) candidates[snapshot.selected] else null
                        if (selected != null) {
                            dispatch.invalidate()
                            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                tabs.clear()
                                tabs.addAll(candidates)
                                tab = selected
                                selected.selected = ++selectionCounter
                                dock = if (selected.address.isEmpty()) Dock.Expanded else Dock.Idle
                            }
                            replaced = initial
                            resumed = selected
                        } else {
                            tabs.addAll(candidates)
                        }
                        if (restoredOrder != null) {
                            manualOrder = restoredOrder
                            sort = snapshot.sort
                            grouping = snapshot.grouping
                        }
                        true
                    }
                )
                restoreDeferred = result == ActiveSessionPersistence.RestoreResult.Deferred
                if (result == ActiveSessionPersistence.RestoreResult.Ready) {
                    restoreReady = true
                    replaced?.let { old -> window.decorView.post { old.dispose() } }
                    resumed?.let { selected ->
                        if (selected.restoredPending && networkReady) selected.resumeRecovered()
                    }
                }
            }
        }
        LaunchedEffect(recoveryStore, restoreReady) {
            if (!restoreReady) return@LaunchedEffect
            snapshotFlow { activeSnapshot() }.collect { snapshot ->
                if (snapshot == activeSnapshot()) recoveryStore.save(snapshot)
            }
        }
        fun visit(value:String,newTab:Boolean=false,manualReview:Boolean=false):Boolean {
            val ticket = dispatch.begin(tab.slot)
            val result = dispatch.submit(ticket,tab.takeIf { it in tabs && !it.discarded }?.slot,
                value,networkReady,tab.busy,newTab || tab.demo,tabs.size) { url, fresh ->
                if (!fresh) tab.tryNavigate(url)
                else {
                    val next = createBrowserTab(false,scripts,tab.isPrivate) ?: return@submit false
                    if (!next.tryNavigate(url,manualReview)) { next.dispose(); false }
                    else {
                        tab.suspendUi()
                        tabs.add(next)
                        next.selected=++selectionCounter
                        tab=next
                        true
                    }
                }
            }
            if (result is NavigationResult.Refused) {
                Toast.makeText(this,result.message,Toast.LENGTH_LONG).show()
                return false
            }
            if(mode==ChatView.Full) normalMode=ChatView.Bubble
            page=""
            stack.clear()
            dock=Dock.Idle
            return true
        }
        fun restore(i:Int) {
            val row=renderedSleepers.getOrNull(i) ?: return
            val owner=ledger
            val source=tab
            val start=source.slot
            if(!hasWindowFocus() || source.discarded || source !in tabs) return
            val wake=owner.beginWake(row.id) ?: return
            val item=row.layout
            val ticket=dispatch.begin(start)
            var candidate:Tab?=null
            try {
                val result=dispatch.submit(ticket,tab.slot,item.origin,networkReady,tab.busy,true,tabs.size) {url,_->
                    if(wake.origin!=url || url!=directOrigin(url) || ledger!==owner || !hasWindowFocus()) return@submit false
                    // Layout persistence does not confer script permission.
                    val next=try {Tab(this,false,networkReady,false,historyLog)} catch(_:RuntimeException){return@submit false}
                    candidate=next
                    if(!next.tryNavigate(url) || next.discarded || tab!==source || source.slot!=start ||
                        source.discarded || source.busy || !networkReady || !hasWindowFocus() ||
                        ledger!==owner || tabs.size>=8 || !owner.finishWake(wake,true)) return@submit false
                    next.pinned=item.pinned
                    next.category=item.category
                    next.topic=item.topic
                    next.workLabel=item.workLabel
                    engines[next.id]=row.id
                    if(row.id in restoredOrder) manualOrder=awakenedOrder(restoredOrder,engines)
                    source.suspendUi()
                    tabs.add(next)
                    candidate=null
                    next.selected=++selectionCounter
                    tab=next
                    page=""
                    stack.clear()
                    if(chat) normalMode=ChatView.Bubble
                    dock=Dock.Idle
                    refreshSleeping()
                    true
                }
                if(result is NavigationResult.Refused) Toast.makeText(this,result.message,Toast.LENGTH_LONG).show()
            } finally {
                owner.finishWake(wake,false)
                candidate?.dispose()
            }
        }
        fun adopt(restored:TabLedger,saving:Boolean):Boolean {
            val approved=if(saving) tabGroups(normalRows,false,false,"",sort,manualOrder).map {it.second.single()}
                .filter {it.origin.length<=512 && it.origin==directOrigin(it.origin)}.sortedByDescending {it.pinned}
                .map {engines[it.id] ?: return false} else null
            val by=when(grouping) {
                OverviewGrouping.Site->TabLedger.GroupBy.ORIGIN
                OverviewGrouping.Topic->TabLedger.GroupBy.TOPIC
                OverviewGrouping.Category->TabLedger.GroupBy.CATEGORY
                OverviewGrouping.Work->TabLedger.GroupBy.WORK
                OverviewGrouping.Flat->TabLedger.GroupBy.NONE
            }
            val order=if(manualOrder.isNotEmpty()) TabLedger.Sort.MANUAL else when(sort) {
                TabSort.Recent->TabLedger.Sort.RECENT
                TabSort.Frequent->TabLedger.Sort.FREQUENT
                else->TabLedger.Sort.MANUAL
            }
            if(!restored.adopt(ledger,approved,by,order)) return false
            ledger=restored
            if(!saving) {
                overviewEdited=true
                val layout=restored.snapshot()
                grouping=when(layout.grouping) {
                    TabLedger.GroupBy.ORIGIN,TabLedger.GroupBy.HOST->OverviewGrouping.Site
                    TabLedger.GroupBy.TOPIC->OverviewGrouping.Topic
                    TabLedger.GroupBy.WORK->OverviewGrouping.Work
                    TabLedger.GroupBy.CATEGORY->OverviewGrouping.Category
                    TabLedger.GroupBy.NONE->OverviewGrouping.Flat
                }
                // The checkpoint stores sleeping IDs, not the old Android engine names.
                // Rebuild order as each of those exact IDs is explicitly reopened.
                manualOrder=emptyList()
                restoredOrder=if(layout.sort==TabLedger.Sort.MANUAL)
                    restored.snapshot(TabLedger.GroupBy.NONE,TabLedger.Sort.MANUAL).groups
                        .map {it.representative}.filter {it.state==TabLedger.State.SLEEPING}.map {it.id}
                    else emptyList()
                sort=when(layout.sort) {
                    TabLedger.Sort.RECENT->TabSort.Recent
                    TabLedger.Sort.FREQUENT->TabSort.Frequent
                    TabLedger.Sort.MANUAL->TabSort.Newest
                }
            }
            refreshSleeping()
            return true
        }
        fun action(name:String) {
            if (name in listOf("back","forward","reload")) dispatch.invalidate()
            when(name) {
                "idle","dismiss" -> dismiss()
                "expand" -> dock=Dock.Expanded
                "address" -> dock=Dock.Address
                "siteInfo" -> {
                    val current=tab
                    val expected=current.slot
                    if(current.sitePrivacy(expected)!=null) {
                        siteVisit=current to expected
                        show("siteInfo")
                    } else if(dock==Dock.Address) dock=Dock.Expanded
                }
                "back" -> {if(tab.back)tab.previous();dismiss()}
                "forward" -> {if(tab.forward)tab.next();dismiss()}
                "new","home" -> {
                    if(tabs.size<8 && !tab.busy) {open(false);if(chat)normalMode=ChatView.Bubble;dock=Dock.Expanded}
                    else {filter=""; show("manage")}
                }
                "newPrivate" -> {
                    if(open(false,privateMode=true)) {
                        page=""
                        stack.clear()
                        normalMode=ChatView.Web
                        dock=Dock.Expanded
                    }
                }
                "tabs" -> dock=if(dock==Dock.Tabs) Dock.Expanded else Dock.Tabs
                "quick" -> dock=if(dock==Dock.Quick) Dock.Expanded else Dock.Quick
                "find" -> {stack.clear();page="";dismiss();finding=true}
                "translate","paragraph" -> {
                    dismiss()
                    if(tab.isPrivate) Toast.makeText(this,"KI-Zugriff ist im privaten Profil deaktiviert.",Toast.LENGTH_SHORT).show()
                    else if(home || chat || tab.demo) Toast.makeText(this,"Öffne zuerst eine Website.",Toast.LENGTH_SHORT).show()
                    else if(!tab.ready || directOrigin(tab.address)!=tab.origin)
                        Toast.makeText(this,"Die Seite ist noch nicht bereit.",Toast.LENGTH_SHORT).show()
                    else {
                        finding=false
                        if(tab.view.credentials.active==null || tab.revoke()) tab.sheet=true
                    }
                }
                "autofill" -> { dismiss(); tab.credentialStatus(SiteCredential.AUTOFILL) }
                "passkey" -> { dismiss(); tab.credentialStatus(SiteCredential.PASSKEY) }
                "credentialSettings" -> show("login")
                "openAndroidCredentialSettings" -> {
                    if(!openAndroidCredentialSettings(this))
                        Toast.makeText(this,"Öffne in Android die Einstellungen für Passwörter, Passkeys und Autofill.",Toast.LENGTH_LONG).show()
                }
                "revoke" -> { dismiss(); tab.revoke() }
                "more" -> dock=if(dock==Dock.More) Dock.Expanded else Dock.More
                "manage" -> {filter="";show("manage")}
                "closeChat" -> {session.invalidateDirect();chatOpen=false;normalMode=ChatView.Web;session.pane="";dock=if(home)Dock.Expanded else Dock.Idle}
                "chat" -> {
                    if(tab.isPrivate) Toast.makeText(this,"Der Chat gehört zum normalen Profil. Wechsle zuerst in einen normalen Tab.",Toast.LENGTH_SHORT).show()
                    else {chatOpen=true;normalMode=ChatView.Full;page="";stack.clear();dock=Dock.Idle}
                }
                "reload" -> {
                    val current=tab
                    val selectedSlot=current.slot
                    val selectedAddress=current.address
                    dismiss()
                    fun performReload() {
                        if(tab!==current || current.slot!==selectedSlot || current.address!=selectedAddress || current !in tabs)return
                        if(current.rendererFailed) {
                            val replacement=createBrowserTab(false,current.scripts,current.isPrivate)
                            val index=tabs.indexOf(current)
                            if(replacement!=null && index>=0 && replacement.tryNavigate(current.address)) {
                                replacement.pinned=current.pinned;replacement.category=current.category
                                replacement.topic=current.topic;replacement.workLabel=current.workLabel
                                replacement.selected=current.selected
                                tabs[index]=replacement;tab=replacement
                                manualOrder=manualOrder.map {if(it==current.id) replacement.id else it}
                                window.decorView.post{current.dispose()}
                            } else {
                                replacement?.dispose()
                                Toast.makeText(this,"Website konnte nicht neu geöffnet werden.",Toast.LENGTH_SHORT).show()
                            }
                        }else if(!current.busy)current.reload()
                    }
                    if(current.isPrivate||current.demo)performReload()
                    else if(pendingReload==null) {
                        pendingReload=current
                        scope.launch {
                            try {
                                if(restoreReady && restoreEnabled && !recoveryStore.save(activeSnapshot()))
                                    Toast.makeText(this@MainActivity,"Tab-Sicherung nicht bestätigt.",Toast.LENGTH_SHORT).show()
                                historyStore.persist(historyLog.snapshot(),historyStore.clearRequest)
                                performReload()
                            }finally{if(pendingReload===current)pendingReload=null}
                        }
                    }
                }
                "close" -> {closeTab(tab);dock=Dock.Expanded}
                "star" -> {
                    val url=tab.origin
                    if(!tab.isPrivate && directOrigin(url)==url) changeFavorite{favoriteStore.toggle(url)}
                    dismiss()
                }
                else -> show(name)
            }
        }
        val discarded = tabs.filter { it.discarded && !it.rendererFailed }
        LaunchedEffect(discarded) {
            discarded.forEach { item ->
                if(tabs.remove(item)) {
                    dispatch.invalidate()
                    if(tabs.isEmpty()) tabs.add(Tab(this@MainActivity,false,networkReady,scripts,historyLog))
                    if(tab===item) tab=tabs.last()
                    manualOrder=manualOrder-item.id
                    item.dispose()
                }
            }
        }
        if(confirmClear) AlertDialog(onDismissRequest={confirmClear=false},
            title={Text("Gespeicherten Browser-Verlauf löschen?")},
            text={Text("Die Adressen und Aufrufzahlen auf diesem Gerät werden gelöscht. Die Aufnahme endet. Favoriten und Chatverläufe bleiben erhalten.")},
            confirmButton={TextButton({if(!tab.isPrivate){historyStore.requestClear();ledger.clearHistory();tabs.filterNot{it.isPrivate}.forEach {it.visits=0L;it.selected=0L};selectionCounter=0};confirmClear=false}) {Text("Löschen")}},
            dismissButton={TextButton({confirmClear=false}) {Text("Abbrechen")}})
        LaunchedEffect(tab.rendererFailed) {
            if(tab.rendererFailed) {dataOpen=false;settings=false;finding=false;dismiss()}
        }
        DisposableEffect(session) {
            ownerPageVisible = { candidate ->
                tab === candidate && mode != ChatView.Full && page.isEmpty() &&
                    !settings && !dataOpen && !confirmClear
            }
            presentChat={ route ->
                if(tab.isPrivate || tab.sheet || dataOpen || settings || page.isNotEmpty() ||
                    !session.openEnrolled(route)) false
                else { action("chat"); true }
            }
            onDispose {
                ownerPageVisible=null
                binderPage?.revoke()
                presentChat=null
                session.detachEnrolled()
            }
        }
        if(BuildConfig.DEBUG && settings) ModelDialog(profile,false,{ selected ->
            profile=selected
            profile.save(prefs)
            settings=false
        },{settings=false})
        BackHandler(dataOpen || page.isNotEmpty() || mode!=ChatView.Web || dock!=Dock.Idle && !(home && dock==Dock.Expanded) || tab.busy || tab.back) {
            when {
                dataOpen -> dataOpen=false
                page.isNotEmpty() -> leavePage()
                dock in listOf(Dock.Tabs,Dock.Address,Dock.Quick,Dock.More) -> dismiss()
                mode==ChatView.Full && session.pane!="" -> session.pane=""
                mode==ChatView.Full -> { normalMode=ChatView.Bubble;dismiss() }
                mode==ChatView.Panel && session.pane!="" -> session.pane=""
                mode==ChatView.Panel -> normalMode=ChatView.Bubble
                !home && (dock==Dock.Expanded || dock==Dock.Hidden) -> dock=Dock.Idle
                mode==ChatView.Bubble -> normalMode=ChatView.Web
                !tab.busy -> {dispatch.invalidate();tab.previous()}
            }
        }
        val screenInsets=browserContentInsets(WindowInsets.safeDrawing,WindowInsets.displayCutout)
        Box(Modifier.fillMaxSize().windowInsetsPadding(screenInsets).imePadding()) {
            if(dataOpen) {
                val scopedData=if(tab.isPrivate)tab.privateData else webData
                if(!tab.rendererFailed && scopedData!=null)
                    key(tab.id,scopedData) {WebDataScreen(scopedData){dataOpen=false}}
                else ScreenPage("WebView-Daten",{dataOpen=false}) {Text("Das aktuelle Profil ist nicht mehr verfügbar.")}
            } else when(page) {
                "settings" -> SettingsHome({ route -> when(route) {
                    "storage" -> dataOpen=true
                    "find" -> if(!home && !chat && tab.ready) action("find") else
                        Toast.makeText(this@MainActivity,"Öffne zuerst eine Website.",Toast.LENGTH_SHORT).show()
                    else -> show(route)
                } },::leavePage,privateMode=tab.isPrivate)
                "manage" -> TabOverview(tabs,rows,tab,manualOrder,sort,filter,
                    {overviewEdited=true;restoredOrder=emptyList();manualOrder=it},
                    {overviewEdited=true;restoredOrder=emptyList();sort=it},::activate,::closeTab,
                    { item ->
                        if(item in tabs && !item.isPrivate && !item.busy && sleeping.size<32 && directOrigin(item.origin)==item.origin) {
                            val id=engines[item.id]
                            if(tabs.size==1) open(false)
                            if(id!=null && tabs.size>1 && ledger.sleep(id)) {
                                engines.remove(item.id)
                                closeTab(item)
                                refreshSleeping()
                            }
                        }
                    },if(tab.isPrivate)emptyList() else sleeping,::restore,{i->renderedSleepers.getOrNull(i)?.let {
                        ledger.close(it.id)
                        refreshSleeping()
                    }},chatOpen&&!tab.isPrivate,chat,::action,::leavePage,grouping,{overviewEdited=true;grouping=it})
                "fixture" -> if(BuildConfig.DEBUG) ScreenPage("Lokales Beispiel",::leavePage) {
                    if(tab.demo && tab.status=="Original" && tab.ready && !tab.busy) {
                        LocalEditor(applicationContext) {group,values ->
                            if(tab.editFixture(group,values)) leavePage()
                            else Toast.makeText(this@MainActivity,"Gruppe nicht mehr aktuell",Toast.LENGTH_SHORT).show()
                        }
                    } else if(tab.demo && tab.status=="Deutsch") {
                        MenuRow("back","Original anzeigen",!tab.busy) {tab.restoreFixture();leavePage()}
                    } else Text(tab.status)
                }
                "" -> {
                    val modal=dock in listOf(Dock.Quick,Dock.More,Dock.Tabs,Dock.Address)
                    val density=LocalDensity.current
                    var dockPx by remember {mutableStateOf(0)}
                    val expanded=!chat && dock!=Dock.Hidden && dock!=Dock.Idle
                    val occupancy=if(chat || dock==Dock.Hidden) 0.dp else with(density){dockPx.toDp()}
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val viewportWidth=maxWidth
                        val viewportHeight=maxHeight
                        Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().weight(1f).padding(bottom=if(home && !chat)occupancy else 0.dp)) {
                            if(!chat) {
                                if(home && tab.isPrivate) PrivateStart()
                                else if(home) BrowserHome(favorites,groups,frequent,{visit(it)},
                                    {filter=it;show("manage")},{action("manage")},{show("favorites")},
                                    recent=if(historyLog.enabled && frequentVisible) historyLog.entries.toList() else emptyList(),
                                    history={show("history")},settings={show("settings")},activate=::activate)
                                else if(tab.rendererFailed) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                    Column(Modifier.padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,
                                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                        Text("Website wurde beendet",style=MaterialTheme.typography.titleLarge)
                                        Text("Deine Tabs bleiben erhalten. Öffne diese Website mit einer neuen Verbindung.")
                                        Button({action("reload")}) {Text("Website neu öffnen")}
                                    }
                                }
                                else if(tab.restoredPending) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                    Column(Modifier.padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,
                                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                        Text("Tab wiederhergestellt",style=MaterialTheme.typography.titleLarge)
                                        Text("Die sichere Adresse wurde verschlüsselt gesichert. Die Website wird erst beim Öffnen geladen.")
                                        Button({tab.resumeRecovered()},enabled=networkReady){Text("Website öffnen")}
                                    }
                                }
                                else if(!tab.discarded) key(tab.id) {
                                    val current=tab
                                    AndroidView(factory={current.view},modifier=Modifier.fillMaxSize(),onReset=null,
                                        onRelease={current.releaseHostedView(it)})
                                    DisposableEffect(current) {
                                        val view=current.view
                                        val threshold=4*view.resources.displayMetrics.density
                                        var anchor=view.scrollY
                                        view.setOnScrollChangeListener { _,_,y,_,_ ->
                                            current.viewportChanged()
                                            if(current===tab && dock in listOf(Dock.Idle,Dock.Expanded,Dock.Hidden)) {
                                                if(y-anchor>threshold) {dock=Dock.Hidden;anchor=y}
                                                else if(anchor-y>threshold || (y==0 && anchor>0)) {dock=Dock.Idle;anchor=y}
                                            }
                                        }
                                        var touchStart=0
                                        var dragged=false
                                        var initialY=0f
                                        view.setOnTouchListener { _,event ->
                                            when(event.actionMasked) {
                                                android.view.MotionEvent.ACTION_DOWN -> {
                                                    touchStart=view.scrollY
                                                    initialY=event.y
                                                    dragged=false
                                                    if(dock==Dock.Expanded) dock=Dock.Idle
                                                }
                                                android.view.MotionEvent.ACTION_MOVE ->
                                                    if(initialY-event.y>threshold) dragged=true
                                                android.view.MotionEvent.ACTION_UP -> {
                                                    if(current===tab && dragged && view.scrollY-touchStart>threshold)
                                                        current.scrolledByUser()
                                                    dragged=false
                                                }
                                                android.view.MotionEvent.ACTION_CANCEL -> dragged=false
                                            }
                                            false
                                        }
                                        onDispose {
                                            if(!current.discarded) {
                                                current.suspendUi()
                                                view.setOnScrollChangeListener(null as android.view.View.OnScrollChangeListener?)
                                                view.setOnTouchListener(null)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                        val reserve=when {
                            mode==ChatView.Panel -> maxOf(if(viewportHeight>=400.dp)80.dp else 8.dp,occupancy+8.dp)
                            mode==ChatView.Bubble -> (if(expanded) occupancy else 0.dp)+6.dp
                            else -> 0.dp
                        }
                        Box(Modifier.fillMaxSize().padding(bottom=reserve)) {
                            if(!tab.isPrivate && !tab.sheet) ChatLayer(mode,session,scope,viewportWidth,viewportHeight,
                                openTabs={dock=Dock.Tabs},hideBubble=modal || finding || tab.sheet ||
                                    (mode==ChatView.Bubble && dock==Dock.Hidden),account=account,provider=plan) {
                                if(it==ChatView.Web) action("closeChat") else {normalMode=it;dismiss()}
                            }
                        }
                        Box(Modifier.fillMaxSize().padding(bottom=if(chat)0.dp else occupancy)) {
                            if(modal) {
                                Box(Modifier.matchParentSize().background(Color(0x1A080710))
                                    .clickable(indication=null,interactionSource=remember {
                                        androidx.compose.foundation.interaction.MutableInteractionSource()
                                    }) {dismiss()})
                                if(dock==Dock.Tabs) QuickTabSwitcher(tabs,tab,rows,grouped,if(tab.isPrivate)emptyList() else sleeping,chatOpen&&!tab.isPrivate,chat,::activate,::closeTab,::restore,::action)
                                if(dock==Dock.Quick) QuickActions(home,!tab.isPrivate && directOrigin(tab.origin)==tab.origin,
                                    tab.origin in favorites,tab.demo,tab.article?.hasConfirmedUndo==true,mode,tab.isPrivate,::action)
                                if(dock==Dock.More)
                                    BrowserMenu(home,!tab.isPrivate && directOrigin(tab.origin)==tab.origin,
                                        tab.origin in favorites,tabs.size>1 && !tab.busy,tab.demo,tab.article?.hasConfirmedUndo==true,mode,tab.back,tab.forward,
                                        tabs.size<8 && !tab.busy,networkReady && tabs.size<8 && !tab.busy,tab.isPrivate,::action)
                            }
                        }
                        if (!chat && !tab.sheet && dock == Dock.Address) key(tab.id, tab.slot) {
                            val source = tab
                            val sourceSlot = source.slot
                            Box(Modifier.align(Alignment.BottomCenter)) {
                                BrowserOmnibox(
                                    address = source.address,
                                    sources = {
                                        if(source.isPrivate) OmniSources(OmniScope.Private,source.id,emptyList(),
                                            emptyList(),emptyList(),false)
                                        else OmniSources(
                                            OmniScope.Normal,tab.id,
                                            tabs.filter {!it.isPrivate && !it.demo && !it.discarded && it.ready &&
                                                directOrigin(it.address)==it.origin}.map {
                                                OmniTab(it.id,it.origin,it.title,it.selected,OmniScope.Normal,it.slot)
                                            },
                                            favorites.toList(),
                                            if(historyLog.enabled)historyLog.entries.toList() else emptyList(),
                                            historyLog.enabled
                                        )
                                    },
                                    options = options,
                                    networkReady = networkReady && !source.demo,
                                    choose = { choice ->
                                        if (tab !== source || source.slot != sourceSlot || source !in tabs ||
                                            source.discarded || source.busy || dock != Dock.Address ||
                                            page.isNotEmpty() || !hasWindowFocus()) false
                                        else when (choice) {
                                            is OmniChoice.Open -> visit(choice.url)
                                            is OmniChoice.Search -> visit(choice.engine.search(choice.query))
                                            is OmniChoice.Switch -> {
                                                val target = tabs.firstOrNull {
                                                    !source.isPrivate && !it.isPrivate && it !== source && it.id == choice.id && it.origin == choice.origin &&
                                                        choice.surface === it.slot &&
                                                        it.ready && !it.demo && !it.discarded &&
                                                        directOrigin(it.address) == choice.origin
                                                }
                                                if (target == null) false else {
                                                    activate(target)
                                                    tab === target
                                                }
                                            }
                                        }
                                    },
                                    dismiss = ::dismiss,
                                    dockHeight = { dockPx = it },
                                    count = tabs.size+(if(source.isPrivate)0 else sleeping.size+(if(chatOpen)1 else 0)),
                                    hasSite = !home && directOrigin(source.origin)==source.origin,
                                    canNew = !home && tabs.size<8 && !source.busy,
                                    chromeAction = ::action
                                )
                            }
                        } else if(!chat && !tab.sheet) Box(Modifier.align(Alignment.BottomCenter).onSizeChanged {dockPx=it.height}) {
                            BrowserDock(dock,if(home)"" else tab.origin,tabs.size+(if(tab.isPrivate)0 else sleeping.size+(if(chatOpen)1 else 0)),
                            mode==ChatView.Bubble,!home && tabs.size<8 && !tab.busy,::action)
                        }
                        if(finding && !home && !chat && !tab.sheet && !tab.discarded && tab.ready) {
                            Box(Modifier.align(Alignment.BottomCenter)) { PageFind(tab) {finding=false} }
                        }
                        if(!chat && tab.sheet) key(tab.id,tab.slot) {
                            ArticleSheet(tab,defaults,session,account,plan,siteAuto=siteAuto,
                                openSeparate={source,expected,url ->
                                    if(tab===source && !chat && page.isEmpty() && !dataOpen && !settings &&
                                        hasWindowFocus() && source.canReviewInNewTab(expected,url))
                                        visit(url,newTab=true,manualReview=true)
                                },selected={candidate ->
                                tab===candidate && !chat && page.isEmpty() && !dataOpen && !settings && hasWindowFocus()
                            }) {
                                tab.sheet=false
                                show("model")
                            }
                        }
                    }
                }
                else -> ScreenPage(if(page=="siteInfo")"Website-Informationen" else preferenceItems.firstOrNull {it.first==page}?.third ?: "Einstellungen",::leavePage) {
                    when(page) {
                        "diagnostics" -> if(!tab.isPrivate) BrowserExitDiagnosticsPanel()
                        "tabs" -> {
                            if(restoreDeferred)MenuRow("tabs","Wiederherstellung erneut versuchen"){restoreRetry++}
                            if(restoreReady)PreferenceSwitch("Normale Tabs automatisch wiederherstellen",restoreEnabled){restoreEnabled=it}
                            Text("Die Sitzung speichert sichere Adressen, Auswahl, Beschriftungen, Reihenfolge und Gruppierung lokal verschlüsselt. Private Tabs und Zugangsdaten bleiben ausgeschlossen.")
                            if(recoveryStore.notice.isNotBlank())Text(recoveryStore.notice,style=MaterialTheme.typography.bodySmall)
                            PreferenceSwitch("Schnellansicht nach Domain gruppieren",grouped) {
                                grouped=it;prefs.edit().putBoolean("grouped",it).apply()
                            }
                            MenuRow("tabs","Tabs verwalten") {action("manage")}
                            LedgerControls(storage,TabLayout.snapshot(normalRows,sort,manualOrder),sleeping,::adopt)
                            LayoutCopy(TabLayout.snapshot(normalRows,sort,manualOrder),32-sleeping.size) { saved ->
                                if(saved.isNotEmpty() && saved.size<=32-sleeping.size) {
                                    saved.forEach {ledger.appendSleeping(it)}
                                    refreshSleeping()
                                    action("manage")
                                }
                            }
                            HorizontalDivider()
                            Text("Separate Kopie ohne Gruppen und Pins",style=MaterialTheme.typography.titleMedium)
                            SavedTabs(SavedItems.origins(tabs.filterNot{it.isPrivate}.map {it.origin}),tabs.size<8 && networkReady) {visit(it,true)}
                        }
                        "siteInfo" -> {
                            val selection=siteVisit
                            val current=selection?.first
                            val expected=selection?.second
                            val snapshot=if(current!=null && current===tab && expected!=null) current.sitePrivacy(expected) else null
                            val scopedData=if(current?.isPrivate==true) current.privateData else webData
                            if(snapshot==null || current==null || expected==null || scopedData==null) Text("Website wurde gewechselt. Öffne die Informationen erneut.")
                            else SitePrivacyPanel(snapshot,scopedData,
                                current={tab===current && current.sitePrivacy(expected)?.sameAs(snapshot)==true && page=="siteInfo"},
                                canOpen=tabs.size<8 && !tab.busy && networkReady,
                                openWithoutScripts={
                                    if(tab===current && current.sitePrivacy(expected)?.sameAs(snapshot)==true && tabs.size<8 && !tab.busy) {
                                        if(open(false,disableScripts=true)) {
                                            page=""
                                            stack.clear()
                                            siteVisit=null
                                            visit(snapshot.site.origin)
                                        }
                                    }
                                })
                        }
                        "history" -> {
                            if(historyStore.ready)PreferenceSwitch("Verlauf auf diesem Gerät speichern",historyLog.enabled) {historyStore.setRecording(it)}
                            if(historyStore.ready&&!historyLog.enabled)Text("Die Aufzeichnung ist pausiert. Aktiviere sie für neue normale Verlaufseinträge.",style=MaterialTheme.typography.bodySmall)
                            if(historyStore.notice.isNotBlank())Text(historyStore.notice,style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Nur besuchte Domains, Aufrufzahl und letzter Besuch. Kein Seiteninhalt, keine Login-Daten und kein privater Verlauf.",
                                style=MaterialTheme.typography.bodySmall)
                            SavedOriginList(historyLog.entries.toList(),true,{visit(it,!home)},
                                historyDetails=historyLog.snapshot().visits.associateBy{it.origin}) {origin->
                                historyLog.entries.forget(origin)
                                ledger.forgetOrigin(origin)
                                tabs.filter {it.origin==origin}.forEach {it.visits=0L;it.selected=0L}
                            }
                            MenuRow("close","Aufnahme stoppen und Geräteverlauf löschen") {confirmClear=true}
                        }
                        "favorites" -> {
                            SavedOriginList(favorites.toList(),false,{visit(it,!home)}) {origin-> changeFavorite{favoriteStore.remove(origin)}}
                            if(!tab.isPrivate && directOrigin(tab.origin)==tab.origin && tab.origin !in favorites && favorites.size<256) {
                                MenuRow("star","Aktuelle Website hinzufügen") {val origin=tab.origin;changeFavorite{favoriteStore.toggle(origin)}}
                            }
                            Text("Favoriten werden lokal verschlüsselt gespeichert.",style=MaterialTheme.typography.bodySmall)
                            MenuRow("close","Alle Favoriten entfernen",favorites.isNotEmpty()) {confirmFavoritesClear=true}
                        }
                        "home" -> {
                            OmniboxSettings(options)
                            PreferenceSwitch("Im Vollbild starten",immersive) {
                                immersive=it
                                options.edit().putBoolean(START_IMMERSIVE,it).apply()
                                androidFullscreen(window,it)
                            }
                            Text("Neue Tabs starten mit einer leeren Adresse. Favoriten und offene Gruppen erscheinen, sobald sie vorhanden sind.")
                            PreferenceSwitch("Häufige und zuletzt besuchte Seiten auf der Startseite zeigen",frequentVisible) {
                                frequentVisible=it;prefs.edit().putBoolean("frequent",it).apply()
                            }
                            Text("Besuche werden nur bei aktivierter Verlaufsaufnahme gezählt.")
                            if(!tab.isPrivate)MenuRow("history","Verlauf") {show("history")}
                        }
                        "permissions" -> {
                            Text("Kamera, Mikrofon und Standort werden nicht freigegeben. Die Website erhält keine automatische Berechtigung.")
                            MenuRow("settings","Standortentscheidung einer Website zurücksetzen") {dataOpen=true}
                            Text("Einzelregeln für JavaScript, Cookies, Zwischenablage, Benachrichtigungen, Dateien und Downloads sind nicht verfügbar.")
                        }
                        "routes" -> {
                            Text("Browser · direkt über System-WebView")
                            Text("Seitenübersetzung · Harwness mit lokal eingerichtetem Anbieter oder die bisherigen explizit gewählten API-/ChatGPT-Wege. Der jeweilige Anbieter erhält den freigegebenen Text; die Website sieht die eingefügte Übersetzung.")
                            Text("Die lokale Harwness-Bibliothek ist kein freigegebener Remote-UIA- oder VPN-Zugang.")
                            Text("Weitere Schutzprofile sind bis zum Nachweis von Speichertrennung und Netzwerkweg gesperrt.")
                            BlockedFeature(Capability.TOR)
                            HarwVpnStatusPanel()
                            MenuRow("eye","Privates Profil öffnen",PrivateProfileLease.available() && networkReady && tabs.size<8 && !tab.busy) {action("newPrivate")}
                            if(!PrivateProfileLease.available())Text("Getrennter WebView-Speicher nicht verfügbar oder Bereinigung ausstehend.")
                        }
                        "memory" -> {
                            TermNotebook(applicationContext)
                            Text("Automatische Werkzuordnung und Übernahme in Übersetzungen benötigen bestätigte Werk- und Leserechte.")
                        }
                        "privacy" -> {
                            Text("System-WebView · HTTPS · JavaScript im aktuellen Tab "+if(tab.scripts)"an" else "aus")
                            Text(startup.status.message)
                            if(startup.canRetry && !networkReady && tabs.size==1 && home && !tab.busy) {
                                MenuRow("refresh","Worker-Schutz erneut einrichten") {
                                    networkReady=startup.retry()==WorkerStartup.Status.INSTALLED
                                    val old=tab
                                    dispatch.invalidate()
                                    tab=Tab(this@MainActivity,false,networkReady,scripts,historyLog)
                                    tabs[0]=tab
                                    old.dispose()
                                }
                            }
                            MenuRow("plus","Leeren Tab ohne JavaScript öffnen",tabs.size<8 && !tab.busy && networkReady) {
                                if(open(false,disableScripts=true)) {
                                    page=""
                                    stack.clear()
                                    if(chat) normalMode=ChatView.Bubble
                                    dock=Dock.Expanded
                                }
                            }
                            Text("Der neue Tab verwendet keine Seitenskripte und keine Artikelübersetzung. Er bleibt im aktuellen Normal-/Privatmodus.")
                            PreferenceSwitch("JavaScript für neue Tabs",scripts) {
                                scripts=it;options.edit().putBoolean("scripts",it).apply()
                            }
                            Text("Bestehende Tabs bleiben unverändert. Direkte Onion-Ziele gesperrt. Kein vollständiger DNS-Schutz.")
                            if(!tab.isPrivate) {
                                MenuRow("settings","Passwörter, Passkeys & Autofill-Anbieter") {action("credentialSettings")}
                                Text("Android verwaltet Proton Pass, Google und andere installierte Anbieter. Die Auswahl und Freigabe erfolgen dort.")
                            }
                            MenuRow("settings","Cookies und Website-Daten") {dataOpen=true}
                            BlockedFeature(Capability.TOR)
                            HarwVpnStatusPanel()
                            MenuRow("eye","Privates Profil öffnen",PrivateProfileLease.available() && networkReady && tabs.size<8 && !tab.busy) {action("newPrivate")}
                            if(!PrivateProfileLease.available())Text("Getrennter WebView-Speicher nicht verfügbar oder Bereinigung ausstehend.")
                        }
                        "sdk" -> {
                            Row(verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                Image(androidx.compose.ui.res.painterResource(R.drawable.harw_globe_lion),
                                    contentDescription=null,modifier=Modifier.size(48.dp))
                                Text("HarwBrowse 0.1 Beta",style=MaterialTheme.typography.titleMedium)
                            }
                            DisposableEffect(Unit) {
                                val visible = { page=="sdk" && !dataOpen && !settings && !tab.sheet }
                                statusScreen = visible
                                onDispose {
                                    if (statusScreen === visible) {
                                        statusScreen = null
                                        binderStatus?.close()
                                        restoredStatus.detach()
                                    }
                                }
                            }
                            val access = restoredStatus.active
                            if (access == null) {
                                Text("Keine aktive Freigabe für einen wiederhergestellten Harw-Auftrag.")
                                BlockedFeature(Capability.JOBS)
                            } else {
                                RestoredJobPanel(restoredStatus, access)
                            }
                            Text("Eine Statusfreigabe verbindet weder den Chat noch die Seitenübersetzung.")
                        }
                        "login" -> CredentialSettingsPane(
                            changed={tabs.forEach{it.refreshCredentialDefaults(false)}},
                            open={action("openAndroidCredentialSettings")})
                        "extensions" -> BlockedFeature(Capability.EXTENSIONS)
                        "model" -> {
                            Text("Seitenübersetzung",style=MaterialTheme.typography.titleLarge)
                            TargetLanguagePicker(defaults.target) {defaults.target=it}
                            Text("Anbieter für diese Sitzung",style=MaterialTheme.typography.titleMedium)
                            PageRoutePicker(defaults,account,siteAuto::pauseAll)
                            HorizontalDivider()
                            when(defaults.route) {
                                PageProviderRoute.Shared -> {
                                    BrowserProviderSettings(account)
                                    Text(if(HarwPageAnalysis.available)
                                        "Je Funktion gilt das gewählte Modell. Zusatzrollen gibst du einzeln für die aktuelle Seite frei."
                                    else "Für Seiten gilt das Modell der Funktion Übersetzung.")
                                }
                                PageProviderRoute.Account -> {
                                    AccountPageSettings(account)
                                    Text("Du prüfst die sichtbaren Texte vor dem Senden. Nur ein freigegebenes Konto mit bestätigtem Modell kann sie übersetzen.")
                                }
                                PageProviderRoute.Direct -> {
                                    Text("Direkt an api.openai.com. Es gilt der Tarif deines API-Projekts. Ein Anbieterwechsel entfernt den Sitzungsschlüssel.")
                                    DirectPreferences(defaults,session)
                                    PageProviderSettings(defaults,window)
                                    DirectProfileActions(applicationContext,defaults)
                                }
                            }
                            Text("Öffne die Website und wähle im Menü „Seite übersetzen“. Bei einem Ausfall wechselt der Browser keinen Anbieter.")
                            if(BuildConfig.DEBUG) {
                                MenuRow("edit","Beispielmodell") {settings=true}
                                MenuRow("browser","Lokales Beispiel öffnen",scripts && tabs.size<8 && !tab.busy) {
                                    open(true);normalMode=ChatView.Web;page="";stack.clear();dock=Dock.Expanded
                                }
                            }
                        }
                        "chat" -> {ChatApi(session,account);MenuRow("chat","Chat öffnen") {action("chat")}}
                    }
                }
            }
        }
    }

    override fun onPause() {
        binderPage?.revoke()
        restoredStatus.detach()
        chatSession.invalidateDirect()
        chatSession.detachEnrolled()
        tabs.forEach { it.suspendUi(preserveNativeCredentials=true) }
        super.onPause()
    }

    override fun onStop() {
        NormalCookiePersistence.request()
        super.onStop()
    }

    override fun onDestroy() {
        statusScreen = null
        restoredStatus.detach()
        super.onDestroy()
        tabs.forEach { it.dispose() }
    }
}
