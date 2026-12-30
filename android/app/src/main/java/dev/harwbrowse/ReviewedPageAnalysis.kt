package dev.harwbrowse

import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.Semantic
import dev.harwbrowse.translation.WorldPolicy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class PageAnalysisRole(val title: String) {
    Terminology("Begriffe und Namen"), Continuity("Beziehungen"), Verification("Überprüfung")
}

/** Configuration discovery is a read-only hint, not a provider grant.
 * Configured but unavailable roles remain visible and selected until the user
 * explicitly removes them from this page review. */
internal data class PageRoleConfiguration(
    val configured: Set<PageAnalysisRole>, val executable: Set<PageAnalysisRole>
) {
    init { require(executable.all { it in configured }) }
    fun canPrepare(roles: Set<PageAnalysisRole>) = roles.all { it in executable }
    fun permitsExistingAutoRule() = configured.isEmpty()
}

internal data class AnalysisRange(val role: PageAnalysisRole, val first: Int, val count: Int)
internal data class AnalysisCall(
    val range: AnalysisRange, val choice: HarwPageChoice, val endpoint: String,
    val inputBytes: Int, val outputLimit: Int
)

/** Correlation never replaces a live account lease or the native receipt check. */
internal fun reviewedExternalRow(
    call: AnalysisCall, reviewId: ULong, index: Int, receiptReview: ULong, receiptIndex: UInt,
    destination: HarwPageChoice, inputBytes: Int, outputLimit: UInt
) = call.choice.accountRef != null && call.choice == destination && call.endpoint == PLAN_ANALYSIS_ENDPOINT &&
    reviewId == receiptReview && index == receiptIndex.toInt() && inputBytes == call.inputBytes &&
    outputLimit.toInt() == call.outputLimit

internal const val ANALYSIS_BYTES = 12 * 1024
internal const val HINT_BYTES_PER_BATCH = 2048

/** Keep original ordinals and whole inline groups. Never compact the frame,
 * bridge a navigation gap or silently drop the end of a long document. Native
 * preparation checks the exact JSON size and model limits again. */
internal fun analysisRanges(frame: RenderIr, roles: Set<PageAnalysisRole>): List<AnalysisRange> =
    partitionAnalysis(frame, roles, expansion = 2)

private fun partitionAnalysis(
    frame: RenderIr, roles: Set<PageAnalysisRole>, expansion: Int
): List<AnalysisRange> {
    require(roles.isNotEmpty() && frame.slots.size in 1..512)
    val slots = frame.slots
    val result = mutableListOf<AnalysisRange>()
    for (role in PageAnalysisRole.entries.filter { it in roles }) {
        val verify = role == PageAnalysisRole.Verification
        var first = 0
        var count = 0
        var bytes = 0
        fun flush() {
            if (count > 0) result += AnalysisRange(role, first, count)
            count = 0
            bytes = 0
        }
        var i = 0
        while (i < slots.size) {
            val start = i
            val head = slots[i]
            var size = 0
            var margin = 0
            do {
                val row = slots[i++]
                require(row.semantic == head.semantic)
                val utf8 = row.text.encodeToByteArray().size
                val text = utf8 + row.text.count { it == '"' || it == '\\' }
                size += 80 + if (verify) text * 2 else text
                // The unsent identity probe measures two source strings. Allow
                // the candidate to grow toward the document compiler estimate.
                if (verify) margin += (2 * utf8 + 8 - text) * expansion / 2
            } while (i < slots.size && slots[i].group == head.group)
            if (head.semantic !in setOf(Semantic.Heading, Semantic.Prose, Semantic.Footnote)) {
                flush()
                continue
            }
            val group = i - start
            require(group <= 64 && size <= ANALYSIS_BYTES - 128)
            // A single group must remain intact even when the extra margin
            // alone would put it over the limit. Native checks actual bytes.
            val planned = minOf(size + margin, ANALYSIS_BYTES - 128)
            if (count + group > 64 || bytes + planned > ANALYSIS_BYTES - 128) flush()
            if (count == 0) first = start
            count += group
            bytes += planned
        }
        flush()
    }
    val checks = result.count { it.role == PageAnalysisRole.Verification }
    // At most three local packing passes (full, half, no extra margin).
    // Keep otherwise viable eight-call plans. Never repack after approval.
    if (checks > 8 && expansion > 0) return partitionAnalysis(frame, roles, expansion - 1)
    require(result.isNotEmpty() && checks <= 8 && result.size - checks <= 8)
    return result
}

internal const val PLAN_ANALYSIS_ENDPOINT = "ChatGPT · Responses"

private fun HarwPageChoice.validRecipient(endpoint: String): Boolean =
    if (accountRef == null) provider.isNotBlank() && provider != "chatgpt-plan" &&
        model.isNotBlank() && endpoint.isNotBlank() && endpoint != PLAN_ANALYSIS_ENDPOINT
    else provider == "chatgpt-plan" && ArticleApproval.validModel(model) &&
        accountRef.matches(Regex("[a-f0-9]{64}")) && endpoint == PLAN_ANALYSIS_ENDPOINT

