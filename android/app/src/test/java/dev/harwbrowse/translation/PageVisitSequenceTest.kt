package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import java.security.MessageDigest
import org.junit.Test

class PageVisitSequenceTest {
    private val origin = "https://reader.example.org"
    private val site = ScopeStore.Scope("profile",ScopeStore.Kind.Site,origin)
    private val route = TranslationRoute(Destination("paired","registered","model","resolution"),
        Target.Deutsch,Usage(1,2048,50))
    private val grant = WorldGrant("visit","$origin/story",origin,EngineSlot("tab",2,4),"permit",4,
        ScopeStore.Key(ScopeStore.Binding(site,"en","de")),route,true,true,true,true,true,true)
    private var time = 1L
    private fun window(cap:Usage = Usage(2,4096,100)) = PageVisitWindow(grant,cap,200L) { time }
    private fun sample(first: Long, capture: String = "capture", ui: Boolean = false): Pair<Document,Preview> {
        val segments = if (ui) listOf(Segment("Home",Semantic.Navigation))
            else listOf(Segment("See ",Semantic.Prose),Segment("chapter",Semantic.Prose))
        val slots = segments.mapIndexed { i,segment ->
            val hash = MessageDigest.getInstance("SHA-256").digest(segment.text.toByteArray())
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
            SourceSlot("n$i",first+i,4,hash,first)
        }
        val admission = Admission(grant.surface,"top","visit","part-$first",4,capture,
            "resolution","permit",emptyMap(),slots)
        val doc = Document(origin,admission,pageScope(grant,segments),segments)
        val preview = checkNotNull(PageTranslation(doc,route).review(Live(doc,route,true,true)))
        return doc to preview
    }

    private fun start(w:PageVisitWindow) {
        val (doc,shown) = sample(1,ui=true)
        check(w.reserve(doc,shown))
        check(!w.available())
        check(w.bind(11uL,4uL))
        check(w.acknowledge(1,1))
    }

    @Test fun progressNeedsWholeOrderedBatchAndConfirmedAnchor() {
        val w = window()
        start(w)
        val (doc,shown) = sample(2)
        check(w.available() && w.reserve(doc,shown))
        check(w.bind(11uL,4uL) && w.acknowledge(2,3))
        check(w.applied == 2 && !w.available())
        val partial = window()
        start(partial)
        check(partial.reserve(doc,shown) && partial.bind(11uL,4uL))
        check(!partial.acknowledge(2,2) && !partial.available())
    }

    @Test fun noImplicitAdditionalRightsOrOverspend() {
        for (cap in listOf(route.limit,Usage(2,4095,100),Usage(2,4096,99))) {
            val w = window(cap)
            start(w)
            check(!w.available())
        }
        check(runCatching { window(Usage(9,18432,450)) }.isFailure)
        check(runCatching { window(Usage(1,2048,49)) }.isFailure)
    }

    @Test fun replayWrongVisitAndWrongDocumentCloseWindow() {
        val (doc,shown) = sample(2)
        val a = doc.admission
        for (bad in listOf(a.copy(lease="reload"),a.copy(permit="other"),
            a.copy(generation=5),a.copy(attempt="other"),a.copy(resolutionStamp="new"))) {
            val w = window()
            start(w)
            check(!w.reserve(doc.copy(admission=bad),shown) && !w.available())
        }
        val replay = window()
        start(replay)
        val (old,oldPreview) = sample(1,ui=true)
        check(!replay.reserve(old,oldPreview))
        for ((id,rev) in listOf(12uL to 4uL,11uL to 5uL)) {
            val w = window()
            start(w)
            check(w.reserve(doc,shown))
            check(!w.bind(id,rev) && !w.acknowledge(2,3))
        }
    }

    @Test fun timeAndSingleUseAreTerminal() {
        val (doc,shown) = sample(1)
        val w = window()
        check(w.reserve(doc,shown) && w.bind(11uL,4uL))
        check(!w.bind(11uL,4uL) && !w.acknowledge(1,2))
        val expired = window()
        time += 180000
        check(!expired.reserve(doc,shown))
        val reversed = window()
        time--
        check(!reversed.available())
    }

    @Test fun protectedHeadingRequiresContiguousSlotsOfOneRole() {
        val (base,_) = sample(1)
        val heading = base.copy(segments=base.segments.map { Segment(it.text,Semantic.Heading) })
        val shown = checkNotNull(PageTranslation(heading,route).review(Live(heading,route,true,true)))
        val w = window()
        check(w.reserve(heading,shown) && w.bind(11uL,4uL) && w.acknowledge(1,2))
        val mixed = heading.copy(segments=listOf(heading.segments.first(),base.segments.last()))
        val mixedPreview = checkNotNull(PageTranslation(mixed,route).review(Live(mixed,route,true,true)))
        check(!window().reserve(mixed,mixedPreview))
        val first = heading.admission.slots.first()
        check(!validInlineMember(3L,1L,Semantic.Heading,first,Semantic.Heading))
        check(!validInlineMember(2L,1L,Semantic.Heading,null,null))
        check(!validInlineMember(2L,1L,Semantic.Navigation,first,Semantic.Navigation))
    }

    @Test fun inlineLabelsRetainRoleAndWhitespaceNodesStayOutsideTheWriteVector() {
        val js = WorldCode.bootstrap
        check("const root=structural || outer" in js && "role(block || members[0].parentElement)" in js)
        check("members=children.filter(n=>n.data.trim().length>0)" in js)
        check("semantic!=='p' && semantic!=='h' && members.length!==1" in js)
        check("sensitive.test(whole) || sensitive.test(joined)" in js)
        check("block.closest(deny)" in js && "members.some(n=>!visible(n,block))" in js)
        check("x.node.data !== x.expected" in js && "x.node.parentElement !== x.parent" in js)
    }
}
