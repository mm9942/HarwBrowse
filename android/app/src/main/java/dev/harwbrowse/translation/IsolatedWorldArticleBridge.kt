package dev.harwbrowse.translation

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import dev.harwbrowse.Admission
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.directOrigin
import org.json.JSONArray
import org.json.JSONTokener
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

// Navigation is a fresh, never-reused native lease, including same-URL reloads.
// Return null for private, unverified, non-public or disallowed network routes.
// Showing a translation in the DOM discloses it to the site's scripts.
internal data class WorldGrant(
    val navigation: String, val url: String, val origin: String, val surface: EngineSlot,
    val permit: String, val revision: Long, val memory: ScopeStore.Key, val route: TranslationRoute,
    val publicArticle: Boolean, val scriptsAllowed: Boolean, val privacyAllows: Boolean,
    val captureAllowed: Boolean, val shareWithPage: Boolean, val restoreAllowed: Boolean,
    // A compiled inventory may be restricted to the measured, unobscured
    // window. This is part of the signed-off capture identity, not a hint.
    val loadedDocument: Boolean = false,
    val viewport: PlanBounds? = null
)

internal enum class WorldState { NativePanel, Checking, Waiting, Ready, Reading, Review, Applying,
    Applied, Restoring, Restored, Stale, Unknown }

internal object WorldPolicy {
    fun ready(initial: WorldGrant, now: WorldGrant?, origin: String, main: Boolean, url: String?) =
        main && now != null && origin == initial.origin && now.origin == origin &&
            now.navigation == initial.navigation && now.surface.surfaceRef == initial.surface.surfaceRef &&
            now.url == initial.url && url == now.url && allowed(now)

    fun allowed(g: WorldGrant): Boolean {
        if (!g.publicArticle || !g.scriptsAllowed || !g.privacyAllows ||
            g.navigation.isBlank() || g.permit.isBlank() || g.revision < 0 ||
            g.surface.surfaceRef.isBlank() || g.url.length !in 1..2048 ||
            directOrigin(g.url) != g.origin) return false
        val route = g.route.destination.route
        if (g.viewport != null && !foregroundLiteralRoute(route) && !g.directExcerpt()) return false
        if (g.loadedDocument && !wholeDocumentRoute(route)) return false
        if (route == PLAN_DOCUMENT_ROUTE && !g.loadedDocument) return false
        // Only a local undo can keep an old, wider capture. A plan account
        // never borrows the loaded-page authority of an API-key route.
        if (g.captureAllowed && g.loadedDocument && g.viewport == null &&
            (route == PLAN_DOCUMENT_ROUTE || dev.harwbrowse.ArticleApproval.requiresForegroundReview(g.url))) return false
        return dev.harwbrowse.ArticleApproval.eligibleForRoute(g.url,g.origin,route)
    }

    fun eligibleUrl(url:String,origin:String):Boolean {
        if(url.length !in 1..2048 || directOrigin(url)!=origin || !url.startsWith("$origin/")) return false
        val uri = URI(url)
        val host = uri.host.lowercase()
        // URI.normalize() can retain leading parent segments above the root.
        val path = uri.rawPath
        if ("//" in path || path.split('/').any { it == "." || it == ".." }) return false
        if (uri.rawUserInfo != null || uri.rawAuthority != host || host.length > 253 ||
            host.split('.').any { it.length !in 1..63 || it.startsWith("xn--") ||
                it.startsWith('-') || it.endsWith('-') }) return false
        return uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null &&
            host.matches(Regex("[a-z0-9.-]+\\.[a-z]{2,}")) &&
            host.substringAfterLast('.') !in setOf("local","internal","localhost","invalid","lan","home","arpa","test","localdomain","corp","intranet","onion") &&
            uri.rawPath.matches(Regex("/[a-zA-Z0-9_./-]*")) &&
            !Regex("login|account|auth|checkout|payment|profile|password|reset|private|token|session|admin|inbox",
                RegexOption.IGNORE_CASE).containsMatchIn(url)
    }

    fun matches(saved: WorldGrant, now: WorldGrant?, restore: Boolean): Boolean {
        if (now == null || now.surface !== saved.surface || !allowed(now)) return false
        return if (restore) now.restoreAllowed && now.copy(captureAllowed = saved.captureAllowed,
            shareWithPage = saved.shareWithPage) == saved
        else now.captureAllowed && now == saved
    }

    fun literal(text: String) = text.length in 1..1024 && text.isNotBlank() &&
        text.none { it.isISOControl() || it in "<>@" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } &&
        text.toByteArray().toString(Charsets.UTF_8) == text &&
        !Regex("""(?:\d[ -]?){4}|[A-Za-z0-9_-]{32}|password|passcode|secret|token|credential|otp|iban|credit card|https?://""",
            RegexOption.IGNORE_CASE).containsMatchIn(text)
}

internal fun releaseWorldHooks(rendererAlive:Boolean, script:()->Unit, listener:()->Unit) {
    if(rendererAlive) {runCatching(script);runCatching(listener)}
}

// A signal from the isolated, origin-pinned main frame is not an approval.
// The native URL can lag the renderer at document start. The exact target is
// checked in WorldCode, and native commit/finish/slot/URL are checked separately
// in bindCurrent before any DOM command or model access.
internal object WorldHandshake {
    fun accepts(sameView:Boolean,main:Boolean,origin:String,pin:String,message:String?,
                key:String,hasGrant:Boolean,enabled:Boolean):Boolean =
        sameView && main && origin==pin && message=="ready:$key" && !hasGrant && enabled
}

