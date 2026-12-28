package dev.harwbrowse

import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.RenderIrSlot
import dev.harwbrowse.translation.Semantic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** No SDK, credentials, WebView or transport. Exercise the same dispatch and
 * final apply fence as the production document consumer. */
class PageRoleWorkflowTest {
    private class Fixture(secondSemantic: Semantic = Semantic.Prose) : PageRoleAdapter {
        val frame = RenderIr("fixture", "visit", 1, 2, listOf(
            RenderIrSlot(1, 1, Semantic.Heading, "第一章"),
            RenderIrSlot(2, 2, secondSemantic, "朝です。")
        ))
        val translated = listOf("Chapter one", "Morning.")
        var expected = translated
        var applied: List<String>? = null
        var hintSupport = true
        var legacyOnly = false
        var reportedBytes: Int? = null
        var received: PageTranslationHints? = null
        val roleFrames = mutableMapOf<PageRole, RenderIr>()
        var compile: (List<String>, List<PageHint>) -> List<String> = { values, _ -> values }
        val routes = PageRole.entries.associateWith { role ->
            val plan = role == PageRole.Translation || role == PageRole.Verification
            val choice = if (plan) HarwPageChoice("chatgpt-plan", "fixture", "a".repeat(64))
                else HarwPageChoice("local", "fixture-" + role.name)
            PageRoleBinding(role, choice, if (plan) "ChatGPT" else "fixture.invalid", 1)
        }.toMutableMap()
        val opened = mutableListOf<PageRole>()
        val sent = mutableListOf<PageRole>()
        val cancelled = mutableListOf<PageRole>()
        val released = mutableListOf<PageRole>()
        var applies = 0
        var afterRelease: (PageRole) -> Unit = {}
        var source = true
        var foreground = true
        var quoteChange: (HarwDocumentReview) -> HarwDocumentReview = { it }
        var openChange: (HarwDocumentReview) -> HarwDocumentReview = { it }
        var during: suspend (PageRole) -> Unit = {}
        var result: (PageRole) -> PageRoleResult = { role ->
            when (role) {
                PageRole.Terminology -> PageRoleResult.Terms(listOf(PageFinding(1, "章", "Chapter")))
                PageRole.Continuity -> PageRoleResult.Relations(listOf(PageFinding(2, "朝", "Morning scene")))
                PageRole.Translation -> PageRoleResult.Translation(translated)
                PageRole.Verification -> PageRoleResult.Verification(true)
            }
        }

        override fun resolve(role: PageRole) = routes[role]
        override suspend fun quote(binding: PageRoleBinding, frame: RenderIr, target: Target): HarwDocumentReview {
            check(target == Target.English)
            roleFrames[binding.role] = frame
            return quoteChange(HarwDocumentReview(binding.choice, binding.endpoint, frame.slots.size,
                if (binding.role == PageRole.Translation) 10 else 1, 200, 1000))
        }

        override suspend fun quoteWithHints(
            disclosure: PageHintDisclosure, frame: RenderIr, target: Target
        ) = if (hintSupport) quote(disclosure.destination, frame, target) else null

        override suspend fun open(input: PageRoleInput): PageRolePermit {
            val role = input.step.binding.role
            check(opened == released)
            check(input.frame == roleFrames[role] && input.target == Target.English)
            if (role != PageRole.Translation) check(input.hints == null)
            if (role == PageRole.Verification) check(input.candidate == expected)
            else check(input.candidate == null)
            opened.add(role)
            val actual = openChange(input.step.budget)
            suspend fun request(verify: suspend () -> Boolean, context: PageTranslationHints? = null): PageRoleResult {
                if (context != null) {
                    check(role == PageRole.Translation)
                    received = context
                }
                repeat(actual.requests) {
                    check(verify())
                    sent.add(role)
                    during(role)
                    check(verify())
                }
                val answer = result(role)
                return if (context != null && answer is PageRoleResult.Translation)
                    PageRoleResult.Translation(compile(answer.values, context.items)) else answer
            }
            if (role == PageRole.Translation) {
                val prepared = input.hints
                if (prepared != null && !legacyOnly) {
                    return HintedTranslationRolePermit(input, object : HintedDocumentPermit {
                        override val hints: PageTranslationHints = prepared
                        override val encodedHintBytes = reportedBytes ?: (prepared.payloadBytes + 32 * prepared.items.size)
                        override val review = actual.copy(inputBytes = actual.inputBytes + encodedHintBytes)
                        override suspend fun execute(
                            fresh: RenderIr, hints: PageTranslationHints, verify: suspend () -> Boolean
                        ): List<String> {
                            check(fresh === frame && hints === prepared)
                            return (request(verify, hints) as PageRoleResult.Translation).values
                        }
                        override fun cancel() { cancelled.add(role) }
                        override fun close() { released.add(role); afterRelease(role) }
                    })
                }
                return TranslationRolePermit(input, object : HarwDocumentPermit {
                    override val review = actual
                    override suspend fun execute(fresh: RenderIr, verify: suspend () -> Boolean): List<String> {
                        check(fresh === frame)
                        return (request(verify) as PageRoleResult.Translation).values
                    }
                    override fun cancel() { cancelled.add(role) }
                    override fun close() { released.add(role); afterRelease(role) }
                })
            }
            return object : PageRolePermit {
                override val input = input
                override val review = actual
                override suspend fun execute(verify: suspend () -> Boolean) = request(verify)
                override fun cancel() { cancelled.add(role) }
                override fun close() { released.add(role); afterRelease(role) }
            }
        }

