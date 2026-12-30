package dev.harwbrowse

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.harwbrowse.translation.*
import dev.harwbrowse.translation.Result
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first

private val articleWorker=Semaphore(1)

internal enum class PageRunOutcome {
    NoEligibleText,
    Applied,
    Excerpt,
    Partial,
    RequestLimitReached,
    ReviewWindowExpired,
    MoreTextUnavailable,
    Interrupted,
    Unconfirmed
}

// No content, URLs or provider identifiers. Reconstruct the same notice on
// reopening the page controls from the original approval and renderer receipt.
internal fun pageTextCoverage(confirmed:Int,changed:Int):String {
    require(confirmed in 0..512 && changed in 0..confirmed)
    return when {
        confirmed==0 -> "Noch keine bestätigte Textänderung."
        changed==0 -> "Text unverändert · $confirmed Textstellen geprüft."
        else -> "$changed von $confirmed geprüften Textstellen geändert."
    }
}

internal fun PageRunOutcome.notice(confirmed:Int,changed:Int,requests:Int):String {
    if(this==PageRunOutcome.NoEligibleText) return "Keine geeigneten Texte gefunden."
    val counts=pageTextCoverage(confirmed,changed)+" Anfragen · $requests."
    val suffix=when(this) {
        PageRunOutcome.Applied,PageRunOutcome.NoEligibleText -> ""
        PageRunOutcome.Excerpt -> " Nur der bestätigte sichtbare Ausschnitt wurde bearbeitet."
        PageRunOutcome.Partial -> " Geschützte oder zu lange Textgruppen bleiben im Original."
        PageRunOutcome.RequestLimitReached -> " Anfragelimit erreicht. Weitere Texte bleiben im Original."
        PageRunOutcome.ReviewWindowExpired -> " Seitenfreigabe abgelaufen. Weitere Texte bleiben im Original."
        PageRunOutcome.MoreTextUnavailable -> " Weitere Texte waren nicht zugänglich."
        PageRunOutcome.Interrupted -> " Angehalten. Keine automatische Fortsetzung."
        PageRunOutcome.Unconfirmed -> " Letzte Anfrage unbestätigt. Keine automatische Wiederholung."
    }
    return counts+suffix+if(requests>0 && (changed==0 || this==PageRunOutcome.Unconfirmed ||
            this==PageRunOutcome.Interrupted || this==PageRunOutcome.ReviewWindowExpired))
        " Bereits gesendete Anfragen können Kosten verursachen." else ""
}

private suspend fun transition(start:((WorldState)->Unit)->Unit):WorldState {
    val completed=CompletableDeferred<WorldState>()
    start { completed.complete(it) }
    return completed.await()
}