// Document-start handshake only. No DOM walking, grant, model, text or network
// traffic during normal navigation. A proxy cannot be used until bindCurrent.
internal class IsolatedWorldArticleBridge private constructor(
    private val view: WebView, private val active: () -> Boolean, private val rendererUsable:()->Boolean,
    private val current: () -> WorldGrant?
) {
    companion object {
        fun supported():Boolean = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)
        }.getOrDefault(false)
        fun prepare(view:WebView, target:String, originPin:String, active:()->Boolean,
                    rendererUsable:()->Boolean,current:()->WorldGrant?):IsolatedWorldArticleBridge {
            val bridge = IsolatedWorldArticleBridge(view, active, rendererUsable,current)
            try {
                if(!rendererUsable()||!view.settings.javaScriptEnabled||view.settings.blockNetworkLoads||
                    !dev.harwbrowse.ArticleApproval.foregroundEligibleUrl(target,originPin))return bridge
                // This one feature covers isolated injection, listener and reply proxy.
                // DOCUMENT_START_SCRIPT is the separate legacy page-world API.
                if (!supported()) return bridge
                // One isolated execution world per WebView. Navigation-specific
                // listeners and entrypoints prevent overlap between retiring
                // script registrations without allocating a new world per page.
                val world = WebViewCompat.getExecutionWorld(view, "HarwArticleIsolatedV1")
                val origins = setOf(originPin)
                WebViewCompat.addWebMessageListener(view, bridge.signalName, origins, world) {
                        sender, message, origin, main, reply ->
                    if (sender !== view || !main || origin.toString() != originPin)
                        return@addWebMessageListener
                    if(!rendererUsable()){bridge.rendererGone();return@addWebMessageListener}
                    if(bridge.state in setOf(WorldState.NativePanel,WorldState.Stale,WorldState.Restored,WorldState.Unknown))
                        return@addWebMessageListener
                    if (WorldCode.expired(message.data, bridge.key)) {
                        bridge.invalidate()
                        return@addWebMessageListener
                    }
                    if (bridge.state == WorldState.Waiting && message.data == "ready:" + bridge.key) {
                        if (!WorldHandshake.accepts(sender===view,main,origin.toString(),originPin,
                                message.data,bridge.key,current()!=null,
                                view.settings.javaScriptEnabled && !view.settings.blockNetworkLoads)) {
                            bridge.invalidate()
                        } else {
                            // Keep successful document-start installation intact.
                            // Native unregister is only part of retirement, never
                            // a second operation that can discard a live channel.
                            // The exact URL, slot, grant and unique message key
                            // are still independently checked at bind/dispatch.
                            bridge.proxy = reply
                            bridge.url = target
                            bridge.state = WorldState.Ready
                        }
                    }
                }
                bridge.removeListener = { WebViewCompat.removeWebMessageListener(view, world, bridge.signalName) }
                bridge.handler = WebViewCompat.addJavaScriptOnEvent(view, WorldCode.forNavigation(target,bridge.key,bridge.signalName),
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world)
                bridge.state = WorldState.Waiting
            } catch (_: RuntimeException) {
                bridge.dispose(WorldState.NativePanel)
            }
            return bridge
        }
    }

    // The document-start notification normally precedes commit. The owner calls this only
    // after both native commit and finish, for this exact prepared navigation.
    fun bindCurrent(grant:WorldGrant, committed:EngineSlot):Boolean {
        if(state!=WorldState.Ready || navigation.isNotEmpty() || proxy==null ||
            (!grant.loadedDocument && foregroundLiteralRoute(grant.route.destination.route) && grant.viewport==null) ||
            !active() || !view.settings.javaScriptEnabled || view.settings.blockNetworkLoads ||
            url!=grant.url || grant.surface!==committed || current()!=grant ||
            !WorldPolicy.ready(grant,current(),grant.origin,true,view.url) ||
            !grant.captureAllowed || !grant.shareWithPage) return false
        surfaceRef=committed.surfaceRef
        navigation=grant.navigation
        return true
    }

    // Only a failed local read with zero rows may return to the passive state.
    fun releaseEmpty():Boolean {
        if(state!=WorldState.Ready || pending!=null || input!=null || sections!=0 ||
            bound==null || proxy==null || !valid(false)) return false
        bound=null
        navigation=""
        surfaceRef=""
        planBounds=null
        partial=false
        moreInQueue=false
        return true
    }

    private val ui = Handler(Looper.getMainLooper())
    // Only a confirmed DOM write advances this document-local anchor.
    private var anchor=0L
    var sections by mutableStateOf(0)
        private set
    val lastNode get()=anchor
    var moreInQueue=false
        private set
    var partial by mutableStateOf(false)
        private set
    val incomplete get()=partial || moreInQueue
    val confirmedTextCount get()=committed.size
    var changedTextCount by mutableStateOf(0)
        private set
    private fun acknowledge(ir:RendererPageIr,replacements:List<String>) {
        val delta=ir.changedCount(replacements)
        committed.addAll(ir.bindings)
        changedTextCount+=delta
    }
    private fun readCoverage(row:JSONArray) {
        moreInQueue=row.get(3) as Boolean
        val skipped=row.get(4) as Boolean
        partial=partial || skipped
    }
    fun nextVisible(done:(WorldState)->Unit) {
        if(state!=WorldState.Applied || sections !in 1..7 || bound?.viewport!=null) return done(state)
        if(!valid(false)) { invalidate(); return done(state) }
        readVisible(0,dev.harwbrowse.DirectPageProtocol.width(bound?.route?.destination?.model),done)
    }

    // Width comes from the authenticated page contract, independent of direct models.
    internal fun nextPairedBatch(done:(WorldState)->Unit) {
        if(state!=WorldState.Applied || sections !in 1..7 || !valid(false)) return done(WorldState.Stale)
        readVisible(0,8,done)
    }

    private var visitWait:kotlinx.coroutines.Job?=null
    internal suspend fun whileAttached(run:suspend ()->WorldState):WorldState {
        if(visitWait!=null || proxy==null) return WorldState.Stale
        return try {
            kotlinx.coroutines.withTimeoutOrNull(180000L) {
                visitWait=coroutineContext[kotlinx.coroutines.Job]
                try { run() } finally { visitWait=null }
            } ?: WorldState.Unknown
        } catch(e:kotlinx.coroutines.CancellationException) {
            // Cancellation by the caller must still propagate. A locally retired
            // document terminates the child wait without cancelling the UI scope.
            if(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive==false) throw e
            if(state==WorldState.Unknown) WorldState.Unknown else WorldState.Stale
        }
    }
    private val key = UUID.randomUUID().toString()
    private val signalName="HarwArticleSignal_"+key.replace("-","")
    private var surfaceRef = ""
    private var navigation = ""
    private var url = ""
    private var handler: ScriptHandler? = null
    private var removeListener: (() -> Unit)? = null
    private var proxy: JavaScriptReplyProxy? = null
    private var bound: WorldGrant? = null
    private var input: Live? = null
    private var translated: List<String>? = null
    private var serial = 0L
    private var pending: ((WorldState) -> Unit)? = null
    private var reducer: PageTranslation? = null
    var state by mutableStateOf(WorldState.NativePanel)
        private set

    val hasConfirmedUndo get()=sections>0 && pending==null && proxy!=null &&
        (state==WorldState.Applied || state==WorldState.Review)
    // Foreground UI only. Both undo paths revalidate again at dispatch.
    fun undoAvailable() = hasConfirmedUndo && valid(true)
    var onInvalidated: (() -> Unit)? = null
    private fun dispose(reason: WorldState,releaseNative:Boolean=true) {
        val notify = onInvalidated
        onInvalidated = null
        state = reason
        serial++
        proxy = null
        val old = handler
        handler = null
        val remove = removeListener
        removeListener = null
        // Local authority is retired now. Defer native message-hook removal
        // out of any WebView callback. Navigation-unique script handles
        // and signals ensure this cannot remove the next document's hooks.
        // On renderer death/detach skip all pending native work.
        if(releaseNative&&(old!=null||remove!=null))ui.post {
            releaseWorldHooks(rendererUsable(),{old?.remove()},{remove?.invoke()})
        }
        reducer?.invalidate()
        reducer = null
        bound = null
        input = null
        page=null
        committed.clear()
        changedTextCount=0
        translated = null
        proposal = null
        val callback = pending
        pending = null
        val wait=visitWait
        visitWait=null
        wait?.cancel()
        notify?.invoke()
        callback?.invoke(reason)
    }

    // Call immediately on revocation, new navigation (including same URL), disposal
    // or renderer loss. A command already queued cannot be recalled by WebKit.
    fun invalidate() = dispose(if (state in setOf(WorldState.Applying, WorldState.Restoring,
        WorldState.Unknown)) WorldState.Unknown else WorldState.Stale)

    /** The renderer is already gone: retire local promises and authority, but
     * never invoke a script-handler or message-listener API on this WebView. */
    fun rendererGone() = dispose(if(state in setOf(WorldState.Applying,WorldState.Restoring,WorldState.Unknown))
        WorldState.Unknown else WorldState.Stale,releaseNative=false)

    private fun valid(restore: Boolean): Boolean {
        val g = bound ?: return false
        if (!rendererUsable() || !active() || proxy == null || !view.settings.javaScriptEnabled ||
            view.settings.blockNetworkLoads || view.url != g.url) return false
        val live=current()
        return WorldPolicy.matches(g,live,restore) && page?.current(live,restore)!=false
    }

    // A measured grant can only read once, through the foreground-only path.
    private var planBounds:PlanBounds?=null
    private var documentPlan=false
    fun capturePlan(bounds:PlanBounds, done:(WorldState)->Unit) {
        val g=current() ?: return done(WorldState.Stale)
        if(state!=WorldState.Ready || planBounds!=null || documentPlan || g.loadedDocument ||
            g.viewport!==bounds || (!foregroundLiteralRoute(g.route.destination.route) && !g.directExcerpt()))
            return done(WorldState.Stale)
        planBounds=bounds
        val count=when {
            g.directExcerpt() -> dev.harwbrowse.DirectPageProtocol.width(g.route.destination.model)
            g.route.destination.route==PLAN_ROUTE -> 8
            else -> 16
        }
        readVisible(0,count,done)
    }

    /** One frozen inventory per explicit whole-document grant. No model or
     * network call is involved in this isolated read. */
    private var page: RendererPageIr? = null
    private val committed = mutableListOf<RendererBinding>()
    fun captureDocument(done:(WorldState)->Unit) {
        val g=current()
        if(g?.loadedDocument!=true || !wholeDocumentRoute(g.route.destination.route) || planBounds!=null || documentPlan ||
            state!=WorldState.Ready || sections!=0 || g.navigation!=navigation || g.surface.surfaceRef!=surfaceRef || g.url!=url)
            return done(WorldState.Stale)
        val read=DocumentProjection.forGrant(g) ?: return done(WorldState.Stale)
        documentPlan=true;bound=g
        if(!valid(false)){invalidate();return done(state)}
        state=WorldState.Reading
        execute(WorldCode.command(key,"read",url,read.command()),done,1048576){row->
            if(row.length()!=5 || row.get(0)!=key || row.get(2)!=read.bound)return@execute WorldState.NativePanel
            readCoverage(row)
            page=RendererPageIr.compile(g,row.getJSONArray(1),read.limit,0L,incomplete)
            WorldState.Review
        }
    }
    fun reviewedDocument():RenderIr? = page?.frame?.takeIf { documentPlan && state==WorldState.Review && valid(false) }
    private fun probe(done:(WorldState)->Unit) {
        val ir=page ?: return done(WorldState.Stale)
        if(state!=WorldState.Review || !valid(false)) {invalidate();return done(state)}
        state=WorldState.Checking
        val proof=RendererReceipt.probe(ir)
        execute(WorldCode.command(key,"check",url,JSONArray(ir.originals),proof=proof),done){row->
            if(proof.accept(row,key))WorldState.Review else WorldState.Stale
        }
    }

    fun verifyDocument(frame:RenderIr,done:(WorldState)->Unit){
        if(frame!==reviewedDocument())return done(WorldState.Stale)
        probe(done)
    }
    fun applyDocument(frame:RenderIr,values:List<String>,done:(WorldState)->Unit,
                      afterReadback:((RendererReceipt)->Unit)?=null){
        val ir=page ?: return done(WorldState.Stale)
        val replacement=values.toList()
        if(frame!==reviewedDocument() || bound?.shareWithPage!=true || replacement.size!=frame.slots.size ||
            replacement.any{!WorldPolicy.literal(it)}) return done(WorldState.Stale)
        val proof=RendererReceipt.write(ir,replacement)
        state=WorldState.Applying
        val finish:(WorldState)->Unit={ result->
            if(result==WorldState.Applied && state==WorldState.Applied && page===ir &&
                afterReadback!=null && valid(false)) {
                // An optional local report cannot invalidate a completed write.
                try { afterReadback(proof) } catch(_:Exception) { /* no report */ }
            }
            done(result)
        }
        execute(WorldCode.command(key,"apply",url,JSONArray(ir.originals),JSONArray(replacement),proof),finish,1048576){row->
            if(!proof.accept(row,key)) WorldState.Stale else {
                acknowledge(ir,replacement)
                translated=replacement;sections=frame.slots.size;anchor=frame.slots.last().id;WorldState.Applied
            }
        }
    }

    fun capture(ordinal: Int, count: Int = 1, done: (WorldState) -> Unit) {
        if (state == WorldState.Waiting) dispose(WorldState.NativePanel)
        if (state != WorldState.Ready) return done(state)
        readVisible(ordinal,count,done)
    }

    private fun readVisible(ordinal:Int,count:Int,done:(WorldState)->Unit) {
        val g = current()
        if (g == null || g.navigation != navigation || g.surface.surfaceRef != surfaceRef || g.url != url || ordinal !in 0..31 || count !in 1..(if(planBounds!=null || documentPlan)16 else 8)) {
            invalidate()
            return done(state)
        }
        val plan=foregroundLiteralRoute(g.route.destination.route) || g.directExcerpt()
        if(plan!=(planBounds!=null || documentPlan) || g.loadedDocument!=documentPlan ||
            plan && (ordinal!=0 || !documentPlan && sections!=0)) {
            invalidate()
            return done(state)
        }
        bound = g
        if (!valid(false)) {
            invalidate()
            return done(state)
        }
        state = WorldState.Reading
        val projection=if(documentPlan) -1 else planBounds?.heightPermille ?: 0
        execute(WorldCode.command(key, "read", url, JSONArray().put(ordinal).put(count).put(anchor)
            .put(projection).put(permitsSiteUi(g) && !g.directExcerpt())
            .put(g.route.destination.route==DIRECT_ENDPOINT && permitsSiteUi(g) && !g.directExcerpt()).put(2)), done, 65536) { row ->
            if (row.length()!=5 || row.get(0)!=key || row.get(2)!=projection)
                return@execute WorldState.NativePanel
            readCoverage(row)
            val rows=row.getJSONArray(1)
            if(rows.length()==0) return@execute if(sections>0) WorldState.Applied else WorldState.Ready
            val ir=RendererPageIr.compile(g,rows,count,anchor,incomplete)
            val doc=ir.excerpt(key,anchor)
            page=ir
            proposal=null
            translated=null
            reducer = PageTranslation(doc, g.route)
            input = Live(doc, g.route, scriptsEnabled = true, authorized = true)
            WorldState.Review
        }
    }

    private fun live(): Live? {
        if (state != WorldState.Review) return null
        if (!valid(false)) invalidate()
        return input
    }

    // Never give the panel or host a reusable DOM snapshot or an unchecked request.
    // Identity comparison only. Never expose the captured document to a requester.
    fun ownsOriginal(document:Document):Boolean = live()?.document === document

    fun review(): Preview? = live()?.let { reducer?.review(it) }
    fun retry(): Preview? = live()?.let { reducer?.retry(it) }
    fun receive(result:Result):Phase {
        val snapshot=live() ?: return Phase.Stale
        return reducer?.receive(snapshot, inlineResult(snapshot.document, result)) ?: Phase.Stale
    }

    // Native-only probe before first issuance and again after settlement.
    internal suspend fun checkOriginal(document:Document):Boolean {
        if(!ownsOriginal(document)) return false
        val checked=kotlinx.coroutines.CompletableDeferred<WorldState>()
        probe {checked.complete(it)}
        return checked.await()==WorldState.Review && ownsOriginal(document)
    }

    // A single authenticated first issue. Never replay on stale or uncertain outcomes.
    suspend fun runApprovedPage(issue:NativePageIssue, authorized:()->Boolean={true}):WorldState {
        var submitted=false
        try {
            val shown=issue.reviewed
            val document=issue.original
            fun current() = authorized() && issue.current() && ownsOriginal(document) &&
                bound?.route==shown.route && bound?.shareWithPage==true &&
                shown.route.destination.route !in setOf("https://api.openai.com/v1/responses","openai-chatgpt-plan")
            if(!current()) return WorldState.Stale
            val pendingRequest=kotlinx.coroutines.CompletableDeferred<Request?>()
            approveAndDispatch(shown,{ request ->
                if(current()) pendingRequest.complete(request)
            },{pendingRequest.complete(null)})
            val request=pendingRequest.await() ?: return WorldState.Stale
            val resolution=PageResolution(request,issue.document,issue.revision,document,shown)
            if(!current()) return WorldState.Stale
            submitted=true
            issue.submitOnce()
            if(!current()) return WorldState.Stale
            val settlement=issue.awaitSettlement()
            if(!current() || !checkOriginal(document) || !current()) return WorldState.Stale
            val delivery=issue.resolvePage() ?: return WorldState.Stale
            if(!current()) return WorldState.Stale
            val result=resolution.consume(settlement,delivery) ?: return WorldState.Stale
            if(receive(result)!=Phase.Ready || !current()) return WorldState.Stale
            val change=preview() ?: return WorldState.Stale
            val finished=kotlinx.coroutines.CompletableDeferred<WorldState>()
            applyReviewed(change) {finished.complete(it)}
            return finished.await()
        } catch(e:kotlinx.coroutines.CancellationException) {
            throw e
        } catch(_:Exception) {
            return if(submitted) WorldState.Unknown else WorldState.Stale
        } finally {
            issue.close()
        }
    }

    // The owner needs a stable reviewed pair prior to registration, never a
    // selector or an arbitrary model-supplied destination.
    fun reviewedPage():Pair<Document,Preview>? {
        val owner=live() ?: return null
        val preview=reducer?.review(owner) ?: return null
        if(preview.count!=1 || preview.rows.size!=owner.document.segments.size) return null
        return owner.document to preview
    }

    // Give the trusted native issuer an exact compiler identity, never a job selector.
    fun reviewJob(): PageJobSource? {
        val snapshot = live() ?: return null
        val source = snapshot.document
        val slot = source.admission.slots.singleOrNull() ?: return null
        val shown = reducer?.review(snapshot) ?: return null
        if (shown.count != 1 || shown.rows.singleOrNull()?.id != slot.alias) return null
        return PageJobSource(shown, source.memory, slot, source.admission.attempt)
    }

    // Explicit user action only. The caller owns can-submit and settlement.
    fun submitReviewedJob(source: PageJobSource, job: PageJobPipeline,
                          submitOnce: () -> Unit, done: (WorldState) -> Unit) {
        approveAndDispatch(source.preview, { request ->
            if (!job.start(source.preview, request, submitOnce)) invalidate()
        }, done)
    }

    fun deliverResolved(job: PageJobPipeline, handle: String, receipt: PageJobPipeline.Commitment,
                        verifiedPlainText: String?): Phase {
        if (live() == null) return Phase.Stale
        return job.deliver(handle, receipt, verifiedPlainText, ::receive)
    }

    // A user gesture approves the shown preview. The host handoff must be
    // synchronous, never queued. It remains responsible for SDK authorization.
    fun approveAndDispatch(shown: Preview, dispatch: (Request) -> Unit, done: (WorldState) -> Unit) {
        val snapshot = live() ?: return done(state)
        val owner = checkNotNull(reducer)
        fun verify(next: () -> Unit) {
            probe { result ->
                if (result == WorldState.Review && live() == snapshot && reducer === owner) next()
                else done(state)
            }
        }
        verify first@{
            val request = owner.approve(snapshot, shown) ?: return@first done(state)
            verify {
                try { dispatch(request) }
                catch (_: RuntimeException) { dispose(WorldState.Unknown) }
                done(state)
            }
        }
    }

    private var proposal: TextChange? = null

    // Display replacement as native text and explain site visibility before approval.
    fun preview(): TextChange? {
        val live = live() ?: return null
        if (bound?.shareWithPage != true) return null
        return proposal ?: reducer?.apply(live)?.also { proposal = it }
    }

    fun applyReviewed(shown: TextChange, done: (WorldState) -> Unit) {
        if (live() == null || shown !== proposal) return done(state)
        proposal = null
        change(shown, false, done)
    }

    // Discard a later local preview without losing access to older originals.
    fun restoreEarlier(done:(WorldState)->Unit) {
        if(state!=WorldState.Review || sections==0) return done(state)
        if(!valid(true)) { invalidate(); return done(state) }
        val proof=RendererReceipt.restore(committed)
        state=WorldState.Restoring
        execute(WorldCode.command(key,"undoHistory",url,anchor,proof=proof),done,1048576) { row ->
            if(proof.accept(row,key)) WorldState.Restored else WorldState.Stale
        }
    }

    fun restore(done: (WorldState) -> Unit) {
        if (state != WorldState.Applied) return done(state)
        if (!valid(true)) {
            invalidate()
            return done(state)
        }
        if(documentPlan) {
            val current=translated ?: return done(state)
            val ir=page ?: return done(state)
            val proof=RendererReceipt.restore(committed)
            state=WorldState.Restoring
            execute(WorldCode.command(key,"undo",url,JSONArray(current),JSONArray(ir.originals),proof),done,1048576){row->
                if(proof.accept(row,key))WorldState.Restored else WorldState.Stale
            }
            return
        }
        val patch = reducer?.restore(checkNotNull(bound).surface, true) ?: return done(state)
        change(patch, true, done)
    }

    private fun change(patch: TextChange, undo: Boolean, done: (WorldState) -> Unit) {
        val doc = checkNotNull(input).document
        val original = doc.segments.map { it.text }
        val before = if (undo) translated else original
        val after = patch.replacement.toList()
        if (patch.admission != doc.admission || before == null || patch.expected != before ||
            after.size != original.size || after.any { !WorldPolicy.literal(it) } || (undo && after != original) || !valid(undo)) {
            invalidate()
            return done(state)
        }
        val ir = page ?: return done(WorldState.Stale)
        if (ir.originals != original || ir.sources != doc.admission.slots) { invalidate(); return done(state) }
        val proof = if (undo) RendererReceipt.restore(committed) else RendererReceipt.write(ir,after)
        state = if (undo) WorldState.Restoring else WorldState.Applying
        execute(WorldCode.command(key, if (undo) "undo" else "apply", url, JSONArray(before), JSONArray(after),proof), done,1048576) { row ->
            val ok = proof.accept(row,key)
            checkNotNull(reducer).complete(patch, ok)
            if (!ok) WorldState.Stale else if (undo) WorldState.Restored else {
                acknowledge(ir,after)
                anchor=doc.admission.slots.last().bindingId
                sections++
                translated = after
                WorldState.Applied
            }
        }
    }

    private fun execute(script: String, done: (WorldState) -> Unit, maxChars:Int=16384, accept: (JSONArray) -> WorldState) {
        serial++
        val operation = serial
        val reading = state == WorldState.Reading
        val checking = state == WorldState.Checking
        val undo = state == WorldState.Restoring
        pending = done
        fun finish(raw: String?) {
            if (operation != serial) return
            serial++
            if (!valid(undo)) return invalidate()
            val result = runCatching { accept(WorldCode.decode(checkNotNull(raw),maxChars)) }.getOrNull()
                ?: when {
                    reading -> WorldState.NativePanel
                    checking -> WorldState.Stale
                    else -> WorldState.Unknown
                }
            if (result != WorldState.Review && result != WorldState.Applied && result!=WorldState.Ready) return dispose(result)
            state = result
            pending = null
            done(result)
        }
        fun deliver(raw: String?) {
            if (Looper.myLooper() == ui.looper) finish(raw) else ui.post { finish(raw) }
        }
        ui.postDelayed({ finish(null) }, 5000L)
        try {
            checkNotNull(proxy).executeJavaScript(script,
                object : WebViewOutcomeReceiver<String, JavaScriptExecutionException> {
                    override fun onResult(result: String) { deliver(result) }
                    override fun onError(error: JavaScriptExecutionException) { deliver(null) }
                })
        } catch (_: RuntimeException) { finish(null) }
    }
}