internal fun liveAnalysisAccount(routes: Collection<HarwPageChoice>, revision: Long?, status: ChatGptStatus?): Boolean {
    val external = routes.filter { it.accountRef != null }
    if (external.isEmpty()) return true
    return status != null && status.canTranslate && status.revision == revision &&
        external.all { choice -> choice.validRecipient(PLAN_ANALYSIS_ENDPOINT) &&
            choice.accountRef == status.accountRef && status.models.any { it.slug == choice.model } }
}

/** Native document preview already reserves the hint envelope for every batch.
 * Verification is reserved at the native maximum, then reviewed again against
 * the actual candidate. Neither disclosure is an automatic website grant. */
internal class PageAnalysisReview(
    val frame: RenderIr, val target: String, roles: Set<PageAnalysisRole>,
    val document: HarwDocumentReview, calls: List<AnalysisCall>
) {
    val before = calls.filter { it.range.role != PageAnalysisRole.Verification }
    val checks = calls.filter { it.range.role == PageAnalysisRole.Verification }
    val requests = document.requests.toLong() + calls.size
    val inputBytes = document.inputBytes.toLong() + calls.sumOf { it.inputBytes.toLong() }
    val outputTokens = document.reservedOutputTokens.toLong() + calls.sumOf { it.outputLimit.toLong() }

    init {
        require(target.isNotBlank() && document.choice.validRecipient(document.endpoint))
        require(document.count == frame.slots.size && document.parallelism in 1..document.requests)
        require(document.inputBytes in 1..192 * 1024 && document.reservedOutputTokens > 0)
        require(requests in 1L..32L && inputBytes in 1L..384 * 1024L && outputTokens in 1L..65536L)
        require(before.isEmpty() || document.inputBytes > document.requests * HINT_BYTES_PER_BATCH)
        require(calls.map { it.range } == analysisRanges(frame, roles))
        require(calls.all { it.choice.validRecipient(it.endpoint) &&
            it.outputLimit in 1..2048 && it.inputBytes in 1..ANALYSIS_BYTES })
        require((calls.mapNotNull { it.choice.accountRef } + listOfNotNull(document.choice.accountRef)).distinct().size <= 1)
        require(checks.all { it.inputBytes == ANALYSIS_BYTES })
        require(calls.groupBy { it.range.role }.values.all { rows ->
            rows.all { it.choice == rows.first().choice && it.endpoint == rows.first().endpoint }
        })
    }

    fun accepts(actual: HarwDocumentReview): Boolean {
        if (before.isEmpty()) return actual == document
        val minBytes = document.inputBytes - document.requests * HINT_BYTES_PER_BATCH
        return actual.inputBytes in minBytes..document.inputBytes &&
            actual.copy(inputBytes = document.inputBytes) == document
    }

    fun acceptsChecks(actual: List<AnalysisCall>) = checks.size == actual.size &&
        checks.zip(actual).all { (reserved, row) ->
            row.inputBytes in 1..reserved.inputBytes && row.copy(inputBytes = reserved.inputBytes) == reserved
        }
}

internal data class CandidateReview(val values: List<String>, val calls: List<AnalysisCall>)

/** The SDK owns the evidence and one-shot handoff. No model text or findings
 * supplied by the host can become native hints. Close revokes the entire job. */
internal interface PageAnalysisJob : AutoCloseable {
    val review: PageAnalysisReview
    fun accountCurrent(): Boolean
    suspend fun rolesCurrent(): Boolean
    suspend fun analyze(index: Int, capture: suspend () -> RenderIr)
    suspend fun finishAnalysis(fresh: RenderIr): HarwDocumentReview
    suspend fun translate(capture: suspend () -> RenderIr): List<String>
    suspend fun prepareChecks(fresh: RenderIr): List<AnalysisCall>
    suspend fun verify(index: Int, capture: suspend () -> RenderIr)
    suspend fun finishChecks(fresh: RenderIr): Boolean
}

/** Called only inside dispatchReviewedDocument. That fence alone applies
 * the final complete candidate after another successful renderer check. */
internal suspend fun PageAnalysisJob.executeReviewed(
    approved: PageAnalysisReview, capture: suspend () -> RenderIr,
    approveChecks: suspend (CandidateReview) -> Boolean
): List<String> {
    check(approved === review)
    suspend fun fresh(): RenderIr {
        currentCoroutineContext().ensureActive()
        val live = capture()
        currentCoroutineContext().ensureActive()
        check(live === approved.frame && accountCurrent() && rolesCurrent())
        return live
    }
    approved.before.indices.forEach { analyze(it, ::fresh) }
    if (approved.before.isNotEmpty()) check(approved.accepts(finishAnalysis(fresh())))
    val values = translate(::fresh).toList()
    check(values.size == approved.document.count && values.all(WorldPolicy::literal))
    if (approved.checks.isNotEmpty()) {
        val actual = prepareChecks(fresh()).toList()
        check(approved.acceptsChecks(actual))
        check(approveChecks(CandidateReview(values, actual)))
        actual.indices.forEach { verify(it, ::fresh) }
        check(finishChecks(fresh()))
    }
    check(rolesCurrent() && accountCurrent())
    return values
}