        suspend fun prepare(roles: Set<PageRole> = PageRole.entries.reversed().toSet()) =
            PageRoleWorkflow.prepare(frame, Target.English, roles, this) { foreground }

        suspend fun run(workflow: PageRoleWorkflow, shown: PageWorkflowReview = workflow.review) =
            workflow.confirm(shown, { source }, { fresh, values ->
                check(fresh === frame && values == expected && opened == released)
                applied = values
                applies++
                true
            }, {})
    }

    @Test fun explicitReviewAccountsForAllRequestsAndOnlyOneAtomicPatch() = runBlocking {
        val f = Fixture()
        val workflow = f.prepare()
        val review = workflow.review
        check(f.opened.isEmpty() && f.sent.isEmpty())
        check(review.requests == 13L && review.inputBytes == 800L + 4096L && review.reservedOutputTokens == 4000L)
        check(review.steps.map { it.binding } == PageRole.entries.map { f.routes.getValue(it) })
        check(review.steps.filter { it.receivesCandidate }.single().binding.role == PageRole.Verification)
        val suggestions = f.run(workflow)
        check(suggestions.keys == setOf(PageRole.Terminology, PageRole.Continuity))
        check(f.opened == PageRole.entries && f.released == f.opened && f.cancelled.isEmpty())
        check(f.sent.size == 13 && f.applies == 1)
        check(runCatching { f.run(workflow) }.isFailure)
        check(f.sent.size == 13 && f.applies == 1)
    }

    @Test fun reviewedHintsReachOnlyThePinnedTranslationPermitAndChangeItsCandidate() = runBlocking {
        val f = Fixture()
        f.expected = listOf("Part one", "Dawn.")
        val normal = f.result
        f.result = { role -> when (role) {
            PageRole.Terminology -> PageRoleResult.Terms(listOf(PageFinding(1, "章", "Part")))
            PageRole.Continuity -> PageRoleResult.Relations(listOf(PageFinding(2, "朝", "Dawn")))
            else -> normal(role)
        } }
        f.compile = { base, items ->
            check(items.map { it.role } == listOf(PageRole.Terminology, PageRole.Continuity))
            val hints = items.associate { it.finding.slot to it.finding }
            check(hints.getValue(1L).evidence == "章" && hints.getValue(2L).evidence == "朝")
            listOf(base[0].replace("Chapter", hints.getValue(1L).text),
                base[1].replace("Morning", hints.getValue(2L).text))
        }
        val workflow = f.prepare()
        val disclosure = checkNotNull(workflow.review.hintTransfer)
        check(disclosure.sources == listOf(f.routes[PageRole.Terminology], f.routes[PageRole.Continuity]))
        check(disclosure.destination == f.routes[PageRole.Translation])
        check(disclosure.maxBytes == 4096 && workflow.review.inputBytes == 4896L)
        check(f.sent.isEmpty())
        f.run(workflow)
        check(f.received?.disclosure === disclosure && f.applied == f.expected && f.applied != f.translated)
        check(f.applies == 1 && f.sent.size == 13)
    }