// Only a contiguous run of non-interactive text of the same semantic kind
// can continue an existing protected group. Never span a capture boundary.
internal fun validInlineMember(id:Long,parent:Long,role:Semantic,prior:SourceSlot?,priorRole:Semantic?):Boolean {
    if(parent==id) return true
    return prior!=null && (role==Semantic.Prose || role==Semantic.Heading) &&
        priorRole==role && prior.protectedParent==parent && id==prior.bindingId+1
}

// Keep source whitespace and outer edges. Within a protected sentence,
// unspaced source languages can need a new word separator in the target.
// Retain at most one supplied ASCII space on its own side of each gap.
internal fun inlineResult(doc: Document, result: Result): Result {
    val slots = doc.admission.slots
    val rows = result.rows
    if (result.outcome != dev.harwbrowse.Outcome.Accepted ||
        rows.size != doc.segments.size || rows.size != slots.size) return result
    val groups = slots.groupingBy { it.protectedParent }.eachCount()
    if (groups.values.none { it > 1 }) return result
    fun withRows(values: List<Literal>) = Result(result.operation, result.digest,
        result.resolutionStamp, result.outcome, values, result.schema)
    fun gap(i: Int): Boolean = i in 1 until rows.size &&
        slots[i - 1].protectedParent == slots[i].protectedParent &&
        doc.segments[i - 1].text.lastOrNull()?.isWhitespace() == false &&
        doc.segments[i].text.firstOrNull()?.isWhitespace() == false
    val values = rows.mapIndexed { i, row ->
        if (groups[slots[i].protectedParent] == 1) return@mapIndexed row
        // Pass a bad vector through the reducer as an invalid accepted reply.
        // It still checks operation and digest before retiring a pending request.
        if (!WorldPolicy.literal(row.text)) return withRows(emptyList())
        val original = doc.segments[i].text
        val leading = if (gap(i) && row.text.startsWith(' ')) " "
            else original.takeWhile { it.isWhitespace() }
        val trailing = if (gap(i + 1) && row.text.endsWith(' ') && !rows[i + 1].text.startsWith(' ')) " "
            else original.takeLastWhile { it.isWhitespace() }
        val value = leading + row.text.trim() + trailing
        if (!WorldPolicy.literal(value)) return withRows(emptyList())
        Literal(row.id, value)
    }
    return withRows(values)
}

