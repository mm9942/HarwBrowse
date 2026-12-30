package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.Outcome
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import java.security.MessageDigest
import org.junit.Test

class PageTranslationTest {
    private fun fixture(texts: List<String> = listOf("Map", "Notes")): Live {
        val slots = texts.mapIndexed { i, text ->
            val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                .joinToString("") { "%02x".format(it) }
            SourceSlot("n$i", 40L + i, 3, hash, 70L + i)
        }
        val plan = Admission(EngineSlot("tab", 2, 4), "top", "lease", "block", 3,
            "capture", "stamp", "permit", mapOf("terms" to 4L), slots)
        val scope = ScopeStore.Scope("profile", ScopeStore.Kind.SiteUi, "site")
        val key = ScopeStore.Key(ScopeStore.Binding(scope, "en", "de"))
        val doc = Document("https://example.invalid", plan, key, texts.map { Segment(it, Semantic.Label) })
        val route = TranslationRoute(Destination("account", "provider", "model", "stamp"),
            Target.Deutsch, Usage(1, 2000, 100))
        return Live(doc, route, scriptsEnabled = true, authorized = true)
    }

    private fun start(session: PageTranslation, live: Live): Request {
        val preview = checkNotNull(session.review(live))
        val request = checkNotNull(session.approve(live, preview))
        check(session.approve(live, preview) == null)
        return request
    }

    private fun answer(request: Request, rows: List<Literal> = listOf(
        Literal("n0", "Karte"), Literal("n1", "Notizen")
    ), outcome: Outcome = Outcome.Accepted) =
        Result(request.operation, request.digest, "stamp", outcome, rows)

    @Test fun orderedGroupAndConditionalRestore() {
        val live = fixture()
        val session = PageTranslation(live.document, live.route)
        val request = start(session, live)
        check(session.receive(live, answer(request)) == Phase.Ready)
        val change = checkNotNull(session.apply(live))
        check(change.admission.slots.map { it.protectedParent } == listOf(70L, 71L))
        check(change.replacement == listOf("Karte", "Notizen"))
        check(session.complete(change, true) == Phase.Applied)
        val surface = live.document.admission.surface
        check(session.restore(surface.copy(), true) == null)
        check(session.restore(surface.copy(epoch = 5), true) == null)
        check(session.restore(surface, false) == null)
        val restore = checkNotNull(session.restore(surface, true))
        check(restore.expected == change.replacement && restore.replacement == listOf("Map", "Notes"))
        check(session.complete(change, true) == Phase.Restoring)
        check(session.complete(restore, false) == Phase.RestoreFailed)
        check(session.complete(checkNotNull(session.restore(surface, true)), true) == Phase.Restored)
    }

    @Test fun rejectReorderedMissingDuplicateOrMarkupAsWhole() {
        val live = fixture()
        val a = Literal("n0", "Karte")
        val b = Literal("n1", "Notizen")
        for (rows in listOf(listOf(b, a), listOf(a), listOf(a, a),
            listOf(a, Literal("n1", "<b>")), listOf(a, Literal("n1", " ")))) {
            val session = PageTranslation(live.document, live.route)
            val request = start(session, live)
            check(session.receive(live, answer(request, rows)) == Phase.Invalid)
            check(session.apply(live) == null)
        }
    }

    @Test fun staleInputsAndGatesRevokeConsent() {
        val live = fixture()
        val doc = live.document
        val plan = doc.admission
        for (changed in listOf(live.copy(scriptsEnabled = false), live.copy(authorized = false),
            live.copy(route = live.route.copy(destination = live.route.destination.copy(model = "other"))),
            live.copy(document = doc.copy(origin = "https://other.invalid")),
            live.copy(document = doc.copy(admission = plan.copy(generation = 9))),
            live.copy(document = doc.copy(admission = plan.copy(dependencies = mapOf("terms" to 5L)))),
            live.copy(document = doc.copy(admission = plan.copy(slots = plan.slots.map { it.copy(revision = 8) })))
        )) {
            val session = PageTranslation(doc, live.route)
            val preview = checkNotNull(session.review(live))
            check(session.approve(changed, preview) == null && session.approve(live, preview) == null)
            val second = PageTranslation(doc, live.route)
            val request = start(second, live)
            check(second.receive(changed, answer(request)) == Phase.Stale)
        }
    }

