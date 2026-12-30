package dev.harwbrowse

import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.RenderIrSlot
import dev.harwbrowse.translation.Semantic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Synthetic permits only. No device, credentials, native library or provider. */
class ReviewedPageAnalysisTest {
    private class Fixture : PageAnalysisJob {
        val frame = RenderIr("surface", "visit", 1, 1, listOf(
            RenderIrSlot(1, 1, Semantic.Navigation, "Menu"),
            RenderIrSlot(2, 2, Semantic.Prose, "花"),
            RenderIrSlot(3, 2, Semantic.Prose, "です。")
        ))
        val plan = HarwPageChoice("chatgpt-plan", "fixture", "a".repeat(64))
        val roles = PageAnalysisRole.entries.toSet()
        val calls = analysisRanges(frame, roles).map {
            AnalysisCall(it, plan.copy(model = it.role.name), PLAN_ANALYSIS_ENDPOINT,
                if (it.role == PageAnalysisRole.Verification) ANALYSIS_BYTES else 200, 2048)
        }
        val document = HarwDocumentReview(plan, PLAN_ANALYSIS_ENDPOINT, 3, 2, 4600, 4000)
        override val review = PageAnalysisReview(frame, "en", roles, document, calls)
        var actual = document.copy(inputBytes = 800)
        var checks = review.checks.map { it.copy(inputBytes = 430) }
        var live = frame
        var account = true
        var roleFence = true
        var invalidateAfterTranslation = false
        var ok = true
        var applyCount = 0
        var closed = false
        val events = mutableListOf<String>()
        var consent: suspend (CandidateReview) -> Boolean = { true }

        override fun accountCurrent() = account
        override suspend fun rolesCurrent() = roleFence
        override fun close() { closed = true }
        override suspend fun analyze(index: Int, capture: suspend () -> RenderIr) {
            check(capture() === frame)
            events += review.before[index].range.role.name
        }
        override suspend fun finishAnalysis(fresh: RenderIr): HarwDocumentReview {
            check(fresh === frame)
            events += "seal"
            return actual
        }
        override suspend fun translate(capture: suspend () -> RenderIr): List<String> {
            check(capture() === frame)
            events += "translate"
            if (invalidateAfterTranslation) roleFence = false
            return listOf("Menu", "Hana", "is here.")
        }
        override suspend fun prepareChecks(fresh: RenderIr): List<AnalysisCall> {
            check(fresh === frame)
            events += "quote"
            return checks
        }
        override suspend fun verify(index: Int, capture: suspend () -> RenderIr) {
            check(capture() === frame)
            events += "verify"
        }
        override suspend fun finishChecks(fresh: RenderIr) = ok
        suspend fun run(approved: PageAnalysisReview = review) {
            try {
                dispatchReviewedDocument(frame, current = { !closed && account },
                    verifySource = { live === frame && rolesCurrent() },
                    execute = { _, verify ->
                        executeReviewed(approved, { check(verify()); live }) {
                            events += "consent"
                            consent(it)
                        }
                    },
                    apply = { original, values ->
                        check(original === frame && values == listOf("Menu", "Hana", "is here."))
                        applyCount++
                        true
                    }, stage = {})
            } finally { close() }
        }
    }

    @Test fun exactReviewSealedHintsThenSecondApprovalAndOneApply() = runBlocking {
        val job = Fixture()
        check(job.review.requests == 5L && job.review.inputBytes == 4600L + 400 + ANALYSIS_BYTES)
        check(job.review.outputTokens == 10144L)
        check(job.calls.all { it.range.first == 1 && it.range.count == 2 })
        job.consent = {
            check(it.calls == job.checks && it.values[1] == "Hana" && job.applyCount == 0)
            true
        }
        job.run()
        check(job.events == listOf("Terminology", "Continuity", "seal", "translate", "quote", "consent", "verify"))
        check(job.applyCount == 1 && job.closed)
    }