    @Test fun badEvidenceAndNavigationTextCannotBecomeHints() = runBlocking {
        val invalid = listOf(
            listOf(PageFinding(2, "章", "wrong source")),
            listOf(PageFinding(9, "章", "unknown slot")),
            listOf(PageFinding(1, "章", "one"), PageFinding(1, "章", "two")),
            List(9) { PageFinding(1, "章", "value") },
            listOf(PageFinding(1, "章", "界".repeat(700))),
            listOf(PageFinding(1, "章", "\\".repeat(1010)))
        )
        for (rows in invalid) {
            val f = Fixture()
            f.result = { PageRoleResult.Terms(rows) }
            check(runCatching { f.run(f.prepare()) }.isFailure)
            check(f.opened == listOf(PageRole.Terminology) && f.applies == 0)
        }
        for (semantic in listOf(Semantic.Navigation, Semantic.Button, Semantic.Menu, Semantic.Label)) {
            val f = Fixture(semantic)
            val run = f.prepare()
            check(f.roleFrames.getValue(PageRole.Continuity).slots.map { it.id } == listOf(1L))
            check(f.roleFrames.getValue(PageRole.Terminology).slots.map { it.id } == listOf(1L))
            check(f.roleFrames[PageRole.Translation] === f.frame)
            // An auxiliary result that cites the excluded second slot must stop here.
            check(runCatching { f.run(run) }.isFailure)
            check(PageRole.Translation !in f.opened && f.applies == 0)
        }
    }

    @Test fun noHintSupportOverBudgetOrChangedRecipientNeverFallsBack() = runBlocking {
        val unsupported = Fixture()
        unsupported.hintSupport = false
        check(runCatching { unsupported.prepare() }.isFailure && unsupported.opened.isEmpty())
        val tooLarge = Fixture()
        tooLarge.quoteChange = { it.copy(inputBytes = 192 * 1024) }
        check(runCatching { tooLarge.prepare() }.isFailure && tooLarge.sent.isEmpty())
        for (reason in listOf("legacy", "under", "over", "changed")) {
            val f = Fixture()
            val run = f.prepare(setOf(PageRole.Terminology, PageRole.Translation))
            check(run.review.hintBytes == 2048 && run.review.inputBytes == 2448L)
            when (reason) {
                "legacy" -> f.legacyOnly = true
                "under" -> f.reportedBytes = 0
                "over" -> f.reportedBytes = 2049
                "changed" -> f.afterRelease = {
                    val old = f.routes.getValue(PageRole.Translation)
                    f.routes[PageRole.Translation] = old.copy(choice = old.choice.copy(accountRef = "b".repeat(64)))
                }
            }
            check(runCatching { f.run(run) }.isFailure)
            check(f.sent == listOf(PageRole.Terminology) && f.applies == 0)
            check(f.released == f.opened)
        }
    }

    @Test fun optionalRolesAreExplicitAndAnotherReviewCannotAuthorizeThisPage() = runBlocking {
        val f = Fixture()
        val only = setOf(PageRole.Translation)
        check(runCatching { f.prepare(setOf(PageRole.Verification)) }.isFailure)
        f.hintSupport = false
        val first = f.prepare(only)
        check(first.review.hintTransfer == null && first.review.inputBytes == 200L)
        val second = f.prepare(only)
        check(runCatching { f.run(first, second.review) }.isFailure)
        check(f.sent.isEmpty())
        first.close()
        f.run(second)
        check(f.opened == listOf(PageRole.Translation) && f.applies == 1)
    }

    @Test fun missingOrMalformedBindingAndExcessAggregateBudgetRejectBeforeOpening() = runBlocking {
        val missing = Fixture()
        missing.routes.remove(PageRole.Continuity)
        check(runCatching { missing.prepare() }.isFailure && missing.opened.isEmpty())
        val bad = Fixture()
        val binding = bad.routes.getValue(PageRole.Translation)
        bad.routes[PageRole.Translation] = binding.copy(choice = binding.choice.copy(accountRef = null))
        check(runCatching { bad.prepare() }.isFailure && bad.opened.isEmpty())
        val f = Fixture()
        f.quoteChange = { it.copy(requests = 9) }
        check(runCatching { f.prepare() }.isFailure)
        f.quoteChange = { it.copy(reservedOutputTokens = 17000) }
        check(runCatching { f.prepare() }.isFailure)
        f.quoteChange = { it.copy(requests = Int.MAX_VALUE) }
        check(runCatching { f.prepare() }.isFailure)
        f.quoteChange = { it.copy(endpoint = "other.invalid") }
        check(runCatching { f.prepare() }.isFailure && f.opened.isEmpty())
    }

