package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SiteGlossaryTest {
    private val site=TermSite("https://reading.example.org","de")
    private val book=TermScope("series","work","edition","ja",site)
    private val term=LocalTerm(book,"one","Alias","青","Ao")

    @Test fun mixedVaultRoundTripNeverPromotesOldNotebooks() {
        val old=term.copy(scope=book.copy(site=null))
        val relation=term.copy(kind="Beziehung",value="Bruder von Ren")
        val rows=listOf(old,term,relation).map {LocalTerm.decode(it.encode())}
        check(rows==listOf(old,term,relation))
        check(LocalTerms.select(rows,book,"one")==listOf(term,relation))
        check(LocalTerms.select(rows,old.scope,"one")==listOf(old))
        for(invalid in listOf(site.copy(origin=site.origin+"/work"),
            site.copy(origin="https://user@reading.example.org"),
            site.copy(origin="http://reading.example.org"),site.copy(targetCode="Deutsch"))) {
            check(runCatching {term.copy(scope=book.copy(site=invalid)).encode()}.isFailure)
        }
    }

    @Test fun laterCaptureNeedsItsOwnSelectionAndUsesOnlyTheChosenSection() {
        val rows=listOf(term,term.copy(kind="Beziehung",value="Bruder von Ren"),
            term.copy(section="later",value="different")).map {LocalTerm.decode(it.encode())}
        val token=Any()
        val section=LocalTerms.choices(rows,site,"series","work",2,token).first()
        val snapshot=LocalTerms.Snapshot(2,book,section.section,LocalTerms.select(rows,book,"one"),token)
        check(section.current(snapshot))
        fun grant(n:Long)=checkNotNull(ArticleApproval.issue(EngineSlot("tab",n,n),
            site.origin+"/story/"+n,site.origin,"model-snapshot",Target.Deutsch,true,true,true,true)).initial
        val first=grant(1)
        val next=grant(2)
        var live=first
        fun compare(g:WorldGrant)=checkNotNull(PageTermCheck.select(snapshot,g.surface,g.url,
            Target.Deutsch,{live===g},{5L}))
        val prior=compare(first)
        check(prior.start(first))
        live=next
        check(!prior.start(next))
        val selected=compare(next)
        check(selected.start(next))
        val plan=Admission(next.surface,"top",next.navigation,"g",next.revision,"capture",
            next.route.destination.stamp,next.permit,emptyMap(),listOf(SourceSlot("n0",1,next.revision,"hash",1)))
        val document=Document(site.origin,plan,next.memory,listOf(Segment("青",Semantic.Prose)))
        selected.acknowledged(next,document,TextChange(plan,listOf("青"),listOf("Ao")),1)
        val hits=checkNotNull(selected.report(next,1))
        check(hits.map {it.term}==snapshot.rows && hits.first().matched==1)
        live=first
        check(selected.report(next,1)==null)
    }

    @Test fun sectionMenuIsConfinedToTheExactSiteTargetSeriesAndWork() {
        val unrelated=listOf(
            book.copy(site=null),book.copy(site=site.copy(targetCode="en")),
            book.copy(site=site.copy(origin="https://sub.reading.example.org")),
            book.copy(series="other"),book.copy(work="other")
        ).map {term.copy(scope=it)}
        val edition=book.copy(edition="revised")
        val token=Any()
        val rows=unrelated+listOf(term,term.copy(kind="Name"),
            term.copy(scope=edition,kind="Beziehung"),term.copy(section="later",kind="Fakt"))
        val choices=LocalTerms.choices(rows,site,"series","work",7,token)
        check(choices.map {it.scope}==listOf(book,edition))
        check(choices.all {it.section=="one"})
        val selected=choices.first()
        fun open(version:Long=7,scope:TermScope=book,section:String="one",generation:Any=token)=
            selected.current(LocalTerms.Snapshot(version,scope,section,listOf(term),generation))
        check(open())
        check(!open(version=8) && !open(generation=Any()) && !open(scope=edition))
        check(!open(section="later") && !open(scope=book.copy(language="en")))
        check(!open(scope=book.copy(site=null)))
    }
}