// Never mix page controls with article or work context. No story data is
// available in the separate, network-origin-bound UI partition.
internal fun pageScope(grant:WorldGrant, rows:List<Segment>):ScopeStore.Key {
    require(rows.isNotEmpty())
    // One foreground rendering projection can contain UI and prose as distinct
    // semantic slots. It has no persistent term/memory read or write authority.
    if(foregroundLiteralRoute(grant.route.destination.route)) {
        require(permitsSiteUi(grant))
        val b=grant.memory.binding
        return ScopeStore.Key(b.copy(scope=ScopeStore.Scope(b.scope.profile,
            ScopeStore.Kind.ForegroundPage,grant.navigation)))
    }
    val ui=setOf(Semantic.Menu,Semantic.Button,Semantic.Navigation,Semantic.Label)
    if(rows.none { it.semantic in ui }) return grant.memory
    require(rows.all { it.semantic in ui })
    val binding=grant.memory.binding
    require(permitsSiteUi(grant))
    return ScopeStore.Key(binding.copy(scope=binding.scope.copy(kind=ScopeStore.Kind.SiteUi)))
}

internal fun permitsSiteUi(g:WorldGrant)=g.memory.through==null &&
    g.memory.binding.scope.kind==ScopeStore.Kind.Site && g.memory.binding.scope.id==g.origin

