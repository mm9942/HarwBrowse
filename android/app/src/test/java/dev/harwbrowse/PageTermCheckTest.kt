package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.junit.Test

class PageTermCheckTest {
    private val slot=EngineSlot("tab",2,4)
    private val origin="https://reading.example.org"
    private val url="$origin/story"
    private val grant=checkNotNull(ArticleApproval.issue(slot,url,origin,"model-snapshot",
        Target.Deutsch,true,true,true,true)).initial
    private val site=TermSite(origin,Target.Deutsch.code)
    private val scope=TermScope("series","work","first","ja",site)
    private val name=LocalTerm(scope,"one","Name","青","Ao")
    private var now=10L
    private var current=true
    private fun pick(terms:List<LocalTerm> = listOf(name))=PageTermCheck.select(
        LocalTerms.Snapshot(1,scope,"one",terms,Any()),slot,url,Target.Deutsch,{current},{now})
    private fun active(terms:List<LocalTerm> = listOf(name))=
        checkNotNull(pick(terms)).also { check(it.start(grant)) }

    private fun write(book:PageTermCheck,index:Int=1,role:Semantic=Semantic.Prose,
                      value:String="Ao",foreign:Boolean=false,inline:Boolean=false,
                      memory:ScopeStore.Key=grant.memory,sourceRevision:Long=slot.revision,
                      firstNode:Long=index*10L) {
        val rows=if(inline) listOf("青","森") else listOf("青")
        val plan=Admission(slot,"top",grant.navigation,"g",grant.revision,"attempt",
            grant.route.destination.stamp,grant.permit,emptyMap(),
            rows.indices.map {SourceSlot("n$it",firstNode+it,sourceRevision,"hash",firstNode)})
        val document=Document(origin,plan,memory,rows.map {Segment(it,role)})
        val change=TextChange(if(foreign) plan.copy(permit="different") else plan,
            rows,if(inline) listOf(value,"Wald") else listOf(value))
        book.acknowledged(grant,document,change,index)
    }

    @Test fun countsOnlyChosenSectionWithoutKeepingPageText() {
        val book=active(listOf(name,name.copy(section="two"),name.copy(scope=scope.copy(site=null)),
            name.copy(kind="Fakt"),name.copy(scope=scope.copy(work="other")),
            name.copy(scope=scope.copy(edition="later")),name.copy(scope=scope.copy(language="en"))))
        write(book)
        write(book,2,Semantic.Heading,"Blau")
        val hit=checkNotNull(book.report(grant,2)).single()
        check(hit.term==name && hit.seen==2 && hit.matched==1)
        check(book.report(grant,3)==null)
    }

    @Test fun noControlTextCrossSlotOrSiteUiMemory() {
        val book=active()
        write(book,1,Semantic.Menu)
        write(book,2,Semantic.Navigation)
        write(book,3,Semantic.Button)
        write(book,4,Semantic.Footnote)
        write(book,5,inline=true)
        val binding=grant.memory.binding
        write(book,6,memory=ScopeStore.Key(binding.copy(scope=binding.scope.copy(kind=ScopeStore.Kind.SiteUi))))
        check(checkNotNull(book.report(grant,6)).isEmpty())
        check(pick(listOf(name.copy(kind="Fakt")))==null)
    }

    @Test fun grantCannotMigrateToAnotherTargetVisitOrProvider() {
        for(other in listOf(grant.copy(surface=slot.copy()),grant.copy(url="$url/next"),
            grant.copy(route=grant.route.copy(target=Target.English)),
            grant.copy(route=grant.route.copy(destination=grant.route.destination.copy(route="peer"))))) {
            val book=checkNotNull(pick())
            check(!book.start(other) && !book.start(grant))
        }
        val book=active()
        write(book)
        check(book.report(grant.copy(),1)==null && book.report(grant,1)==null)
    }

    @Test fun revisionChangeClearAndExpiryRevokeVisibleMatches() {
        val book=active()
        write(book)
        current=false
        check(book.report(grant,1)==null && pick()==null)
        current=true
        check(book.report(grant,1)==null)
        val second=active()
        write(second)
        now+=PageAllowance.DURATION
        check(second.report(grant,1)==null)
        val third=active()
        write(third)
        third.clear()
        check(third.report(grant,1)==null && !third.start(grant))
    }

    @Test fun exactSiteAndLanguageRequiredBeforeOpeningAnyRecord() {
        fun select(other:TermScope,address:String=url,target:Target=Target.Deutsch)=
            PageTermCheck.select(LocalTerms.Snapshot(1,other,"one",listOf(name.copy(scope=other)),Any()),
                slot,address,target,{true},{now})
        check(select(scope.copy(site=null))==null)
        check(select(scope,"https://other.reading.example.org/story")==null)
        check(select(scope,"https://reading.example.org.other.org/story")==null)
        check(select(scope,"https://reading.example.org:444/story")==null)
        check(select(scope,target=Target.English)==null)
        check(select(scope,"$origin/story/next")!=null)
        val selected=checkNotNull(select(scope))
        check(!selected.start(grant.copy(revision=slot.revision+1)))
        check(!selected.start(grant))
    }

    @Test fun relationshipIsAUserNoteAndNeverARequiredTranslation() {
        val relation=name.copy(kind="Beziehung",value="Bruder von Ren")
        val book=active(listOf(name,relation,relation.copy(source="緑"),
            relation.copy(scope=scope.copy(series="another"))))
        write(book,value="Bruder von Ren")
        val hit=checkNotNull(book.report(grant,1)).single {it.term.kind=="Beziehung"}
        check(hit.term==relation && hit.matched==0 && hit.seen==1)
        check(hit.description().contains("Beziehungsnotiz") && !hit.description().contains("gefunden"))
    }

    @Test fun staleSourceReusedNodeAndDifferentSiteInvalidateTheWholeCheck() {
        val stale=active()
        write(stale)
        write(stale,2,sourceRevision=slot.revision+1)
        check(stale.report(grant,2)==null)
        val replay=active()
        write(replay)
        write(replay,2,firstNode=10)
        check(replay.report(grant,2)==null)
        val other=active()
        val binding=grant.memory.binding
        write(other,memory=ScopeStore.Key(binding.copy(scope=binding.scope.copy(id="https://other.org"))))
        check(other.report(grant,1)==null)
        val unused=checkNotNull(pick())
        now+=PageAllowance.DURATION
        check(!unused.start(grant))
    }

    @Test fun staleWriteOrMissingBatchInvalidatesEarlierResults() {
        for(index in listOf(1,2,3)) {
            val book=active()
            write(book)
            write(book,index,foreign=index==2)
            check(book.report(grant,1)==null)
        }
    }
}
