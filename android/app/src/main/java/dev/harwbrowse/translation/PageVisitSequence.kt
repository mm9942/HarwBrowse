package dev.harwbrowse.translation

import android.os.SystemClock
import dev.harwbrowse.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

// Optional authenticated owner capability. Legacy visits still authorize exactly
// one issue. Only expose this after explicit page-wide approval. The owner
// enforces shared rate limits, settlement and grants independently at each issue.
internal interface ApprovedPageSequence : ApprovedPageVisit {
    val pageCeiling: Usage
    val minimumIntervalMs: Long
}

// This visit-local guard can only narrow the authenticated owner's authority.
// Never retry a registration or reuse a reviewed capture in another document.
internal class PageVisitWindow(
    private val grant: WorldGrant, ceiling: Usage, val intervalMs: Long,
    private val elapsed: () -> Long
) {
    private val start = elapsed()
    private var last = start
    private var remaining = ceiling
    private var capture: String? = null
    private var document: ULong? = null
    private var anchor = 0L
    private var pending: Document? = null
    private var bound = false
    private var closed = false
    var applied = 0
        private set
    init {
        require(grant.revision > 0 && grant.route.limit.requests == 1 &&
            grant.route.limit.tokens > 0 && grant.route.limit.micros >= 0 &&
            ceiling.requests in 1..8 && ceiling.covers(grant.route.limit) &&
            intervalMs in 100L..180000L)
    }

    fun current(): Boolean {
        val now = elapsed()
        if (now < last || now - start !in 0L until 180000L) closed = true
        last = now
        return !closed
    }

    fun available() = current() && pending == null && remaining.covers(grant.route.limit)

    fun reserve(source: Document, preview: Preview): Boolean {
        val a = source.admission
        val rows = a.slots
        if (!available() || source.origin != grant.origin || source.schema != 1 ||
            a.surface != grant.surface || a.frame != "top" || a.lease != grant.navigation ||
            a.permit != grant.permit || a.generation != grant.revision ||
            a.resolutionStamp != grant.route.destination.stamp || a.attempt.isBlank() ||
            (capture != null && a.attempt != capture) ||
            preview.route != grant.route || preview.index != 0 || preview.count != 1 ||
            rows.size !in 1..8 || source.segments.size != rows.size || preview.rows.size != rows.size ||
            source.segments.sumOf { it.text.length } > 4096 ||
            source.segments.sumOf { it.text.toByteArray().size } > 10240 ||
            runCatching { pageScope(grant,source.segments) }.getOrNull() != source.memory) {
            closed = true
            return false
        }
        var previous = anchor
        for ((i, slot) in rows.withIndex()) {
            val row = preview.rows[i]
            val segment = source.segments[i]
            if (slot.bindingId <= previous || slot.bindingId > 4096 ||
                slot.revision != grant.revision || slot.alias != "n$i" || slot.alias != row.id ||
                row.text != segment.text || !WorldPolicy.literal(row.text) ||
                !validInlineMember(slot.bindingId, slot.protectedParent, segment.semantic,
                    rows.getOrNull(i-1), source.segments.getOrNull(i-1)?.semantic)) {
                closed = true
                return false
            }
            previous = slot.bindingId
        }
        capture = a.attempt
        pending = source
        val amount = grant.route.limit
        remaining = Usage(remaining.requests-1,remaining.tokens-amount.tokens,remaining.micros-amount.micros)
        return true
    }

    fun bind(id: ULong, revision: ULong): Boolean {
        if (!current() || pending == null || bound || id == 0uL || revision != grant.revision.toULong() ||
            (document != null && id != document)) {
            closed = true
            return false
        }
        bound = true
        document = id
        return true
    }

    fun acknowledge(count: Int, lastNode: Long): Boolean {
        if (!current() || !bound || document == null || count != applied+1 ||
            pending?.admission?.slots?.lastOrNull()?.bindingId != lastNode) {
            closed = true
            return false
        }
        bound = false
        pending = null
        applied = count
        anchor = lastNode
        return true
    }
}

// Called on main after Tab.bindCurrent. One isolated document, one approved
// visit, one fresh native first issuance per whole protected batch. Never scroll.
internal suspend fun IsolatedWorldArticleBridge.translateVisit(
    visit: ApprovedPageVisit, foreground: () -> Boolean,
    progress: (Int) -> Unit = {}
): WorldState {
    suspend fun waitFor(action: ((WorldState) -> Unit) -> Unit): WorldState {
        val result = kotlinx.coroutines.CompletableDeferred<WorldState>()
        action { result.complete(it) }
        return result.await()
    }
    try {
        val saved = visit.grant
        val sequence = visit as? ApprovedPageSequence
        val ceiling = sequence?.pageCeiling ?: saved.route.limit
        val interval = sequence?.minimumIntervalMs ?: 100L
        val window = PageVisitWindow(saved, ceiling, interval, SystemClock::elapsedRealtime)
        fun authorized() = foreground() && window.current() && visit.grant == saved &&
            (sequence == null || (sequence.pageCeiling == ceiling && sequence.minimumIntervalMs == interval)) &&
            WorldPolicy.matches(saved, visit.current(), false) && saved.shareWithPage && saved.restoreAllowed &&
            saved.route.destination.route !in setOf("https://api.openai.com/v1/responses","openai-chatgpt-plan")
        if (!authorized() || sections != 0 || state != WorldState.Ready) return WorldState.Stale
        return whileAttached {
            while (window.available()) {
                currentCoroutineContext().ensureActive()
                if (!authorized()) return@whileAttached WorldState.Stale
                val read = if (window.applied == 0) waitFor { capture(0,8,it) }
                    else waitFor { nextPairedBatch(it) }
                if (!authorized()) return@whileAttached WorldState.Stale
                if (read == WorldState.Applied && window.applied > 0) break
                if (read != WorldState.Review) return@whileAttached WorldState.Stale
                val (source, shown) = reviewedPage() ?: return@whileAttached WorldState.Stale
                if (!window.reserve(source,shown) || !checkOriginal(source) || !authorized())
                    return@whileAttached WorldState.Stale
                val issued = visit.firstIssue(source,shown) ?: return@whileAttached WorldState.Stale
                var transferred = false
                val outcome = try {
                    if (!authorized() || !ownsOriginal(source) || issued.original !== source ||
                        issued.reviewed !== shown || !issued.current() ||
                        !window.bind(issued.document,issued.revision)) return@whileAttached WorldState.Stale
                    transferred = true
                    runApprovedPage(issued, ::authorized)
                } finally {
                    if (!transferred) issued.close()
                }
                if (outcome != WorldState.Applied) return@whileAttached outcome
                if (!authorized() || !window.acknowledge(sections,lastNode))
                    return@whileAttached WorldState.Stale
                progress(window.applied)
                if (!window.available()) break
                delay(window.intervalMs)
            }
            if (window.applied > 0 && authorized()) WorldState.Applied else WorldState.Stale
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return WorldState.Unknown
    }
}