// Never widen foregroundLiteralRoute: the account/Harw exceptions for
// restricted sites and mixed UI content are not direct API permissions.
internal const val DIRECT_ENDPOINT="https://api.openai.com/v1/responses"
internal fun WorldGrant.directExcerpt()=viewport!=null && !loadedDocument &&
    route.destination.route==DIRECT_ENDPOINT && permitsSiteUi(this)

internal const val PLAN_ROUTE="openai-chatgpt-plan"
internal const val PLAN_DOCUMENT_ROUTE="openai-chatgpt-document"
internal const val HARW_LOCAL_ROUTE="harw-app-local-translation"
internal fun wholeDocumentRoute(route:String?)=route==HARW_LOCAL_ROUTE || route==PLAN_DOCUMENT_ROUTE
internal fun foregroundLiteralRoute(route:String?) = route==PLAN_ROUTE || wholeDocumentRoute(route)

// Measured in physical pixels in the same window. Round inward, leave an
// additional safety margin and reject clipping or a covered page.
internal class PlanBounds private constructor(val heightPermille:Int) {
    companion object {
        fun measure(height:Int,free:Int):PlanBounds? {
            if(height<=0 || free !in 1..height) return null
            val value=(free*1000L/height).toInt()-10
            return if(value in 50..990) PlanBounds(value) else null
        }
    }
}

internal object WorldCode {
    fun expired(message: String?, generation: String) = message == "expired:$generation"

    fun confirmed(row: JSONArray, key: String) = row.length() == 2 &&
        row.opt(0) == key && row.opt(1) == true

    fun decode(raw: String,maxChars:Int=16384): JSONArray {
        require(maxChars in 1..1048576 && raw.length in 1..maxChars)
        return if (raw.startsWith('"')) JSONArray(JSONTokener(raw).nextValue() as String)
            else JSONArray(raw)
    }

