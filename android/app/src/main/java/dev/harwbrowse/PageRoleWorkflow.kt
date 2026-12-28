package dev.harwbrowse

import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.WorldPolicy
import java.util.Collections
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

/** Page operations only. Chat approvals and saved automatic translation rules
 * cannot authorize this workflow. Declaration order is the entire schedule. */
internal enum class PageRole { Terminology, Continuity, Translation, Verification }

/** The adapter supplies a live, executable assignment. Its revision must change
 * on role, profile, credential, account or catalogue replacement, even A-B-A.
 * This is independent of any transient per-request transport lease. */
internal data class PageRoleBinding(
    val role: PageRole,
    val choice: HarwPageChoice,
    val endpoint: String,
    val revision: Long
)

internal data class PageRoleStep(val binding: PageRoleBinding, val budget: HarwDocumentReview) {
    val receivesCandidate get() = binding.role == PageRole.Verification

    // Verification must quote a ceiling before the candidate exists. It may
    // send fewer bytes, never another request or a different destination.
    fun accepts(actual: HarwDocumentReview): Boolean =
        if (!receivesCandidate) actual == budget
        else actual.inputBytes in 1..budget.inputBytes &&
            actual.copy(inputBytes = budget.inputBytes) == budget
}

private fun <T> frozen(values: List<T>): List<T> = Collections.unmodifiableList(values.toList())

/** Render all destinations and bounds before confirmation. Input bytes include
 * repeated disclosures. The token reservation is a local limit, not a price.
 * Only the verifier receives both source and translated literals. */
internal class PageWorkflowReview(
    val frame: RenderIr, val target: Target, steps: List<PageRoleStep>
) {
    val steps = frozen(steps)
    val requests = steps.sumOf { it.budget.requests.toLong() }
    val inputBytes = steps.sumOf { it.budget.inputBytes.toLong() }
    val reservedOutputTokens = steps.sumOf { it.budget.reservedOutputTokens.toLong() }

    init {
        val roles = steps.map { it.binding.role }
        require(PageRole.Translation in roles && roles == PageRole.entries.filter { it in roles })
        require(frame.slots.size in 1..512 && frame.slots.all { WorldPolicy.literal(it.text) })
        require(frame.slots.sumOf { it.text.encodeToByteArray().size.toLong() } <= 128 * 1024L)
        require(requests in 1L..32L && reservedOutputTokens in 1L..65536L)
        for ((binding, budget) in steps) {
            val choice = binding.choice
            require(binding.endpoint.isNotBlank() && choice.provider.isNotBlank())
            require(binding.revision >= 0)
            require(!choice.model.startsWith("sk-", true) && choice.model.matches(Regex("[A-Za-z0-9._:/-]{1,128}")))
            if (choice.provider == "chatgpt-plan") {
                require(ArticleApproval.validModel(choice.model))
                require(choice.accountRef?.matches(Regex("[a-f0-9]{64}")) == true)
            } else require(choice.accountRef == null)
            require(budget.choice == choice && budget.endpoint == binding.endpoint)
            require(budget.count == frame.slots.size && budget.requests in 1..32)
            require(budget.parallelism in 1..budget.requests && budget.inputBytes in 1..(192 * 1024))
            require(budget.reservedOutputTokens in 1..65536)
        }
    }
}

/** Local renderer slot references only. No model response supplies patch IDs,
 * another operation, an instruction, a destination or persistent memory. */
internal data class PageFinding(val slot: Long, val text: String)
internal sealed interface PageRoleResult {
    class Terms(val findings: List<PageFinding>) : PageRoleResult
    class Relations(val findings: List<PageFinding>) : PageRoleResult
    class Translation(val values: List<String>) : PageRoleResult
    class Verification(val accepted: Boolean) : PageRoleResult
}

/** A fresh local identity for exactly one stage. Never serialize this object. */
internal class PageRoleInput(
    val step: PageRoleStep, val frame: RenderIr, val target: Target, val candidate: List<String>?
)

internal interface PageRolePermit : AutoCloseable {
    val input: PageRoleInput
    val review: HarwDocumentReview
    /** The native adapter must enforce the sealed batch count, output budget,
     * exact payload and schema. Check verify before and after each request. */
    suspend fun execute(verify: suspend () -> Boolean): PageRoleResult
    fun cancel()
}

/** Adapt the existing compiler-owned document permit without a second
 * translation request or a second renderer application. */
internal class TranslationRolePermit(
    override val input: PageRoleInput, private val document: HarwDocumentPermit
) : PageRolePermit {
    override val review = document.review
    override suspend fun execute(verify: suspend () -> Boolean): PageRoleResult.Translation {
        check(input.step.binding.role == PageRole.Translation)
        return PageRoleResult.Translation(document.execute(input.frame, verify))
    }
    override fun cancel() = document.cancel()
    override fun close() = document.close()
}

