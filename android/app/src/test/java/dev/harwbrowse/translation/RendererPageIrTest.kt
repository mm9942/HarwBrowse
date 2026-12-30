package dev.harwbrowse.translation

import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RendererPageIrTest {
    private val origin = "https://example.org"
    private val url = "$origin/story"
    private val binding = ScopeStore.Binding(ScopeStore.Scope("profile", ScopeStore.Kind.Site, origin),
        "und", "de")
    private val grant = WorldGrant("navigation", url, origin, EngineSlot("tab", 1, 3), "permit", 3,
        ScopeStore.Key(binding), TranslationRoute(Destination("owner", HARW_LOCAL_ROUTE, "model", "stamp"),
            Target.Deutsch, Usage(1, 512, 0)), publicArticle = true, scriptsAllowed = true,
        privacyAllows = true, captureAllowed = true, shareWithPage = true, restoreAllowed = true, loadedDocument = true)

    @Test fun accountAndRestrictedDocumentsCannotSelectTheOffscreenProjection() {
        val bounds=checkNotNull(PlanBounds.measure(1000,600))
        check(DocumentProjection.forGrant(grant)?.command().toString()=="[0,512,0,-2,true,false,2]")
        val account=grant.copy(route=grant.route.copy(destination=grant.route.destination.copy(route=PLAN_DOCUMENT_ROUTE)))
        val site="https://ncode.syosetu.com"
        val book=grant.copy(url="$site/n1234ab/1/", origin=site, memory=ScopeStore.Key(
            ScopeStore.Binding(ScopeStore.Scope("profile",ScopeStore.Kind.Site,site),"und","de")))
        listOf(account,book).forEach { constrained ->
            check(DocumentProjection.forGrant(constrained)==null)
            val viewport=constrained.copy(viewport=bounds)
            check(DocumentProjection.forGrant(viewport)?.command().toString()=="[0,16,0,590,true,false,2]")
            check(runCatching { RendererPageIr.compile(viewport,rows(),512,0,false) }.isFailure)
            check(DocumentProjection.forGrant(viewport.copy(captureAllowed=false))==null)
        }
    }

    private fun row(text: String, id: Any, kind: String, parent: Int) =
        JSONArray().put(text).put(id).put(kind).put(parent)
    private fun rows() = JSONArray().put(row("前へ", 1, "nav", 1))
        .put(row("朝の", 3, "p", 3)).put(row("海", 4, "p", 3))
    private fun compile(source: JSONArray = rows(), current: WorldGrant = grant) =
        RendererPageIr.compile(current, source, 512, 0, false)
    private fun reply(proof: RendererReceipt, values: List<String>? = null) =
        JSONArray().put("key").put(true).put(proof.evidence().get(0)).apply {
            if (values != null) put(JSONArray(values))
        }

    @Test fun aFrozenCaptureCannotMoveToAnIdenticalTabOrAnotherTarget() {
        val source = rows()
        val page = compile(source)
        source.getJSONArray(2).put(0, "ersetzt")
        check(page.originals == listOf("前へ", "朝の", "海") && page.complete)
        check(page.frame.navigation == grant.navigation && page.frame.revision == grant.surface.revision)
        check(page.frame.slots.map { it.id } == listOf(1L, 3L, 4L))
        check(page.groups.map { it.range } == listOf(0..0, 1..2))
        check(page.groups.first().semantic == Semantic.Navigation)
        check(page.sources.all { it.sourceHash.length == 64 && it.revision == 3L })
        check(page.current(grant))
        check(!page.current(grant.copy(surface = grant.surface.copy())))
        check(!page.current(grant.copy(navigation = "replacement")))
        check(!page.current(grant.copy(revision = 11)))
        check(!page.current(grant.copy(route = grant.route.copy(target = Target.English))))
        val restore = grant.copy(captureAllowed = false, shareWithPage = false)
        check(!page.current(restore) && page.current(restore, undo = true))
    }

    @Test fun invalidSlotsCannotBeLoweredIntoModelInput() {
        for (row in listOf(row("text", 2, "p", 2), row("text", 4, "p", 4),
            row("body", "5", "p", 5), row("body", 5.1, "p", 5),
            row("value", 5, "href", 5), row("text", 5, "h", 3),
            row("text", 5, "p", 1), row("<em>text</em>", 5, "p", 5),
            row("test", 5, "p", 5).put("selector"), row("secret", 5, "p", 5))) {
            check(runCatching { compile(rows().put(row)) }.isFailure)
        }
        check(runCatching { compile(current = grant.copy(shareWithPage = false)) }.isFailure)
        check(runCatching { compile(current = grant.copy(captureAllowed = false)) }.isFailure)
        check(runCatching { compile(current = grant.copy(
            route = grant.route.copy(target = Target.English))) }.isFailure)
        check(runCatching { compile(current = grant.copy(privacyAllows = false)) }.isFailure)
    }

    @Test fun excerptsRetainNativeSourceIdentityAndNoStoryAuthority() {
        val visible = grant.copy(loadedDocument = false)
        val page = RendererPageIr.compile(visible, rows(), 16, 0, true)
        val doc = page.excerpt("channel", 0)
        check(!page.complete && doc.segments.map { it.text } == page.originals)
        check(doc.admission.surface === grant.surface && doc.admission.slots == page.sources)
        check(doc.memory.binding.scope.kind == ScopeStore.Kind.ForegroundPage)
        val live = Live(doc, visible.route, true, true)
        check(PageTranslation(doc, visible.route).review(live)?.renderIr == page.frame)
        check(runCatching { page.excerpt("channel", 1) }.isFailure)
        check(runCatching { RendererPageIr.compile(visible, rows(), 2, 0, false) }.isFailure)
        check(runCatching { RendererPageIr.compile(visible, rows(), 16, 1, false) }.isFailure)
    }

    @Test fun noBooleanOnlyOrReusedAcknowledgementCanCommit() {
        val page = compile()
        val translated = listOf("Zurück", "Morgendliches ", "Meer")
        val proof = RendererReceipt.write(page, translated)
        val response = reply(proof, translated)
        check(proof.accept(response, "key"))
        check(runCatching { proof.accept(response, "key") }.isFailure)
        val other = RendererReceipt.write(page, translated)
        check(runCatching { other.accept(response, "key") }.isFailure)
        check(runCatching { RendererReceipt.write(page, translated)
            .accept(JSONArray().put("key").put(true), "key") }.isFailure)
        for (invalid in listOf(translated.dropLast(1), translated.reversed(), page.originals)) {
            val fresh = RendererReceipt.write(page, translated)
            check(runCatching { fresh.accept(reply(fresh, invalid), "key") }.isFailure)
        }
        check(runCatching { RendererReceipt.write(page, listOf("x", "y", "<script>")) }.isFailure)
    }

    @Test fun localUndoRequiresAllOriginalsOrderedAcrossBatches() {
        val a = compile()
        val b = compile(JSONArray().put(row("続き", 6, "h", 6)))
        val committed = a.bindings + b.bindings
        val undo = RendererReceipt.restore(committed)
        check(undo.accept(reply(undo, a.originals + b.originals), "key"))
        val stale = RendererReceipt.restore(committed)
        check(runCatching { stale.accept(reply(stale, a.originals + "変更"), "key") }.isFailure)
        check(runCatching { RendererReceipt.restore(committed.reversed()) }.isFailure)
    }
}