    private fun entryName(key:String):String = "__harwWorldV1_"+MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}

    fun command(key: String, op: String, url: String, arg: Any, value: Any? = null,
                proof: RendererReceipt? = null): String {
        require(op in setOf("read", "check", "apply", "undo", "undoHistory"))
        val json = JSONArray().put(key).put(op).put(url).put(arg).put(value).put(proof?.evidence()).toString()
        val data = Base64.getEncoder().encodeToString(json.toByteArray())
        return "globalThis.${entryName(key)}(JSON.parse(new TextDecoder().decode(Uint8Array.from(atob('$data'),c=>c.charCodeAt(0)))))"
    }

    // No page text or URL leaves the document at installation. Only a subsequent
    // native command reads a bounded set of rendered plain blocks. A single
    // CharacterData write is the atomic unit. Inline groups are admitted whole.
    fun forNavigation(url:String,key:String,signal:String="HarwArticleSignal"):String {
        require(signal.matches(Regex("HarwArticleSignal(_[0-9a-f]{32})?")))
        val data=Base64.getEncoder().encodeToString(JSONArray().put(url).put(key).put(2).toString().toByteArray())
        return bootstrap.replace("HarwArticleSignal",signal).replace("__harwWorldV1",entryName(key)).replace("__NAV_DATA__",data)
    }

    val bootstrap = """
    (() => {
      'use strict';
      if (window !== window.top || location.protocol !== 'https:') return;
      const [target, generation, protocol=1] = JSON.parse(new TextDecoder().decode(Uint8Array.from(atob('__NAV_DATA__'),c=>c.charCodeAt(0))));
      if (location.href !== target) return;
      const doc = document, initial = location.href;
      let dead = false, plan = null, ceiling = 0, viewport = null;
      let directLayout = false, scanTruncated = false, nativeFormat = false;
      const richFlow = () => wholeDocument() || nativeFormat && (directLayout || ceiling>0);
      const wholeDocument = () => ceiling === -1 || ceiling === -2;
      const inventory = () => ceiling === -2;
      function frame() {
        const v=window.visualViewport;
        if (!v || v.scale!==1 || v.offsetTop!==0 || v.offsetLeft!==0 ||
            v.height<=0 || v.width<=0 || doc.visibilityState!=='visible') return null;
        return JSON.stringify([scrollX,scrollY,innerWidth,innerHeight,v.width,v.height]);
      }
      const expire = () => {
        if (dead) return;
        const old = plan || {key:generation};
        dead = true;
        plan = null;
        old.observer?.disconnect();
        globalThis.HarwArticleSignal.postMessage('expired:' + old.key);
      };
      const moved = () => { if(ceiling && !wholeDocument() && !plan?.applied) expire(); };
      for (const event of ['pagehide','popstate','hashchange']) {
        window.addEventListener(event, expire, {once:true, capture:true});
      }
      // pushState / replaceState may keep exactly the same URL and glyphs.
      // Chromium exposes these events in the isolated world. Android checks
      // the native history index independently when it can observe a change.
      window.navigation?.addEventListener('currententrychange',()=>{
        if(plan || location.href!==initial) expire();
      },{capture:true});
      const deny = 'form,input,textarea,select,option,label,output,datalist,[form],script,style,noscript,template,iframe,frame,object,embed,svg,math,canvas,dialog,fieldset,code,pre,ruby,[data-sensitive],[aria-live],[disabled],[hidden],[inert],[contenteditable],[aria-hidden],[translate=no],[data-private],[autocomplete],[tabindex],[aria-modal=true],[role=textbox],[role=searchbox],[role=combobox],[role=spinbutton]';
      // Many reading pages render a synopsis or chapter as a text container
      // with BR separators instead of separate P nodes. Admit only simple
      // normal-flow textual containers, never a generic arbitrary subtree.
      function simpleFlowBlock(p) {
        return richFlow() && p?.matches('div,section,blockquote,li,dd') &&
          (wholeDocument() || p.closest('main,article,[role=main],[role=article]')) &&
          Array.from(p.childNodes).some(n=>n.nodeType===3 && n.data.trim() || n.nodeType===1 && n.matches('br')) &&
          Array.from(p.children).every(c=>c.matches('a[href],strong,em,b,i,span,small,abbr,sub,sup,br,wbr,ruby'));
      }
      function role(p) {
        if (!p || (!wholeDocument() && p.matches('[aria-label],[aria-labelledby]'))) return null;
        if (!p.closest('a,button')) {
          if (p.matches('p') || simpleFlowBlock(p)) return 'p';
          if (p.matches('h1,h2,h3,h4,h5,h6')) return 'h';
          if (p.matches('article footnote,article aside > small,main aside > small')) return 'note';
        }
        if (p.closest('p,h1,h2,h3,h4,h5,h6')) return null;
        if ((wholeDocument()?p.matches('button'):p.matches('button[type="button"]')) && !p.form && !p.hasAttribute('form') &&
            (wholeDocument() || p.closest('nav,menu,header,footer'))) return 'button';
        if (p.matches('a[href],menu > li') && !p.closest('button'))
          return p.closest('menu') ? 'menu' : p.closest('nav,header,footer') ? 'nav' :
            ceiling && (wholeDocument() || p.closest('main,article,[role=main],[role=article]')) ? 'label' : null;
        // For the reviewed foreground dialect, a leaf block in a semantic
        // content region is prose even if a site uses div/list markup.
        if (ceiling && p.matches('div,li,dt,dd,span') && !p.children.length &&
            !p.closest('a,button') && (wholeDocument() || p.closest('main,article,[role=main],[role=article]')))
          return wholeDocument() && p.matches('span,dt,dd') ? 'label' : 'p';
        return null;
      }
      // Keep incidental HTML indentation in the isolated document. The native
      // command sees exactly the same inner literal on review, check and undo.
      // Raw before-images are still compared independently before every write.
      function edges(node,block) {
        const p=node.parentElement;
        if (!p || p.childNodes.length!==1 || block ||
            !(directLayout && !ceiling || nativeFormat && ceiling!==0) ||
            !p.matches('p,h1,h2,h3,h4,h5,h6') || !/[\n\r\t]/.test(node.data)) return null;
        const style=getComputedStyle(p);
        if (style.display!=='block' || style.whiteSpace!=='normal') return null;
        const left=node.data.match(/^[ \t\r\n]*/)[0];
        const right=node.data.match(/[ \t\r\n]*$/)[0];
        const stop=node.length-right.length;
        if (stop<=left.length) return null;
        return {left,right,source:node.data.slice(left.length,stop)};
      }
      // Only normal-flow, already laid out boxes outside the viewport qualify.
      // Do not move the viewport, inspect frames, or force lazy content to render.
      function visible(node,block=null) {
        if (node.length>1024) return false;
        const p = node.parentElement;
        const layout=edges(node,block);
        const source=layout ? layout.source : node.data;
        if (!p || (!block && p.childNodes.length !== 1) || p.isContentEditable || p.closest(deny) ||
            (block ? ((richFlow()?!block.contains(p):p!==block && p.parentElement!==block) || !role(block) ||
                (!wholeDocument() && p.matches('[aria-label],[aria-labelledby]'))) : !role(p)) ||
            !source.trim() ||
            /[<@>\u0000-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]|(?:\d[ -]?){4}|[a-z0-9_-]{32}|password|passcode|secret|token|credential|otp|iban|credit card|https?:\/\//i.test(source)) return false;
        const clips = [];
        // Hit-testing the text box alone does not prove visible glyphs.
        const opaque = color => !color || /^rgb\([0-9., ]+\)$/.test(color) ||
          (/^(?:color|oklab|oklch|lab|lch)\(/.test(color) && !color.includes('/') && !color.includes('none'));
        let depth = 0;
        for (let a = p; a; a = a.parentElement) {
          if (++depth > 32) return false;
          if (a.hasAttribute('role') && !a.matches('main[role="main"],article[role="article"],nav[role="navigation"],aside[role="complementary"]')) return false;
          const s = getComputedStyle(a);
          if (s.display === 'none' || s.visibility !== 'visible' || s.opacity !== '1' ||
              s.contentVisibility === 'hidden' || s.clipPath !== 'none' || s.filter !== 'none' ||
              !opaque(s.color) || !opaque(s.webkitTextFillColor) || s.clip!=='auto' ||
              (s.maskImage && s.maskImage!=='none') || (s.webkitMaskImage && s.webkitMaskImage!=='none') ||
              parseFloat(s.fontSize) < 8 || s.webkitTextSecurity && s.webkitTextSecurity !== 'none') return false;
          if (a!==doc.documentElement && a!==doc.body && s.display!=='inline' &&
              (s.overflowX!=='visible' || s.overflowY!=='visible' || s.contain.includes('paint'))) {
            const box=a.getBoundingClientRect();
            clips.push({box,x:s.overflowX!=='visible'||s.contain.includes('paint'),
              y:s.overflowY!=='visible'||s.contain.includes('paint')});
          }
        }
        const range = doc.createRange();
        if (layout) {
          range.setStart(node,layout.left.length);
          range.setEnd(node,node.length-layout.right.length);
        } else range.selectNodeContents(node);
        const boxes = Array.from(range.getClientRects());
        if (!boxes.length || boxes.length>80) return false;
        for (const b of boxes) {
          if (!(b.width>0 && b.height>0)) return false;
          // A page grant permits reflow, never moving a frozen source into a
          // hidden container. Revalidate its current box without scrolling.
          if (clips.some(({box,x,y})=>
              (x && (b.left<box.left-0.5 || b.right>box.right+0.5)) ||
              (y && (b.top<box.top-0.5 || b.bottom>box.bottom+0.5))))return false;
          if (!(b.left>=0 && b.right<=innerWidth &&
                b.top+scrollY>=0 && b.bottom+scrollY<=doc.documentElement.scrollHeight+1)) return false;
          if (ceiling>0) {
            const v=window.visualViewport;
            if (!v || frame()!==viewport || b.top<0 || b.bottom>Math.min(v.height,innerHeight)*ceiling/1000 ||
                b.right>v.width || b.width<1 || b.height<1) return false;
            const dx=Math.min(1,b.width/4), dy=Math.min(1,b.height/4);
            for(const x of [b.left+dx,(b.left+b.right)/2,b.right-dx])
              for(const y of [b.top+dy,(b.top+b.bottom)/2,b.bottom-dy])
                if(doc.elementFromPoint(x,y)!==p) return false;
          }
          const top=Math.max(0,b.top), bottom=Math.min(innerHeight,b.bottom);
          if (bottom>top && (!wholeDocument() || bottom-top>=1)) {
            const hit=doc.elementFromPoint(b.left+b.width/2,(top+bottom)/2);
            if(hit!==p && !(wholeDocument() && hit && block && block.contains(hit) && hit.contains(p))) return false;
          } else {
            for(let a=p;a && a!==doc.documentElement;a=a.parentElement) {
              const style=getComputedStyle(a);
              if (!['static','relative'].includes(style.position) || style.transform!=='none' ||
                  style.overflowX!=='visible' || style.overflowY!=='visible' ||
                  style.contentVisibility!=='visible' || style.contain!=='none' ||
                  style.maskImage && style.maskImage!=='none') return false;
            }
          }
        }
        return true;
      }
      function queue(width) {
        const walker=doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
        const near=[], later=[], flowCache=new WeakMap(), BREAK=Symbol('line-break');
        let scanned=0;
        for(;scanned<4096;scanned++) {
          const node=walker.nextNode();
          if(!node) break;
          // Treat a one-level text wrapper inside an existing eligible control
          // as part of that control. No added target, selector or action.
          const outer=node.parentElement?.closest('p,a[href],button,menu > li');
          let structural=node.parentElement?.closest('p,h1,h2,h3,h4,h5,h6');
          if(!structural && richFlow()) {
            for(let candidate=node.parentElement;candidate && candidate!==doc.body;candidate=candidate.parentElement)
              if(simpleFlowBlock(candidate)) {structural=candidate;break;}
          }
          const root=structural || outer;
          const block=root && (root.childNodes.length>1 || root!==node.parentElement) ? root : null;
          let members=[node];
          if(block) {
            const semantic=role(block);
            if(!semantic || block.closest(deny)) continue;
            if(block.childNodes.length>(wholeDocument()?512:17)) {
              if(inventory() || nativeFormat)scanTruncated=true;
              continue;
            }
            // Keep structural whitespace and BR elements in place. A BR is a
            // safe group boundary, not a literal or something for the model to
            // reproduce. Never span a line break within a protected inline run.
            const inline=semantic==='p' || ceiling && semantic==='h' ? 'a[href],strong,em,b,i,span' : 'strong,em,b,i,span';
            const ui=semantic==='nav'||semantic==='menu'||semantic==='button'||semantic==='label';
            const sensitive=/(?:\d[ -]?){4}|[a-z0-9_-]{32}|password|passcode|secret|token|credential|otp|iban|credit card|https?:\/\//i;
            if(wholeDocument() || richFlow() && (semantic==='p' || semantic==='h')) {
              let runs=flowCache.get(block);
              if(runs===undefined) {
                const children=[];
                let overflow=false;
                function inlineLeaves(c,depth) {
                  if(children.length>=1024 || depth>5){overflow=true;return;}
                  if(c.nodeType===3){children.push(c);return;}
                  if(c.nodeType===8)return; // A comment is never a literal.
                  if(c.nodeType!==1){children.push(null);return;}
                  // Keep pronunciation and base text together in the original
                  // DOM. No rt/rp, title or hidden reading is provider input.
                  if(c.matches('ruby') && !ui && !c.matches('[data-private],[data-sensitive],[hidden],[contenteditable]') &&
                      !c.querySelector(deny)) {
                    children.push(BREAK);
                    scanTruncated=true;
                    return;
                  }
                  if(ui && c.matches('svg,img'))return;
                  if(c.matches('br,wbr') && !c.matches(deny)) {
                    if(c.matches('br'))children.push(BREAK);
                    return;
                  }
                  if(c.matches(deny)||!c.matches(inline+',small,abbr,sub,sup')){children.push(null);return;}
                  for(const child of c.childNodes)inlineLeaves(child,depth+1);
                }
                for(const child of block.childNodes)inlineLeaves(child,0);
                if(overflow){scanTruncated=true;runs=null;}
                else if(children.some(n=>n===null)){if(nativeFormat)scanTruncated=true;runs=null;}
                else {
                  // Reject sensitive data anywhere in the enclosing textual
                  // block; a structural break cannot launder a private word.
                  const whole=children.map(n=>n===BREAK?' ':n.data).join('');
                  if(whole.length>131072){scanTruncated=true;runs=null;}
                  else if(sensitive.test(whole))runs=null;
                  else {
                    runs=[];
                    let line=[];
                    function flush(){
                      const text=line.filter(n=>n.data.trim().length>0);
                      if(text.length && (text.length>width || line.map(n=>n.data).join('').length>4096 ||
                          text.some(n=>n.length>1024)))scanTruncated=true;
                      else if(text.length && !sensitive.test(text.map(n=>n.data.trim()).join('')) &&
                          ((semantic==='p'||semantic==='h')||text.length===1))runs.push(text);
                      line=[];
                    }
                    for(const child of children){if(child===BREAK)flush();else line.push(child);}
                    flush();
                    if(ui && runs.length!==1)runs=null;
                  }
                }
                flowCache.set(block,runs);
              }
              members=runs?.find(line=>line[0]===node);
              if(!members)continue;
            } else {
              const children=Array.from(block.childNodes).filter(c=>!(ceiling && ui && c.nodeType===1 &&
                c.matches('svg,img') && !c.matches('[aria-label],[aria-labelledby]'))).map(c=>c.nodeType===3 ? c :
                c.nodeType===1 && c.matches(inline) && !c.matches('[aria-label],[aria-labelledby]') &&
                  c.childNodes.length===1 && c.firstChild.nodeType===3 ? c.firstChild : null);
              if(children.some(n=>!n || n.length>1024))continue;
              members=children.filter(n=>n.data.trim().length>0);
              if(members[0]!==node || members.length>width ||
                  (semantic!=='p' && semantic!=='h' && members.length!==1)) continue;
              const whole=children.map(n=>n.data).join('');
              const joined=members.map(n=>n.data.trim()).join('');
              if(whole.length>4096 || sensitive.test(whole) || sensitive.test(joined)) continue;
            }
          }
          if(members.some(n=>!visible(n,block))) continue;
          // The one-shot document goes to the compiler in reading order even
          // if the reader opened the sheet halfway through a chapter.
          if(inventory()) { near.push({members,block}); continue; }
          const range=doc.createRange();
          range.selectNodeContents(node);
          const bounds=range.getBoundingClientRect();
          const bucket=bounds.bottom>0 && bounds.top<innerHeight ? near : later;
          bucket.push({members,block});
        }
        if(wholeDocument() || nativeFormat) scanTruncated=scanTruncated || (scanned===4096 && walker.nextNode()!==null);
        // Only excerpt/continuation queues prioritize the viewport. Once
        // assigned, slot IDs survive scrolling and translation reflow.
        let first=1;
        return near.concat(later).map(group=>{
          const id=first;
          first+=group.members.length;
          return {...group,id,originalKind:role(group.block||group.members[0].parentElement),
            original:group.members.map(n=>({raw:n.data,parent:n.parentElement}))};
        });
      }
      // Presentation attributes are not document authority. Range/layout and
      // semantic/visibility checks are rerun before a frozen document effect.
      // All structural, CharacterData and privacy/role attribute mutations
      // remain revoking, including ABA changes of captured text.
      const watchesFrozenGroups = () => inventory() || nativeFormat && directLayout;
      const tracksAncestry = () => watchesFrozenGroups() || nativeFormat && ceiling>0;
      function unsafeRecords(records) {
        return records.some(r=>{
          if(!tracksAncestry())return true;
          // Moving a whole paragraph leaves the literal and its immediate
          // parent unchanged. Reject removal anywhere on its captured path,
          // including remove/reinsert, but ignore unrelated sibling churn.
          if(r.type==='childList' && plan?.ancestors.has(r.target) && !plan.roots.has(r.target))
            return Array.from(r.removedNodes).some(n=>plan.roots.has(n)||plan.ancestors.has(n));
          // A viewport approval also depends on the measured presentation.
          return ceiling>0 || r.type!=='attributes' || !['class','style'].includes(r.attributeName);
        });
      }
      function activeSensitive() {
        return doc.activeElement?.closest('input,textarea,select,[contenteditable],[role=textbox],[role=searchbox],[role=combobox],[role=spinbutton]') ||
          Array.from(doc.querySelectorAll('dialog[open],[aria-modal=true]')).some(e=>{
            const r=e.getBoundingClientRect(),s=getComputedStyle(e);
            return s.display!=='none' && s.visibility==='visible' && r.width>0 && r.height>0 && r.bottom>0 && r.top<innerHeight;
          });
      }
      function run([key, op, url, arg, after, proof]) {
        // Native captures require an ordered manifest and a fresh command ID.
        // The ID is a correlation value, never consent or route authority.
        const ticket = Array.isArray(proof) && proof.length===2 && typeof proof[0]==='string' &&
          /^[a-f0-9-]{36}$/.test(proof[0]) ? proof[0] : null;
        const reject = () => ticket ? [key,false,ticket] : [key,false];
        if (dead && op !== 'read') return reject();
        if (dead || doc !== document || window !== window.top || initial !== url ||
            location.href !== url || doc.visibilityState !== 'visible' || doc.designMode !== 'off') return [];
        if (op === 'read' && doc.body) {
          if (key!==generation) return [];
          const [start,limit,anchor,bound,allowUi,layout=false,format=1]=arg;
          if (format!==protocol || (format!==1 && format!==2) || (plan && plan.format!==format)) return [];
          if (typeof allowUi!=='boolean' || !Number.isInteger(bound) || (ceiling && !(wholeDocument() && !inventory() && bound===-1)) ||
              typeof layout!=='boolean' || (layout && (bound!==0 || !allowUi)) ||
              (plan && layout!==directLayout)) return [];
          directLayout=layout;
          nativeFormat=format===2;
          if (bound!==0) {
            if (bound!==-1 && bound!==-2 && (plan || start || anchor || bound<50 || bound>990)) return [];
            if(bound===-2 && (plan || start || anchor || limit!==512)) return [];
            if (bound===-1 && (start || (!plan && anchor))) return [];
            // Public foreground literal admission is per visible node, not per
            // page. An unrelated search box, hidden form or iframe must not
            // suppress the content IR. Never capture fields, frames or private
            // ancestry; an active form/modal is still a hard stop.
            if (activeSensitive()) return [];
            if(!plan) {
              viewport=frame();
              if(!viewport) return [];
              ceiling=bound;
              if(!wholeDocument()) {
                for(const source of [window,window.visualViewport])
                  for(const event of ['resize','scroll'])
                    source.addEventListener(event, moved, {once:true,capture:true});
                doc.addEventListener('visibilitychange',moved,{once:true,capture:true});
              }
            }
          }
          if (plan ? (!plan.applied || plan.key!==key || plan.anchor!==anchor ||
              unsafeRecords(plan.observer.takeRecords()) || (!wholeDocument() && plan.history.length+plan.nodes.length>=64))
              : anchor!==0) return [];
          if (!ceiling && doc.querySelector('input[type=password],input[autocomplete],textarea,[contenteditable],[role="textbox"],[role="searchbox"],[role="combobox"],[role="spinbutton"]')) return [];
          const ordered=plan ? plan.ordered : queue(limit);
          const nodes=[], rows=[];
          let ordinal=0, size=0;
          for (const {members,block,id,original,originalKind} of ordered) {
            if (id<=anchor) continue;
            if((wholeDocument() || watchesFrozenGroups()) && members.some((n,i)=>n.data!==original[i].raw || n.parentElement!==original[i].parent || !n.isConnected)) return [];
            if(members.some(n=>!visible(n,block))) { if(wholeDocument()) return []; else continue; }
            const kind=role(block || members[0].parentElement);
            if((wholeDocument() || watchesFrozenGroups()) && kind!==originalKind) return [];
            const ui=k=>k==='nav'||k==='menu'||k==='button'||k==='label';
            if (!kind || (!allowUi && (ui(kind) || bound>0 &&
                members.some(n=>n.parentElement.closest('nav,menu,header,footer,[role=navigation],[role=menu],[role=toolbar]')))) ||
                ordinal++<start) continue;
            const count=members.length;
            if (id+count-1>4096 || nodes.length+count>limit ||
                (wholeDocument() && (plan?plan.history.length+plan.nodes.length:0)+nodes.length+count>512) ||
                (size+=members.reduce((sum,n)=>sum+(inventory()?new TextEncoder().encode(n.data).length:n.length),0))>(inventory()?131072:4096)) break;
            if (!ceiling && nodes.length && ui(nodes[0].kind)!==ui(kind)) break;
            for(const [offset,node] of members.entries()) {
              const parent=node.parentElement;
              const padding=edges(node,block);
              const source=padding ? padding.source : node.data;
              nodes.push({node,parent,kind,block,id:id+offset,group:id,size:parent.childNodes.length,padding,
                source,wire:source,raw:node.data,expected:node.data});
              rows.push([source,id+offset,kind,id]);
            }
          }
          const capture=(values,more)=>nativeFormat ? [key,values,ceiling,more,scanTruncated] :
            [key,values,ceiling,scanTruncated||more];
          if (!nodes.length) {
            const empty=capture([],ordered.some(group=>group.id>anchor));
            // An empty, never-bound local review is not consumed. Native can
            // request a fresh, explicitly measured review after the user scrolls.
            if (!plan && ceiling>0) { ceiling=0; viewport=null; }
            return empty;
          }
          const history=plan ? plan.history.concat(plan.nodes) : [];
          const observer=plan ? plan.observer : new MutationObserver(records=>{if(unsafeRecords(records))expire();});
          const roots=new Set(), ancestors=new Set();
          if (ceiling || watchesFrozenGroups()) {
            // Freeze the captured groups, not an unrelated carousel or banner.
            // Before send/apply, every source, parent, role and visible box is
            // independently revalidated against the native document lease.
            const watched=directLayout ? ordered.map(g=>g.block||g.members[0].parentElement)
              : nodes.map(item=>item.block||item.parent);
            for(const group of watched) {
              if (!group || roots.has(group))continue;
              roots.add(group);
              observer.observe(group,{subtree:true,characterData:true,childList:true,attributes:true});
              for(let a=group.parentElement;a;a=a.parentElement) ancestors.add(a);
            }
            if(tracksAncestry())ancestors.add(doc);
            for(const a of ancestors) if(!roots.has(a))
              observer.observe(a,{attributes:true,childList:tracksAncestry()});
          } else observer.observe(doc,{subtree:true,characterData:true,childList:true,attributes:true});
          plan={key,format,nodes,ordered,history,roots,ancestors,previous:anchor,anchor:rows[rows.length-1][1],observer,applied:false};
          return capture(rows,ordered.some(group=>group.id>plan.anchor));
        }
        if (plan?.format===2 || proof!=null) {
          if (!ticket || plan?.format!==2 || !Array.isArray(proof[1])) return reject();
          const manifest = op==='undoHistory' ? plan.history :
            op==='undo' ? plan.history.concat(plan.nodes) : plan.nodes;
          if (proof[1].length!==manifest.length || manifest.some((slot,i)=>{
            const row=proof[1][i];
            return !Array.isArray(row) || row.length!==3 ||
              row[0]!==slot.id || row[1]!==slot.group || row[2]!==slot.kind;
          })) return reject();
        }
        if (op==='undoHistory') {
          if (!plan || plan.key!==key || plan.applied || plan.previous!==arg ||
              !plan.history.length || unsafeRecords(plan.observer.takeRecords())) return reject();
          plan.nodes=plan.history;
          plan.history=[];
          plan.applied=true;
          op='undo';
          arg=plan.nodes.map(item=>item.wire);
          after=plan.nodes.map(item=>item.source);
        }
        const x=plan, undo=op==='undo';
        if (!x || key!==x.key || x.applied!==undo || !Array.isArray(arg) ||
            arg.length!==x.nodes.length || unsafeRecords(x.observer.takeRecords()) ||
            (!undo && (activeSensitive() || directLayout && doc.querySelector('input[type=password],input[autocomplete],textarea,[contenteditable],[role=textbox],[role=searchbox],[role=combobox],[role=spinbutton]')))) return reject();
        for (const [i,x] of plan.nodes.entries()) {
          if (x.node.ownerDocument!==doc || !x.node.isConnected || x.node.parentElement !== x.parent ||
              x.parent.childNodes.length!==x.size || x.node.data !== x.expected || arg[i]!==x.wire ||
              (!undo && x.padding && edges(x.node,x.block)?.source!==x.source) ||
              (!undo && (role(x.block||x.parent)!==x.kind || !visible(x.node,x.block)))) return reject();
        }
        if (op === 'check') return ticket ? [key,true,ticket] : [key,true];
        if ((!undo && op!=='apply') || !Array.isArray(after) || after.length!==x.nodes.length ||
            after.some((v,i)=>typeof v!=='string' || !v.trim() || v.length>1024 ||
              /[<>\u0000-\u001f\u007f]/.test(v) || (undo && v!==x.nodes[i].source))) return reject();
        // Older nodes remain in this isolated document only. Undo all sections
        // in one synchronous turn, including nodes that have scrolled away.
        if (undo) {
          for (const item of x.history) {
            if (!item.node.isConnected || item.node.ownerDocument!==doc ||
                item.node.parentElement!==item.parent || item.parent.childNodes.length!==item.size ||
                item.node.data!==item.expected) return reject();
          }
          after=x.history.map(item=>item.source).concat(after);
          x.nodes=x.history.concat(x.nodes);
        }
        // Undo may only restore our own exact captured raw node. Neither a
        // provider nor a caller may supply control characters or edge padding.
        const rendered=x.nodes.map((slot,i)=>undo ? slot.raw : slot.padding ?
            slot.padding.left+after[i]+slot.padding.right : after[i]);
        if (rendered.some(v=>v.length>1024)) return reject();
        // Text.data resets live range offsets. Preserve only endpoints in
        // this projection. Neither the selection nor its contents leave WebView.
        const selected=doc.getSelection();
        const remap=(node,offset,edge)=>{
          const index=x.nodes.findIndex(s=>s.node===node);
          if(index<0)return null;
          const old=x.nodes[index].expected, next=rendered[index];
          if(old===next)return null;
          const prior=x.nodes[index][edge];
          if(undo && prior && prior.mapped===offset)return prior.offset;
          let mapped=offset===old.length?next.length:Math.min(offset,next.length);
          if(mapped && mapped<next.length && next.charCodeAt(mapped)>=0xdc00 && next.charCodeAt(mapped)<=0xdfff) mapped--;
          if(!undo) x.nodes[index][edge]={offset,mapped};
          return mapped;
        };
        const selection=selected?.rangeCount===1 ? {
          a:selected.anchorNode,b:selected.focusNode,ao:selected.anchorOffset,bo:selected.focusOffset
        } : null;
        const am=selection && remap(selection.a,selection.ao,'base'), bm=selection && remap(selection.b,selection.bo,'focus');
        function keepSelection() {
          if(!selection || (am===null && bm===null) || !selection.a?.isConnected || !selection.b?.isConnected)return;
          try {
            selected.setBaseAndExtent(selection.a,am??selection.ao,selection.b,bm??selection.bo);
          } catch (_) { /* Selection is advisory; never replay a DOM write. */ }
        }
        // Validate the complete vector before the first synchronous character-data write.
        // Read the actual values back in this turn. A queued JavaScript call
        // alone is not success. A write failure with uncertain rollback is a
        // terminal error, never a definite negative acknowledgement or a retry.
        function write(x,after) { x.node.data = after; }
        const actual=[];
        try {
          // A proper name can already be correct in the target language.
          // Avoid unnecessary CharacterData mutations or selection changes.
          x.nodes.forEach((slot,i)=>{ if(slot.expected!==rendered[i])write(slot,rendered[i]); });
          for(const [i,slot] of x.nodes.entries()) {
            const value=slot.node.data;
            if(!slot.node.isConnected || slot.node.ownerDocument!==doc ||
                slot.node.parentElement!==slot.parent || value!==rendered[i])throw Error('source changed');
            const padding=slot.padding;
            actual.push(padding ? value.slice(padding.left.length,value.length-padding.right.length) : value);
          }
          if(actual.some((text,i)=>text!==after[i]))throw Error('readback mismatch');
        } catch (failure) {
          for(const slot of x.nodes) {
            try { if(slot.node.parentElement===slot.parent && slot.node.data!==slot.expected)write(slot,slot.expected); }
            catch (_) { /* Unknown; the native owner must retire this command. */ }
          }
          expire();
          throw failure;
        }
        x.observer.takeRecords();
        x.nodes.forEach((slot,i)=>{slot.expected=rendered[i];slot.wire=actual[i];});
        x.applied=true;
        keepSelection();
        if (undo) { x.observer.disconnect(); plan = null; dead = true; }
        return ticket ? [key,true,ticket,actual] : [key,true];
      }
      Object.defineProperty(globalThis, '__harwWorldV1', {value:data => JSON.stringify(run(data))});
      globalThis.HarwArticleSignal.postMessage('ready:' + generation);
    })();
    """.trimIndent()
}