    @Test fun boundedBatchesKeepStableIdsAndRequireFreshConsent() {
        for (texts in listOf(List(17) { "a" }, listOf("a".repeat(4096), "b"))) {
            val live = fixture(texts)
            val session = PageTranslation(live.document, live.route)
            val first = start(session, live)
            check(first.rows.size == texts.size - 1)
            check(session.receive(live, answer(first, first.rows)) == Phase.Review)
            check(session.apply(live) == null)
            val last = start(session, live)
            check(first.digest != last.digest && last.rows.single().id == "n${texts.lastIndex}")
            check(session.receive(live, answer(last, last.rows)) == Phase.Ready)
        }
    }

    @Test fun equalRecaptureCannotInheritTheOriginalPreview() {
        val live = fixture()
        val session = PageTranslation(live.document, live.route)
        val shown = checkNotNull(session.review(live))
        val replaced = live.copy(document = live.document.copy())
        check(replaced == live && replaced.document !== live.document)
        check(session.approve(replaced, shown) == null)
        check(session.phase == Phase.Stale && session.approve(live, shown) == null)
    }

    @Test fun delayedDuplicateCannotHideChangedDependenciesBetweenBatches() {
        for (inFlight in listOf(false, true)) {
            val dependencies = mutableMapOf("terms" to 4L)
            val base = fixture(List(17) { "word $it" })
            val live = base.copy(document = base.document.copy(
                admission = base.document.admission.copy(dependencies = dependencies)))
            val session = PageTranslation(live.document, live.route)
            val first = start(session, live)
            val duplicate = answer(first, first.rows)
            check(session.receive(live, duplicate) == Phase.Review)
            val next = checkNotNull(session.review(live))
            val pending = if (inFlight) checkNotNull(session.approve(live, next)) else null
            val expected = if (inFlight) Phase.Pending else Phase.Review
            check(session.receive(live, duplicate) == expected)
            dependencies["terms"] = 5L
            check(session.receive(live, duplicate) == Phase.Stale)
            dependencies["terms"] = 4L
            if (pending != null) check(session.receive(live, answer(pending, pending.rows)) == Phase.Stale)
            check(session.approve(live, next) == null && session.apply(live) == null)
        }
    }

    @Test fun retryOnlyWhenDefinitelyUnprocessed() {
        val live = fixture()
        val session = PageTranslation(live.document, live.route)
        val first = start(session, live)
        check(session.receive(live, answer(first, emptyList(), Outcome.NotProcessed)) == Phase.Backpressure)
        check(session.review(live) == null)
        val preview = checkNotNull(session.retry(live))
        val next = checkNotNull(session.approve(live, preview))
        check(first.operation != next.operation && first.digest == next.digest)
        check(session.receive(live, answer(first)) == Phase.Pending)
        check(session.receive(live, answer(next, emptyList(), Outcome.AckUnknown)) == Phase.Unknown)
        check(session.retry(live) == null)
    }

    @Test fun badSourceHashOrResponseEnvelopeCannotApply() {
        val live = fixture()
        val doc = live.document
        val wrong = doc.copy(segments = doc.segments.reversed())
        check(runCatching { PageTranslation(wrong, live.route) }.isFailure)
        val session = PageTranslation(doc, live.route)
        val req = start(session, live)
        check(session.receive(live, Result(req.operation, "wrong", "stamp", Outcome.Accepted,
            req.rows)) == Phase.Unknown)
        check(session.apply(live) == null)
    }

    @Test fun mutationInvalidatesShownPreviewAndInFlightResult() {
        val live = fixture()
        val shownOwner = PageTranslation(live.document, live.route)
        val shown = checkNotNull(shownOwner.review(live))
        shownOwner.invalidate()
        check(shownOwner.approve(live, shown) == null)
        val pending = PageTranslation(live.document, live.route)
        val request = start(pending, live)
        pending.invalidate()
        check(pending.receive(live, answer(request)) == Phase.Stale)
        check(pending.apply(live) == null)
    }