    @Test fun overBudgetOrDifferentRecipientCannotUseApproval() = runBlocking {
        val base = Fixture()
        for (change in listOf(
            base.document.copy(inputBytes = 4601), base.document.copy(inputBytes = 503),
            base.document.copy(requests = 3), base.document.copy(reservedOutputTokens = 4001),
            base.document.copy(choice = base.plan.copy(accountRef = "b".repeat(64))),
            base.document.copy(choice = base.plan.copy(model = "other"))
        )) {
            val job = Fixture()
            job.actual = change
            check(runCatching { job.run() }.isFailure)
            check("translate" !in job.events && job.applyCount == 0 && job.closed)
        }
        val job = Fixture()
        check(runCatching { job.run(base.review) }.isFailure && job.events.isEmpty())
    }

    @Test fun changedVerifierAndDeclinedOrStaleCandidateCannotSend() = runBlocking {
        val changed = Fixture()
        changed.checks = changed.checks.map { it.copy(choice = changed.plan.copy(model = "other")) }
        check(runCatching { changed.run() }.isFailure && "consent" !in changed.events)
        for (mode in 0..2) {
            val job = Fixture()
            job.consent = {
                if (mode == 1) job.live = Fixture().frame
                if (mode == 2) job.account = false
                mode != 0
            }
            check(runCatching { job.run() }.isFailure)
            check("verify" !in job.events && job.applyCount == 0 && job.closed)
        }
        val rejected = Fixture()
        rejected.ok = false
        check(runCatching { rejected.run() }.isFailure)
        check("verify" in rejected.events && rejected.applyCount == 0)
    }

    @Test fun configuredRolesRequireReviewEvenWhenOneIsUnavailable() {
        val t = PageAnalysisRole.Terminology
        val v = PageAnalysisRole.Verification
        val route = HarwPageChoice("api", "fixture")
        val config = PageRoleConfiguration(mapOf(
            t to PageRoleOption(route, null),
            v to PageRoleOption(route, PageRoleBlock.LocalUnavailable)
        ))
        check(!config.permitsExistingAutoRule())
        check(!config.canPrepare(config.configured))
        check(config.canPrepare(setOf(t)))
        check(config.canPrepare(emptySet()))
        check(!config.canPrepare(setOf(PageAnalysisRole.Continuity)))
        check(PageRoleConfiguration(emptyMap()).permitsExistingAutoRule())
    }

    @Test fun workflowRoleFenceCannotBeReplacedAfterQuoteOrConsent() = runBlocking {
        val stale = Fixture()
        stale.roleFence = false
        check(runCatching { stale.run() }.isFailure)
        check(stale.events.isEmpty() && stale.applyCount == 0)
        val changedBetweenStages = Fixture()
        changedBetweenStages.invalidateAfterTranslation = true
        check(runCatching { changedBetweenStages.run() }.isFailure)
        check("quote" !in changedBetweenStages.events && changedBetweenStages.applyCount == 0)
        val changedDuringConsent = Fixture()
        changedDuringConsent.consent = { changedDuringConsent.roleFence = false; true }
        check(runCatching { changedDuringConsent.run() }.isFailure)
        check("verify" !in changedDuringConsent.events && changedDuringConsent.applyCount == 0)
    }

    @Test fun cancellationWhileWaitingForVerificationDoesNotApply() = runBlocking {
        val job = Fixture()
        val pending = CompletableDeferred<Unit>()
        job.consent = { pending.complete(Unit); awaitCancellation() }
        val task = launch { job.run() }
        pending.await()
        task.cancelAndJoin()
        check("verify" !in job.events && job.closed && job.applyCount == 0)
    }

    @Test fun mixedExactRoutesAndLimits() {
        val job = Fixture()
        val local = HarwPageChoice("api", "fixture")
        val calls = job.calls.toMutableList()
        calls[0] = calls.first().copy(choice = local, endpoint = "https://fixture.invalid")
        fun quote(document: HarwDocumentReview = job.document) =
            PageAnalysisReview(job.frame, "en", job.roles, document, calls)
        check(quote().before.first().choice == local)
        check(runCatching { quote(job.document.copy(requests = 30, inputBytes = 70000)) }.isFailure)
        check(runCatching { quote(job.document.copy(reservedOutputTokens = 65536)) }.isFailure)
        calls[0] = calls.first().copy(choice = job.plan.copy(accountRef = "b".repeat(64)), endpoint = PLAN_ANALYSIS_ENDPOINT)
        check(runCatching { quote() }.isFailure)
        calls[0] = calls.first().copy(choice = job.plan.copy(accountRef = null))
        check(runCatching { quote() }.isFailure)
        check(!liveAnalysisAccount(listOf(job.plan), null, null))
        check(liveAnalysisAccount(listOf(local), null, null))
    }

