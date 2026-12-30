package dev.harwbrowse

import dev.harwbrowse.translation.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class DocumentTermsTest {
    private val slot=EngineSlot("article",5,14)
    private val origin="https://fiction.example.org"
    private val url="$origin/reading"
    private val direct=checkNotNull(ArticleApproval.issue(slot,url,origin,DirectPageProtocol.STRUCTURED,
        Target.Deutsch,true,true,true,true)).initial
    private val grant=direct.copy(loadedDocument=true,route=direct.route.copy(
        destination=direct.route.destination.copy(route=HARW_LOCAL_ROUTE)))
    private val scope=TermScope("Fiction","Work","Edition A","ja",TermSite(origin,"de"))
    private val name=LocalTerm(scope,"I","Name","青","Ao")
    private val relation=name.copy(kind="Beziehung",value="Notiz zum Bruder")
    private val notebook=LocalTerms.Snapshot(1,scope,"I",listOf(name,relation,
        name.copy(section="II",value="Später"),name.copy(scope=scope.copy(edition="Edition B")),
        name.copy(scope=scope.copy(site=TermSite("https://other.example.org","de")))),Any())
    private var elapsed=0L
    private var current=true
    private fun comparison()=checkNotNull(PageTermCheck.select(notebook,slot,url,Target.Deutsch,
        {current},{elapsed},inventory=true))
    private fun active()=comparison().also { check(it.startDocument(grant)) }
    private fun source()=RendererPageIr.compile(grant,JSONArray().apply {
        put(JSONArray().put("青").put(1).put("nav").put(1))
        put(JSONArray().put("青").put(2).put("h").put(2))
        put(JSONArray().put("青と").put(3).put("p").put(3))
        put(JSONArray().put("風").put(4).put("p").put(3))
        put(JSONArray().put("青が来る。").put(7).put("p").put(7))
    },512,0,true)
    private val replacements=listOf("Blau","Ao","Ao und ","Wind","Sie kommt.")
    private fun proof(page:RendererPageIr):RendererReceipt {
        val evidence=RendererReceipt.write(page,replacements)
        check(evidence.accept(JSONArray().put("channel").put(true).put(evidence.evidence().get(0))
            .put(JSONArray(replacements)),"channel"))
        return evidence
    }
    @Test fun sameProviderPayloadWithOrWithoutLocalNotebookAndOnlyReadbackMayPublish()=runBlocking {
        val ir=source()
        val calls=mutableListOf<RenderIr>()
        val stages=mutableListOf<DocumentRunStage>()
        suspend fun translate(checker:PageTermCheck?) {
            dispatchReviewedDocument(ir.frame,{current},{true},
                {frame,recheck->check(frame===ir.frame && recheck());calls+=frame;replacements},
                {frame,values->
                    check(frame===ir.frame && values==replacements)
                    check(checker?.documentReport(slot,url,5)==null)
                    val receipt=proof(ir)
                    checker?.documentApplied(grant,frame,receipt)
                    true
                },{stages+=it})
        }
        translate(null)
        val book=active()
        translate(book)
        check(calls.size==2 && calls[0]===calls[1] && calls.none {relation.value in it.toString()})
        check(book.documentReport(slot,url,4)==null)
        val matches=checkNotNull(book.documentReport(slot,url,5))
        check(matches.size==2 && !ir.complete)
        val hit=matches.single {it.term==name}
        check(hit.seen==2 && hit.matched==1)
        check(matches.single{it.term==relation}.description().contains("Beziehungsnotiz"))
        book.clear()
        check(book.documentReport(slot,url,5)==null)
    }

    @Test fun probeRefusalMissingReceiptOrSubstitutedFrameNeverPublishes() {
        val ir=source()
        val refused=RendererReceipt.write(ir,replacements)
        check(!refused.accept(JSONArray().put("channel").put(false).put(refused.evidence().get(0)),"channel"))
        val checkOnly=RendererReceipt.probe(ir)
        check(checkOnly.accept(JSONArray().put("channel").put(true).put(checkOnly.evidence().get(0)),"channel"))
        for(reply in listOf(refused,checkOnly,RendererReceipt.write(ir,replacements),proof(source()))) {
            val book=active()
            book.documentApplied(grant,ir.frame,reply)
            check(book.documentReport(slot,url,5)==null)
        }
        val other=active()
        other.documentApplied(grant,ir.frame.copy(slots=ir.frame.slots.reversed()),proof(ir))
        check(other.documentReport(slot,url,5)==null)
    }

    @Test fun sameStringsDifferentOwnerOrReplayedEvidenceAreNotAnotherApproval() {
        val ir=source()
        val replay=proof(ir)
        val first=active()
        first.documentApplied(grant,ir.frame,replay)
        check(first.documentReport(slot,url,5)!=null)
        val second=active()
        second.documentApplied(grant,ir.frame,replay)
        check(second.documentReport(slot,url,5)==null)
        first.documentApplied(grant,ir.frame,replay)
        check(first.documentReport(slot,url,5)==null)
        val copied=active()
        copied.documentApplied(grant.copy(),ir.frame,proof(ir))
        check(copied.documentReport(slot,url,5)==null)
    }

    @Test fun foregroundAndExactSeriesRevisionCannotBeTransferred() {
        val ir=source()
        val book=active()
        current=false
        book.documentApplied(grant,ir.frame,proof(ir))
        current=true
        check(book.documentReport(slot,url,5)==null)
        val stale=active()
        stale.documentApplied(grant,ir.frame,proof(ir))
        check(stale.documentReport(slot.copy(),url,5)==null && stale.documentReport(slot,url,5)==null)
        val expired=active()
        expired.documentApplied(grant,ir.frame,proof(ir))
        elapsed+=PageAllowance.DURATION
        check(expired.documentReport(slot,url,5)==null)
    }

    @Test fun routeAndTargetCannotChangeUnderOneComparison() {
        check(!comparison().start(direct))
        check(!comparison().startDocument(direct))
        check(!comparison().startDocument(grant.copy(route=grant.route.copy(target=Target.English))))
        check(!comparison().startDocument(grant.copy(surface=slot.copy())))
        check(!comparison().startDocument(grant.copy(route=grant.route.copy(
            destination=grant.route.destination.copy(route=PLAN_DOCUMENT_ROUTE)),
            viewport=PlanBounds.measure(1000,550))))
        val old=checkNotNull(PageTermCheck.select(notebook,slot,url,Target.Deutsch,{true},{elapsed}))
        check(!old.startDocument(grant))
    }
}