    private fun prose(texts: List<String>, parents: List<Long> = List(texts.size) { 1L }): Live {
        val live = fixture(texts)
        val doc = live.document
        val slots = doc.admission.slots.mapIndexed { i, slot -> slot.copy(protectedParent = parents[i]) }
        val site = ScopeStore.Scope("profile", ScopeStore.Kind.Site, doc.origin)
        return live.copy(document = doc.copy(admission = doc.admission.copy(slots = slots),
            memory = ScopeStore.Key(ScopeStore.Binding(site, "ja", "de")),
            segments = texts.map { Segment(it, Semantic.Prose) }))
    }

    @Test fun wholeIntervalsMoveAcrossBothRequestLimits() {
        for (prefix in listOf(List(15) { "前" }, listOf("前".repeat(4094)))) {
            val live = prose(prefix + listOf("甲", "乙", "丙"),
                prefix.indices.map { it.toLong() } + listOf(900L, 901L, 900L))
            val session = PageTranslation(live.document, live.route)
            val first = start(session, live)
            check(first.rows.map { it.text } == prefix)
            check(session.receive(live, answer(first, first.rows)) == Phase.Review)
            check(session.apply(live) == null)
            val second = start(session, live)
            check(second.digest != first.digest && second.operation != first.operation)
            check(second.rows.map { it.id } == (prefix.size until prefix.size + 3).map { "n$it" })
            check(session.receive(live, answer(second, second.rows)) == Phase.Ready)
            check(checkNotNull(session.apply(live)).expected == prefix + listOf("甲", "乙", "丙"))
        }
    }

    @Test fun malformedSecondGroupCannotCommitTheAcceptedPrefix() {
        val live = prose(List(15) { "甲" } + listOf("地図", "注釈"),
            (1L..15L).toList() + listOf(16L, 16L))
        val session = PageTranslation(live.document, live.route)
        val first = start(session, live)
        check(session.receive(live, answer(first, first.rows)) == Phase.Review)
        val second = start(session, live)
        check(session.receive(live, answer(second, second.rows.reversed())) == Phase.Invalid)
        check(session.apply(live) == null && session.review(live) == null)
    }