/** Future SDK boundary. No provider fallback. resolve is a synchronous live
 * projection, including capability, grant expiry and model membership.
 * Quoting never sends data or acquires a provider lease. open prepares a
 * one-shot permit for this exact frame, target and optional candidate. */
internal interface PageRoleAdapter {
    fun resolve(role: PageRole): PageRoleBinding?
    suspend fun quote(binding: PageRoleBinding, frame: RenderIr, target: Target): HarwDocumentReview?
    suspend fun open(input: PageRoleInput): PageRolePermit?
}

/** Owned by the foreground page coroutine, like HarwLocalPagePlan. A fresh
 * review is necessary after cancellation, denial, or an uncertain send. */
internal class PageRoleWorkflow private constructor(
    val review: PageWorkflowReview,
    private val adapter: PageRoleAdapter,
    private val foreground: () -> Boolean
) : AutoCloseable {
    private val slots = review.frame.slots.toList()
    private var claimed = false
    private var closed = false
    private var running: Job? = null
    private var active: PageRolePermit? = null

    companion object {
        suspend fun prepare(
            frame: RenderIr, target: Target, requested: Set<PageRole>,
            adapter: PageRoleAdapter, foreground: () -> Boolean
        ): PageRoleWorkflow {
            require(PageRole.Translation in requested)
            val snapshot = frame.slots.toList()
            val roles = PageRole.entries.filter { it in requested }
            val steps = roles.map { role ->
                currentCoroutineContext().ensureActive()
                check(foreground() && snapshot == frame.slots)
                val binding = checkNotNull(adapter.resolve(role))
                check(binding.role == role)
                PageRoleStep(binding, checkNotNull(adapter.quote(binding, frame, target)))
            }
            currentCoroutineContext().ensureActive()
            check(snapshot == frame.slots)
            return PageRoleWorkflow(PageWorkflowReview(frame, target, steps), adapter, foreground)
                .also { check(it.current()) }
        }
    }

    private fun current() = !closed && running?.isActive != false && foreground() &&
        review.frame.slots == slots &&
        review.steps.all { adapter.resolve(it.binding.role) == it.binding }

    override fun close() {
        if (closed) return
        closed = true
        try { cancelActive() } finally { running?.cancel() }
    }

    private fun cancelActive() {
        val permit = active ?: return
        active = null
        permit.cancel()
    }

    private fun findings(rows: List<PageFinding>): List<PageFinding> {
        require(rows.size <= slots.size && rows.all { row ->
            WorldPolicy.literal(row.text) && slots.any { it.id == row.slot }
        })
        return frozen(rows)
    }

    /** Manual confirmation passes the exact object the user reviewed. Return
     * transient suggestions only after one successful atomic application. */
    suspend fun confirm(
        approved: PageWorkflowReview,
        verifySource: suspend () -> Boolean,
        apply: suspend (RenderIr, List<String>) -> Boolean,
        stage: (DocumentRunStage) -> Unit
    ): Map<PageRole, List<PageFinding>> = coroutineScope {
        check(!claimed && !closed && approved === review)
        claimed = true
        running = currentCoroutineContext().job
        val suggestions = mutableMapOf<PageRole, List<PageFinding>>()
        try {
            dispatchReviewedDocument(review.frame, ::current, verifySource, { frame, verify ->
                var candidate: List<String>? = null
                for (step in review.steps) {
                    check(verify())
                    val shared = if (step.receivesCandidate) checkNotNull(candidate) else null
                    val input = PageRoleInput(step, frame, review.target, shared)
                    val permit = checkNotNull(adapter.open(input))
                    active = permit
                    var finished = false
                    try {
                        check(permit.input === input && step.accepts(permit.review) && verify())
                        val result = permit.execute(verify)
                        check(verify())
                        val role = step.binding.role
                        when (role) {
                            PageRole.Terminology -> {
                                check(result is PageRoleResult.Terms)
                                suggestions[role] = findings(result.findings)
                            }
                            PageRole.Continuity -> {
                                check(result is PageRoleResult.Relations)
                                suggestions[role] = findings(result.findings)
                            }
                            PageRole.Translation -> {
                                check(result is PageRoleResult.Translation)
                                check(result.values.size == slots.size && result.values.all(WorldPolicy::literal))
                                candidate = frozen(result.values)
                            }
                            PageRole.Verification -> check(result is PageRoleResult.Verification && result.accepted)
                        }
                        finished = true
                    } finally {
                        try {
                            if (!finished) cancelActive()
                        } finally {
                            active = null
                            permit.close()
                        }
                    }
                }
                checkNotNull(candidate)
            }, apply, stage)
            suggestions.toMap()
        } finally {
            running = null
            closed = true
        }
    }
}