    @Test fun externalReceiptMustMatchTheReviewedRowAndBothLimits() {
        val row = Fixture().calls.first()
        fun accepts(id: ULong = 41uL, index: UInt = 0u, choice: HarwPageChoice = row.choice,
                    bytes: Int = row.inputBytes, output: UInt = 2048u) =
            reviewedExternalRow(row, 41uL, 0, id, index, choice, bytes, output)
        check(accepts())
        check(!accepts(id = 40uL))
        check(!accepts(index = 1u))
        check(!accepts(choice = row.choice.copy(accountRef = "b".repeat(64))))
        check(!accepts(choice = row.choice.copy(model = "other")))
        check(!accepts(bytes = row.inputBytes + 1))
        check(!accepts(output = 2049u))
    }

    @Test fun verificationAllowsCandidateExpansionBeforeConsent() {
        val source = "é ".repeat(266) + "!!" // 800 UTF-8 bytes
        val candidate = "à ".repeat(333) + "!" // 1,000 UTF-8 bytes
        val rows = (1L..7L).map { RenderIrSlot(it, it, Semantic.Prose, source) }
        val frame = RenderIr("surface", "visit", 1, 1, rows)
        val role = PageAnalysisRole.Verification
        val ranges = analysisRanges(frame, setOf(role))
        check(ranges == listOf(AnalysisRange(role, 0, 4), AnalysisRange(role, 4, 3)))
        fun requestBytes(count: Int, value: String): Int {
            val body = (1..count).joinToString(",") {
                """{"role":"prose","group":$it,"source":"$source","translation":"$value"}"""
            }
            return """{"source_locale":"und","target_locale":"de","rows":[$body]}""".encodeToByteArray().size
        }
        check(requestBytes(7, source) <= ANALYSIS_BYTES)
        check(requestBytes(7, candidate) > ANALYSIS_BYTES)
        check(ranges.all { requestBytes(it.count, candidate) <= ANALYSIS_BYTES })
        val terms = PageAnalysisRole.Terminology
        check(analysisRanges(frame, setOf(terms)) == listOf(AnalysisRange(terms, 0, 7)))
    }

    @Test fun verificationMarginDoesNotSplitGroupsOrInvalidateAnEightCallPlan() {
        val role = PageAnalysisRole.Verification
        val rows = (1L..40L).map { RenderIrSlot(it, it, Semantic.Prose, "字 ".repeat(200)) }
        val frame = RenderIr("surface", "visit", 1, 1, rows)
        check(analysisRanges(frame, setOf(role)) == (0..7).map { AnalysisRange(role, it * 5, 5) })
        val group = rows.take(5).map { it.copy(group = 1L) }
        val grouped = frame.copy(slots = group + rows[5])
        check(analysisRanges(grouped, setOf(role)) ==
            listOf(AnalysisRange(role, 0, 5), AnalysisRange(role, 5, 1)))
    }

    @Test fun rangesNeverSplitInlineGroupsOrSkipOverflow() {
        val rows = (1L..65L).map { RenderIrSlot(it, minOf(it, 64L), Semantic.Prose, "chapter") }
        val frame = RenderIr("surface", "visit", 1, 1, rows)
        val role = PageAnalysisRole.Terminology
        check(analysisRanges(frame, setOf(role)) == listOf(AnalysisRange(role, 0, 63), AnalysisRange(role, 63, 2)))
        val alternating = (1L..18L).map {
            RenderIrSlot(it, it, if (it % 2L == 0L) Semantic.Button else Semantic.Prose, "word")
        }
        check(runCatching { analysisRanges(frame.copy(slots = alternating), setOf(role)) }.isFailure)
    }
}
