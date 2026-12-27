package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.Destination
import dev.harwbrowse.Outcome
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import org.junit.Test

class PageJobPipelineTest {
    private val scope = ScopeStore.Scope("profile", ScopeStore.Kind.NovelWork, "series", "work")
    private val key = ScopeStore.Key(ScopeStore.Binding(scope, "en", "de"),
        ScopeStore.Position("edition", "order", "revision", 2, 1))
    private val occurrence = ReviewedRunSlot(55uL, 17, 20, "be176b0015c424b78e9f343f8bc3014a7a701cc2eb9000b6acbc04d67dbecb8f")
    private val pin = SeriesMemoryPin(key, 1uL, 1uL, 2uL, 3uL, occurrence)
    private fun rights(fresh: Boolean = true, result: Boolean = true, resolve: Boolean = true) =
        PageJobRights(fresh, result, resolve, pause = false, resume = true, cancel = false)
    private val money = Usage(1, 100, 8)
    private val route = TranslationRoute(Destination("account", "provider", "model", "stamp"),
        Target.Deutsch, money)
    private val shown = Preview(route, "digest", 0, 1, listOf(Literal("n0", "Map")))
    private val request = Request("operation", shown.digest, route, shown.rows)
    private val order = checkNotNull(ApprovedSlotOrder.capture(listOf(OrderedTextSlot(55uL, "Map"))))
    private val source = PageJobSource(shown, key, SourceSlot("n0", 55, 2, "be176b0015c424b78e9f343f8bc3014a7a701cc2eb9000b6acbc04d67dbecb8f", 55), "capture")
    private fun grant(handle: String = "registered", limit: Usage = money, access: PageJobRights = rights()) =
        PageJobGrant(handle, source, order, 55uL, pin, limit, 1, 1000, access)
    private val approved = grant()
    private var memory: SeriesMemoryPin? = pin
    private var live: PageJobGrant? = approved
    private var now = 10L
    private val window = PageJobWindow(Usage(2, 200, 16), 50)
    private fun job(restored: Boolean = false) =
        PageJobPipeline(approved, window, { now }, { live }, { memory }, restored)
    private val done = TranslationJobObservation("registered", TranslationJobState.Completed, 2uL)
    private val digest = ByteArray(32) { 1 }

    @Test fun currentReceiptMapsOneApprovedLiteralOnlyOnce() {
        val job = job()
        check(job.start(shown, request) {})
        check(job.committed("registered", 2uL, digest) == null)
        check(job.observe(done) == TranslationJobUpdate.Accepted)
        val receipt = checkNotNull(job.committed("registered", 2uL, digest))
        check(job.deliver("other", receipt, "wrong") { error("foreign") } == Phase.Stale)
        check(job.deliver("registered", receipt, "Karte") {
            check(it.operation == request.operation && it.outcome == Outcome.Accepted)
            check(it.rows.single().id == "n0" && it.rows.single().text == "Karte")
            Phase.Ready
        } == Phase.Ready)
        check(job.deliver("registered", receipt, "again") { error("replay") } == Phase.Stale)
    }

    @Test fun budgetIntervalAndExpiryAreFailClosed() {
        check(!window.take(grant("under", Usage(1, 100, 7)), now))
        check(window.take(approved, now))
        check(!window.take(grant("other"), now + 49))
        check(!window.take(approved, now + 50))
        check(window.take(grant("other"), now + 50))
        check(!window.take(grant("third"), now + 100))
        now = 1000
        check(!job().start(shown, request) { error("expired") })
    }

    @Test fun restoredAndAmbiguousNeverRepeatWrites() {
        val running = job()
        check(!running.start(shown, request) { throw IllegalStateException() })
        check(running.step == PageJobStep.ObserveOnly)
        check(!running.start(shown, request) { error("repeat") })
        val restored = job(true)
        check(!restored.start(shown, request) { error("restored") })
        restored.observe(done)
        val receipt = checkNotNull(restored.committed("registered", 2uL, digest))
        check(restored.deliver("registered", receipt, "Karte") { error("old DOM") } == Phase.Stale)
    }

    @Test fun replacementMemoryHeadOrRevokedGrantBlocksDelivery() {
        val job = job()
        check(job.start(shown, request) {})
        job.observe(done)
        val receipt = checkNotNull(job.committed("registered", 2uL, digest))
        memory = SeriesMemoryPin(key, 1uL, 1uL, 3uL, 3uL, occurrence)
        check(job.deliver("registered", receipt, "Karte") { error("stale head") } == Phase.Stale)
        memory = pin
        live = null
        check(this.job(true).observe(done) == TranslationJobUpdate.Closed)
    }

    @Test fun resolvedJobGoesThroughCompilerAndRetainsExactRestoreValue() {
        val plan = Admission(EngineSlot("tab", 1, 2), "top", "lease", "group", 2,
            "capture", "stamp", "permit", emptyMap(), listOf(source.slot))
        val document = Document("https://example.org", plan, key, listOf(Segment("Map", Semantic.Prose)))
        val snapshot = Live(document, route, true, true)
        val renderer = PageTranslation(document, route)
        val review = checkNotNull(renderer.review(snapshot))
        val jobSource = PageJobSource(review, key, source.slot, plan.attempt)
        val issued = PageJobGrant("registered", jobSource, order, 55uL, pin, money, 1, 1000, rights())
        val pipeline = PageJobPipeline(issued, window, { now }, { issued }, { memory })
        val request = checkNotNull(renderer.approve(snapshot, review))
        check(pipeline.start(review, request) {})
        pipeline.observe(done)
        val receipt = checkNotNull(pipeline.committed(issued.handle, 2uL, digest))
        check(pipeline.deliver(issued.handle, receipt, "Karte") { renderer.receive(snapshot, it) } == Phase.Ready)
        val patch = checkNotNull(renderer.apply(snapshot))
        check(patch.expected == listOf("Map") && patch.replacement == listOf("Karte"))
        check(renderer.complete(patch, true) == Phase.Applied)
        val restore = checkNotNull(renderer.restore(plan.surface, true))
        check(restore.expected == patch.replacement && restore.replacement == patch.expected)
    }

    @Test fun restorationAndMissingRightsCannotSubmit() {
        for (access in listOf(rights(fresh = false), rights(result = false), rights(resolve = false))) {
            val registered = grant(access = access)
            val pipeline = PageJobPipeline(registered, window, { now }, { registered }, { pin })
            check(!pipeline.start(shown, request) { error("unauthorized submit") })
        }
        check(job().start(shown, request) {})
        val otherWindow = PageJobWindow(money, 0)
        check(!otherWindow.take(approved, now))
    }

    @Test fun serverAndLiveControlGrantsMustBothAllow() {
        val pipeline = job(true)
        val ready = done.copy(state = TranslationJobState.Ready)
        pipeline.observe(ready)
        check(pipeline.beginControl(ready, TranslationJobControl.Action.Pause, true) == null)
        val paused = ready.copy(state = TranslationJobState.Pending, revision = 3uL)
        pipeline.observe(paused)
        check(pipeline.beginControl(paused, TranslationJobControl.Action.Resume, false) == null)
        check(pipeline.beginControl(paused, TranslationJobControl.Action.Resume, true) != null)
    }
}
