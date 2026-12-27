package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.Outcome
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import org.junit.Test
import java.security.MessageDigest

class NativeTranslationPanelTest {
    private val source = listOf("Morning", "The rain stopped.")
    private val scope = ScopeStore.Scope("public", ScopeStore.Kind.Site, "example.org")
    private val slots = source.mapIndexed { i, s ->
        val hash = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
        SourceSlot("n$i", i + 1L, 1L, hash, 12L)
    }
    private val plan = Admission(EngineSlot("tab", 3, 4), "top", "lease", "selection", 1,
        "capture", "stamp", "permit", emptyMap(), slots)
    private val doc = Document("https://example.org", plan,
        ScopeStore.Key(ScopeStore.Binding(scope, "en", "de")), source.map { Segment(it, Semantic.Prose) })
    private val route = TranslationRoute(Destination("account", "route", "model", "stamp"),
        Target.Deutsch, Usage(1, 512, 0))
    private var live = Live(doc, route, scriptsEnabled = true, authorized = true)
    private fun open() = checkNotNull(NativeTranslationPanel.open { live })
    private val values = listOf("Morgen", "Der Regen hörte auf.")

    @Test fun localReviewRequiresEverySlotAndNoRequest() {
        val panel = open()
        val shown = checkNotNull(panel.review())
        panel.edit(0, values.first())
        panel.showLocal()
        check(panel.lines() == source && panel.approve(shown) == null)
        panel.edit(1, "<a>")
        check(!panel.canShowLocal())
        panel.edit(1, values.last())
        panel.showLocal()
        check(panel.local && panel.lines() == values && panel.review() == null)
        panel.toggle()
        check(panel.lines() == source)
        panel.close()
        check(panel.lines().isEmpty())
    }

    @Test fun resultIsOrderedAndSeparateFromOriginal() {
        for (reverse in listOf(true, false)) {
            val panel = open()
            val req = checkNotNull(panel.approve(checkNotNull(panel.review())))
            val rows = values.mapIndexed { i, v -> Literal("n$i", v) }
            val phase = panel.receive(Result(req.operation, req.digest, "stamp", Outcome.Accepted,
                if (reverse) rows.reversed() else rows))
            check(phase == if (reverse) Phase.Invalid else Phase.Applied)
            check(panel.lines() == if (reverse) source else values)
            panel.toggle()
            check(panel.lines() == source)
        }
    }

    @Test fun staleSelectionAndRevocationHideText() {
        val saved = live
        for (changed in listOf(saved.copy(authorized = false), saved.copy(scriptsEnabled = false),
            saved.copy(document = doc.copy(admission = plan.copy(surface = plan.surface.copy(epoch = 5)))),
            saved.copy(document = doc.copy(admission = plan.copy(permit = "new"))),
            saved.copy(route = route.copy(destination = route.destination.copy(model = "new"))))) {
            live = saved
            val panel = open()
            val req = checkNotNull(panel.approve(checkNotNull(panel.review())))
            live = changed
            check(panel.lines().isEmpty())
            check(panel.receive(Result(req.operation, req.digest, "stamp", Outcome.Accepted, req.rows)) == Phase.Stale)
            live = saved
            check(panel.closed && panel.lines().isEmpty())
        }
    }

    @Test fun denyBadBindingBeforeReview() {
        check(NativeTranslationPanel.open { live.copy(authorized = false) } == null)
        check(NativeTranslationPanel.open { live.copy(scriptsEnabled = false) } == null)
        check(NativeTranslationPanel.open { live.copy(document = doc.copy(origin = "file:///")) } == null)
        check(NativeTranslationPanel.open { live.copy(document = doc.copy(segments = doc.segments.reversed())) } == null)
    }

    @Test fun staleSelectionCannotRegainApprovalAfterTabReturns() {
        val saved = live
        val panel = open()
        val shown = checkNotNull(panel.review())
        live = live.copy(document = doc.copy(admission = plan.copy(generation = 2)))
        check(!panel.active())
        live = saved
        check(panel.approve(shown) == null && panel.closed)
    }
}