    @Test fun roleProviderAccountModelEndpointAndRevisionMustAllStillMatch() = runBlocking {
        val changes: List<(PageRoleBinding) -> PageRoleBinding> = listOf(
            { it.copy(role = PageRole.Translation) },
            { it.copy(choice = it.choice.copy(provider = "local", accountRef = null)) },
            { it.copy(choice = it.choice.copy(accountRef = "b".repeat(64))) },
            { it.copy(choice = it.choice.copy(model = "other")) },
            { it.copy(endpoint = "changed.invalid") },
            { it.copy(revision = it.revision + 2) }
        )
        for (change in changes) {
            val f = Fixture()
            val run = f.prepare()
            val role = PageRole.Verification
            f.routes[role] = change(f.routes.getValue(role))
            check(runCatching { f.run(run) }.isFailure)
            check(f.opened.isEmpty() && f.applies == 0)
        }
        val f = Fixture()
        f.openChange = { it.copy(requests = it.requests + 1) }
        check(runCatching { f.run(f.prepare()) }.isFailure)
        check(f.sent.isEmpty() && f.cancelled == f.opened && f.released == f.opened)
    }

    @Test fun staleSourceOrRevokedAuthorityStopsTheBatchSequenceWithoutFallback() = runBlocking {
        for (change in listOf("source", "foreground", "binding", "transport")) {
            val f = Fixture()
            val workflow = f.prepare()
            f.during = { role ->
                if (role == PageRole.Translation) when (change) {
                    "source" -> f.source = false
                    "foreground" -> f.foreground = false
                    "binding" -> f.routes.remove(PageRole.Verification)
                    else -> error("synthetic transport failure")
                }
            }
            check(runCatching { f.run(workflow) }.isFailure)
            check(f.sent.count { it == PageRole.Translation } == 1)
            check(PageRole.Verification !in f.opened && f.applies == 0)
            check(f.cancelled == listOf(PageRole.Translation) && f.released == f.opened)
            check(runCatching { f.run(workflow) }.isFailure)
        }
    }

    @Test fun invalidOrRejectedResultsNeverReachRenderer() = runBlocking {
        val failures = listOf(
            PageRole.Terminology to PageRoleResult.Terms(listOf(PageFinding(99, "章", "wrong slot"))),
            PageRole.Continuity to PageRoleResult.Terms(emptyList()),
            PageRole.Translation to PageRoleResult.Translation(listOf("one")),
            PageRole.Translation to PageRoleResult.Translation(listOf("one", "<button>")),
            PageRole.Verification to PageRoleResult.Verification(false)
        )
        for ((failed, replacement) in failures) {
            val f = Fixture()
            val normal = f.result
            f.result = { if (it == failed) replacement else normal(it) }
            check(runCatching { f.run(f.prepare()) }.isFailure)
            check(f.applies == 0 && f.opened.last() == failed && f.released == f.opened)
        }
    }

    @Test fun verificationChecksItsOwnByteCeilingAndSourceAfterFinalPermitCloses() = runBlocking {
        val f = Fixture()
        val workflow = f.prepare()
        val verifier = workflow.review.steps.last()
        check(verifier.accepts(verifier.budget.copy(inputBytes = 150)))
        check(!verifier.accepts(verifier.budget.copy(inputBytes = 201)))
        check(!verifier.accepts(verifier.budget.copy(requests = 2)))
        f.afterRelease = { if (it == PageRole.Verification) f.source = false }
        check(runCatching { f.run(workflow) }.isFailure)
        check(f.sent.size == 13 && f.released == f.opened && f.applies == 0)
    }

    @Test fun closeCancelsInflightPermitAndCannotRearm() = runBlocking {
        val f = Fixture()
        val started = CompletableDeferred<Unit>()
        val workflow = f.prepare()
        f.during = { started.complete(Unit); awaitCancellation() }
        val job = launch { f.run(workflow) }
        started.await()
        workflow.close()
        workflow.close()
        job.join()
        check(job.isCancelled && f.applies == 0 && f.sent == listOf(PageRole.Terminology))
        check(f.cancelled == f.sent && f.released == f.sent)
        check(runCatching { f.run(workflow) }.exceptionOrNull() is IllegalStateException)
    }
}