    @Test fun indivisibleOversizeFailsBeforeReview() {
        for (texts in listOf(List(16) { "字" }, listOf("字".repeat(4094), "字字"))) {
            val exact = prose(texts)
            check(start(PageTranslation(exact.document, exact.route), exact).rows.size == texts.size)
            val over = prose(texts + "字")
            check(runCatching { PageTranslation(over.document, over.route) }
                .exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun inlineContextIsLocalContiguousAndImmutable() {
        val source = prose(listOf("甲","乙","丙","丁","戊","己","庚","辛"),
            listOf(8100L,8100L,47L,59L,59L,47L,6L,6L))
        val reducer = PageTranslation(source.document,source.route)
        val shown = checkNotNull(reducer.review(source))
        check(shown.inlineRuns == listOf(0..1, 3..4, 6..7))
        check(runCatching { (shown.inlineRuns as MutableList<IntRange>).clear() }.isFailure)
        val approved = checkNotNull(reducer.approve(source,shown))
        check(approved.inlineRuns == shown.inlineRuns && approved.digest == shown.digest)
        check(approved.rows.map { it.text } == source.document.segments.map { it.text })
        check(runCatching { (approved.inlineRuns as MutableList<IntRange>).clear() }.isFailure)
    }

    @Test fun nextBatchUsesLocalOffsetsWithoutChangingStableIds() {
        val prefix = List(15) { "前" }
        val source = prose(prefix + listOf("甲","乙"), prefix.indices.map { it.toLong() } + listOf(700L,700L))
        val reducer = PageTranslation(source.document,source.route)
        val first = start(reducer,source)
        check(first.inlineRuns.isEmpty() && first.rows.size==15)
        check(reducer.receive(source,answer(first,first.rows))==Phase.Review)
        val second = start(reducer,source)
        check(second.inlineRuns==listOf(0..1) && second.rows.map { it.id }==listOf("n15","n16"))
    }

    @Test fun japaneseInlineWordGapsAndExactRestore() {
        val original = listOf("地図", "と", "注釈", "を見て。")
        val live = prose(original)
        val session = PageTranslation(live.document, live.route)
        val request = start(session, live)
        val values = listOf("Karte", " und ", "Anmerkungen", " ansehen.")
        val rows = values.mapIndexed { i, text -> Literal("n$i", text) }
        check(session.receive(live, inlineResult(live.document, answer(request, rows))) == Phase.Ready)
        val change = checkNotNull(session.apply(live))
        check(change.replacement == values)
        check(change.replacement.joinToString("") == "Karte und Anmerkungen ansehen.")
        check(session.complete(change, true) == Phase.Applied)
        val undo = checkNotNull(session.restore(live.document.admission.surface, true))
        check(undo.expected == values && undo.replacement == original)
        check(session.complete(undo, true) == Phase.Restored)
    }

    @Test fun edgesRespectExistingWhitespaceAndNeverCrossGroups() {
        val live = prose(listOf(" 甲", "乙", "丙 ", "丁", "戊"), listOf(1L, 1L, 1L, 1L, 5L))
        val request = start(PageTranslation(live.document, live.route), live)
        val rows = listOf("  A  ", " B ", "C  ", " D ", "E").mapIndexed { i, s -> Literal("n$i", s) }
        val normalized = inlineResult(live.document, answer(request, rows))
        check(normalized.rows.map { it.text } == listOf(" A", " B ", "C ", "D", "E"))
    }

    @Test fun invalidInlineReplyRetiresOnlyItsOwnOperation() {
        val live = prose(listOf("地図", "と", "注釈", "を見て。"))
        val a = Literal("n0", "Karte")
        val b = Literal("n1", " und ")
        val c = Literal("n2", "Anmerkungen")
        val d = Literal("n3", " ansehen.")
        for (rows in listOf(listOf(c, b, a, d), listOf(a, b, d), listOf(a, b, a, d),
            listOf(a, Literal("n1", "\tund "), c, d))) {
            val session = PageTranslation(live.document, live.route)
            val request = start(session, live)
            val old = Result("old", request.digest, "stamp", Outcome.Accepted, rows)
            check(session.receive(live, inlineResult(live.document, old)) == Phase.Pending)
            check(session.receive(live, inlineResult(live.document, answer(request, rows))) == Phase.Invalid)
            check(session.apply(live) == null && session.retry(live) == null)
        }
    }

    @Test fun exactMultilingualTargetAndUndoWithoutStructureChanges() {
        val input = listOf("地図を開く", "Open notes", "ABC-42")
        val base = fixture(input)
        fun target(code: String): Live {
            val selected = checkNotNull(Target.fromCode(code))
            val binding = base.document.memory.binding.copy(source = "und", target = code)
            return base.copy(document = base.document.copy(memory = ScopeStore.Key(binding)),
                route = base.route.copy(target = selected))
        }
        val outcomes = mapOf(
            "zh-Hans" to listOf("打开地图", "打开笔记", "ABC-42"),
            "zh-Hant" to listOf("開啟地圖", "開啟筆記", "ABC-42"),
            "ar" to listOf("افتح الخريطة", "افتح ملاحظات Mia 42", "ABC-42")
        )
        val digests = mutableSetOf<String>()
        for ((code, output) in outcomes) {
            val live = target(code)
            val session = PageTranslation(live.document, live.route)
            val request = start(session, live)
            check(request.route.target.code == code && request.rows.map { it.text } == input)
            check(digests.add(request.digest))
            check(session.receive(live, answer(request, request.rows.zip(output).map { (row, value) ->
                Literal(row.id, value)
            })) == Phase.Ready)
            val change = checkNotNull(session.apply(live))
            check(change.expected == input && change.replacement == output)
            check(change.admission.slots == live.document.admission.slots)
            check(session.complete(change, true) == Phase.Applied)
            val restore = checkNotNull(session.restore(live.document.admission.surface, true))
            check(restore.expected == output && restore.replacement == input)
            check(session.complete(restore, true) == Phase.Restored)
        }
        val simplified = target("zh-Hans")
        val traditional = target("zh-Hant")
        val pending = PageTranslation(simplified.document, simplified.route)
        val reviewed = checkNotNull(pending.review(simplified))
        check(pending.approve(traditional, reviewed) == null)
        val inflight = PageTranslation(simplified.document, simplified.route)
        val sent = start(inflight, simplified)
        check(inflight.receive(traditional, answer(sent, sent.rows)) == Phase.Stale)
        check(inflight.apply(traditional) == null)
    }

}
