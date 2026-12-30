package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class DirectExcerptTest {
    private val slot=EngineSlot("window",3,7)
    private val origin="https://reading.example.org"
    private val url="$origin/page"
    private val viewport=PageWindow(0,16,390,720,0,12,376)
    private val model=DirectPageProtocol.STRUCTURED
    private val apiKey="synthetic-only-key"
    private fun issue(window:PageWindow=viewport,site:String=origin)=
        ArticleApproval.issue(slot,"$site/page",site,model,Target.Deutsch,true,true,true,true,window)
    private val rows=JSONArray("[[\"さくらと船\",2,\"h\",2],[\"海\",8,\"p\",8],[\"辺\",9,\"p\",8]]")
    private val answer="""{"id":"receipt","model":"$model","status":"completed","output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"{\"batch\":\"FIXTURE-BATCH\",\"target\":\"de\",\"slots\":[{\"id\":\"n0\",\"text\":\"Sakura und das Boot\"},{\"id\":\"n1\",\"text\":\"Am\"},{\"id\":\"n2\",\"text\":\" Meer\"}]}"}]}]}"""
    private inner class Case {
        val approval=checkNotNull(issue())
        val grant=approval.initial
        val ir=RendererPageIr.compile(grant,rows,8,0,true)
        val doc=ir.excerpt("channel",0)
        val page=PageTranslation(doc,grant.route)
        val live=Live(doc,grant.route,true,true)
        val preview=checkNotNull(page.review(live))
        val pair=doc to preview
        var calls=0
        fun bind(request:Request,shown:Preview=preview)=approval.bind(request,shown,apiKey,slot,{true}) {_,body,consume->
            val text=JSONArray(JSONObject(body).getString("input"))
            check(text.length()==3 && text.getJSONObject(0).getString("text")=="さくらと船")
            check(listOf(origin,apiKey,grant.permit,"PRIVATE","spoiler","later","channel").none {it in body})
            consume()
            calls++
            answer.replace("FIXTURE-BATCH",fixtureBatch(body))
        }
    }

    @Test fun exactApprovalMakesOneRequestAndUndoSurvivesAnUnconfirmedNewViewport() {
        with(Case()) {
            check(grant.directExcerpt() && grant.viewport?.heightPermille==490)
            check(approval.showExcerpt(pair,viewport) && approval.reviewing(doc,preview))
            check(!approval.showExcerpt(pair,viewport))
            check(approval.confirmExcerpt(preview,slot,viewport))
            check(!approval.confirmExcerpt(preview,slot,viewport) && !approval.reviewing(doc,preview))
            val request=checkNotNull(page.approve(live,preview))
            val send=bind(request)
            val receipt=send()
            check(calls==1 && runCatching {send()}.isFailure)
            check(page.receive(live,receipt)==Phase.Ready)
            val change=checkNotNull(page.apply(live))
            check(page.complete(change,true)==Phase.Applied)
            check(approval.acknowledgeWrite(preview,1,9))
            check(runCatching {bind(request)}.isFailure && calls==1)
            approval.finish(PageRunOutcome.Excerpt)
            approval.stopSending()
            check("sichtbare Ausschnitt" in checkNotNull(approval.notice(3,3)))
            val undoGrant=checkNotNull(approval.live(slot))
            check(!undoGrant.captureAllowed && !undoGrant.shareWithPage && ir.current(undoGrant,true) &&
                !ir.current(undoGrant,false))
            val undo=checkNotNull(page.restore(slot,true))
            check(undo.replacement==listOf("さくらと船","海","辺"))
            check(page.complete(undo,true)==Phase.Restored)
        }
    }

    @Test fun displayAndIdentityAreNotTransportAuthority() {
        with(Case()) {
            check(approval.showExcerpt(pair,viewport))
            val request=checkNotNull(page.approve(live,preview))
            check(runCatching {bind(request)}.isFailure && calls==0)
            check(!approval.confirmExcerpt(preview,slot.copy(),viewport))
            check(!approval.confirmExcerpt(preview,slot,viewport.copy(y=0)))
            val replay=Preview(preview.route,preview.digest,0,1,preview.rows,preview.inlineRuns)
            check(!approval.confirmExcerpt(replay,slot,viewport))
            check(approval.confirmExcerpt(preview,slot,viewport))
            check(runCatching {bind(request,replay)}.isFailure)
            val once=bind(request)
            approval.revoke()
            check(runCatching {once()}.isFailure && calls==0)
        }
    }

    @Test fun noSiteExemptionControlsOrSecondPartThroughTheMeasuredRoute() {
        check(issue(viewport.copy(panelTop=15))==null)
        check(issue(viewport.copy(width=0))==null)
        for(site in listOf("https://kakuyomu.jp","https://ncode.syosetu.com","https://example.onion"))
            check(issue(site=site)==null)
        with(Case()) {
            check(!WorldPolicy.allowed(grant.copy(loadedDocument=true)))
            check(!WorldPolicy.allowed(grant.copy(route=grant.route.copy(
                destination=grant.route.destination.copy(route="other")))))
            check(runCatching {RendererPageIr.compile(grant,rows,8,1,false)}.isFailure)
            check(runCatching {RendererPageIr.compile(grant,rows,16,0,false)}.isFailure)
            val ui=JSONArray("[[\"Menu\",2,\"nav\",2]]")
            check(runCatching {RendererPageIr.compile(grant,ui,8,0,false)}.isFailure)
            check(!approval.showExcerpt(doc.copy(admission=doc.admission.copy(surface=slot.copy())) to preview,viewport))
            check(!approval.showExcerpt(doc.copy(segments=doc.segments.drop(1)) to preview,viewport))
            check(approval.showExcerpt(pair,viewport))
            ShadowSystemClock.advanceBy(Duration.ofMillis(PageAllowance.DURATION))
            check(!approval.confirmExcerpt(preview,slot,viewport) && approval.live(slot)==null)
        }
    }

    @Test fun explicitLocalNotesExpireWithThisExactReviewAndNeverChangeRequest() {
        with(Case()) {
            val scope=TermScope("series","work","edition","ja",TermSite(origin,Target.Deutsch.code))
            val note=LocalTerm(scope,"one","Beziehung","さくら","PRIVATE")
            var current=true
            val snap=LocalTerms.Snapshot(3,scope,"one",listOf(note,note.copy(kind="Fakt"),
                note.copy(section="two",value="later"),note.copy(source="海",value="spoiler"),
                note.copy(scope=scope.copy(edition="second"),value="other")),Any())
            fun choose()=checkNotNull(PageTermCheck.select(snap,slot,url,Target.Deutsch,{current},{100L}))
                .also {check(it.start(grant))}
            val book=choose()
            check(book.excerptNotes(approval,pair).isEmpty())
            check(approval.showExcerpt(pair,viewport))
            check(book.excerptNotes(approval,doc.copy() to preview).isEmpty())
            check(book.excerptNotes(approval,pair)==listOf(note))
            val stale=choose()
            current=false
            check(stale.excerptNotes(approval,pair).isEmpty())
            current=true
            check(stale.excerptNotes(approval,pair).isEmpty())
            check(approval.confirmExcerpt(preview,slot,viewport))
            check(book.excerptNotes(approval,pair).isEmpty())
            val request=checkNotNull(page.approve(live,preview))
            check(page.receive(live,bind(request)())==Phase.Ready && calls==1)
        }
    }
}