// One user-approved direct session. Never promotes this grant to a peer job,
// another page, a background fetch or a new provider.
internal class PageRun(
    private val tab:Tab, private val bridge:IsolatedWorldArticleBridge,
    private val permit:ArticleApproval, private val key:String,
    private val unchanged:()->Boolean,
    private val transport:(String,String,()->Unit)->String=Standalone::guardedPost
) {
    private val grant=permit.initial
    private val allowance=PageAllowance(grant.surface,grant.url,grant.route,SystemClock::elapsedRealtime)
    private val stopped=java.util.concurrent.atomic.AtomicBoolean()
    private val until=SystemClock.elapsedRealtime()+PageAllowance.DURATION

    fun stop() {
        stopped.set(true)
        allowance.stop()
        permit.stopSending()
    }

    private fun valid()=!stopped.get() && allowance.active() && unchanged() &&
        tab.sheet && tab.permission===permit && tab.article===bridge && permit.onScreen(tab) &&
        tab.slot===grant.surface && tab.currentArticle(grant.url) && permit.live(tab.slot)==grant

    suspend fun run(local:PageTermCheck?=null,approved:Pair<Document,Preview>?=null,
                    progress:(String)->Unit): PageRunOutcome {
        try {
            return execute(local,approved,progress).also(permit::finish)
        } catch(e:CancellationException) {
            permit.finish(interruption())
            throw e
        } catch(e:Exception) {
            permit.finish(PageRunOutcome.Unconfirmed)
            throw e
        }
    }

    private suspend fun execute(local:PageTermCheck?,approved:Pair<Document,Preview>?,progress:(String)->Unit):PageRunOutcome {
        check(valid())
        val batch=DirectPageProtocol.width(grant.route.destination.model)
        // An excerpt must already have been rendered by the native review.
        // A second capture would not be the text the reader just approved.
        check(grant.directExcerpt()==(approved!=null))
        var state=if(approved==null) transition { bridge.capture(0,batch,it) }
            else {
                check(bridge.ownsOriginal(approved.first) && bridge.sections==0)
                WorldState.Review
            }
        if(state==WorldState.Ready && valid() && tab.releaseEmpty(bridge)) return PageRunOutcome.NoEligibleText
        while(valid() && state==WorldState.Review) {
            currentCoroutineContext().ensureActive()
            // review() creates a fresh identity each time. The local check
            // must use the *same* preview as the existing transport.
            val pair=approved ?: local?.let {checkNotNull(bridge.reviewedPage())}
            val shown=pair?.second ?: checkNotNull(bridge.review())
            check(allowance.issue(tab.slot,tab.address,shown))
            progress(if(approved!=null) "Bestätigter Ausschnitt wird übersetzt …"
                else "Übersetzungsanfrage "+(bridge.sections+1)+" von höchstens "+PageAllowance.MAX+" …")
            val response=send(shown)
            check(valid() && bridge.receive(response)==Phase.Ready)
            val change=checkNotNull(bridge.preview())
            check(valid())
            val result=transition {bridge.applyReviewed(change,it)}
            check(valid() && result==WorldState.Applied)
            check(allowance.acknowledge(shown,permit.acknowledgeWrite(shown,bridge.sections,bridge.lastNode)))
            if(local!=null && pair!=null) {
                // No local record, match or correction enters the provider
                // request or DOM. Ignore a revoked check without retrying.
                local.acknowledged(grant,pair.first,change,bridge.sections)
            }
            if(approved!=null) return PageRunOutcome.Excerpt
            if(bridge.sections>=PageAllowance.MAX || !bridge.moreInQueue) break
            // Wait for browser layout after a text change. No scroll, click,
            // navigation or fetch is generated by this loop.
            delay(100)
            if(!valid()) return interruption()
            val scroll=tab.viewportGesture
            state=transition {bridge.nextVisible(it)}
            var lastScroll=scroll
            while(state==WorldState.Applied && bridge.moreInQueue && valid()) {
                // A newly visible batch is eligible only inside the same short
                // page grant. No polling, background listener or automatic crawl.
                progress(pageTextCoverage(bridge.confirmedTextCount,bridge.changedTextCount)+" Zum Fortsetzen nach unten scrollen.")
                val remaining=until-SystemClock.elapsedRealtime()
                if(remaining<=0L) return PageRunOutcome.ReviewWindowExpired
                if(!tab.view.canScrollVertically(1)) return PageRunOutcome.MoreTextUnavailable
                lastScroll=withTimeoutOrNull(remaining) {
                    snapshotFlow {tab.viewportGesture}.first {it>lastScroll}
                } ?: return PageRunOutcome.ReviewWindowExpired
                delay(350)
                if(!valid()) return interruption()
                state=transition {bridge.nextVisible(it)}
            }
        }
        if (!valid()) return interruption()
        check(bridge.state == WorldState.Applied)
        return if (bridge.sections >= PageAllowance.MAX && bridge.moreInQueue)
            PageRunOutcome.RequestLimitReached
        else if(bridge.partial) PageRunOutcome.Partial else PageRunOutcome.Applied
    }

    private fun interruption(): PageRunOutcome =
        if (SystemClock.elapsedRealtime() >= until) PageRunOutcome.ReviewWindowExpired
        else PageRunOutcome.Interrupted

    // Allocate the worker first. Revalidate the exact prepared DOM twice on
    // the UI thread, then spend a 250 ms single-use permit at transport entry.
    private suspend fun send(shown:Preview):Result {
        check(articleWorker.tryAcquire())
        val deadline=minOf(until,SystemClock.elapsedRealtime()+4000L)
        try {
            return withContext(Dispatchers.IO) {
                val worker=coroutineContext.job
                val handoff=CompletableFuture<()->Result>()
                check(Handler(Looper.getMainLooper()).post {
                    fun current()=worker.isActive && !handoff.isDone &&
                        SystemClock.elapsedRealtime()<deadline && valid()
                    if(!current()) handoff.cancel(false)
                    else bridge.approveAndDispatch(shown,{request->
                        check(current())
                        val call=permit.bind(request,shown,key,grant.surface,{
                            worker.isActive && !stopped.get() && SystemClock.elapsedRealtime()<until
                        },transport)
                        check(handoff.complete(call))
                    },{handoff.cancel(false)})
                })
                try {
                    val remaining=deadline-SystemClock.elapsedRealtime()
                    check(remaining>0)
                    val call=handoff.get(remaining,TimeUnit.MILLISECONDS)
                    check(SystemClock.elapsedRealtime()<deadline)
                    call()
                } finally {handoff.cancel(false)}
            }
        } finally {articleWorker.release()}
    }
}
