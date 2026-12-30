package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.junit.Test

class PageAllowanceTest {
    private val slot=EngineSlot("surface",4,7)
    private val url="https://reader.example.org/a"
    private val grant=checkNotNull(ArticleApproval.issue(slot,url,"https://reader.example.org",
        ArticleApproval.BATCH_MODEL,Target.Deutsch,true,true,true,true)).initial
    private var now=10L
    private fun consent()=PageAllowance(slot,url,grant.route) {now}
    private fun shown(i:Int=0,n:Int=1)=Preview(grant.route,i.toString(16).padStart(64,'0'),0,1,
        List(n) {Literal("n"+it,"Sample")})

    @Test fun onlyEightAcknowledgedBatches() {
        val run=consent()
        repeat(8) { index ->
            val item=shown(index,8)
            check(run.issue(slot,url,item))
            check(run.acknowledge(item,true))
        }
        check(!run.issue(slot,url,shown(9)))
    }
    @Test fun noCompetingDispatchOrReplay() {
        val a=consent()
        val b=consent()
        val item=shown()
        check(a.issue(slot,url,item))
        check(!a.issue(slot,url,shown(1)))
        check(!a.acknowledge(item,true))
        check(b.issue(slot,url,item) && b.acknowledge(item,true))
        check(!b.issue(slot,url,shown()))
    }
    @Test fun unknownOrForeignAckCannotAdvance() {
        for(foreign in listOf(false,true)) {
            val run=consent()
            val item=shown()
            check(run.issue(slot,url,item))
            check(!run.acknowledge(if(foreign) shown() else item,foreign))
            check(!run.issue(slot,url,shown(1)))
        }
    }
    @Test fun exactDocumentRouteAndDeadline() {
        check(!consent().issue(slot.copy(),url,shown()))
        check(!consent().issue(slot,url+"#other",shown()))
        check(!consent().issue(slot,url,shown(n=9)))
        val other=grant.route.copy(target=Target.English)
        check(!PageAllowance(slot,url,other){now}.issue(slot,url,shown()))
        val run=consent()
        now+=PageAllowance.DURATION
        check(!run.issue(slot,url,shown()))
    }
    @Test fun webpageUiAndStoryTextNeverShareContext() {
        val nav=listOf(Segment("Next",Semantic.Navigation),Segment("Go",Semantic.Button))
        val prose=listOf(Segment("A quiet morning.",Semantic.Prose))
        val ui=pageScope(grant,nav)
        check(ui.binding.scope.kind==ScopeStore.Kind.SiteUi && ui.binding.scope.id==grant.origin)
        check(ui.through==null && pageScope(grant,prose)==grant.memory)
        check(runCatching {pageScope(grant,nav+prose)}.isFailure)
    }
}
