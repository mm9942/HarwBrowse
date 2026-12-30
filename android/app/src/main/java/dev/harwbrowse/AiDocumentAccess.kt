package dev.harwbrowse

import java.text.Normalizer
import java.util.Collections

// Host-owned port. A UIA, translation job or agent never receives this object.
// Sample the committed document, classifications, permissions and revisions together
// on the foreground controller thread. Missing proof or an uncertain host returns null.
internal fun interface AiNativeAuthority {
    fun current(): AiLive?
}

internal sealed class AiRead(val operation: AiOperation) {
    object Observe : AiRead(AiOperation.Observe)
    class LocalFind(val literal: String, val limit: Int) : AiRead(AiOperation.LocalFind)
}

// Local evidence only. Object identity is the per-review reference. No persistent
// source hash, DOM id, lease, account, title, URL, token or grant can cross this port.
internal class AiExcerpt(val ordinal: Int, val revision: Long, val untrustedOriginal: String)
internal class AiReview(
    val subject: AiSubject, val origin: String, val tab: String, val request: AiRead,
    val excerpts: List<AiExcerpt>, val expiresAt: Long
)
// The foreground UI controller keeps its issuer private. A caller holding only a
// broker and a review cannot approve it with a Boolean or a different UI's issuer.
internal class AiGesture private constructor(
    private val issuer: Issuer, private val sheet: AiReview, private val at: Long
) {
    class Issuer {
        fun confirm(sheet: AiReview, elapsedMs: Long) = AiGesture(this, sheet, elapsedMs)
    }

    private val used = java.util.concurrent.atomic.AtomicBoolean()
    fun consume(expected: Issuer, review: AiReview, earliest: Long, now: Long): Boolean =
        used.compareAndSet(false, true) && issuer === expected && sheet === review &&
            at >= earliest && at <= now && now - at < 1_000L
}

internal class AiTicket
internal class AiPage(val operation: AiOperation, val excerpts: List<AiExcerpt>)

// Owner thread only. Keep one broker per active document. Call stop() on navigation,
// lock, background, tab change, revocation, loss of proof or native sheet dismissal.
// Re-issue a new broker after stop. Never persist, serialize or forward a review.
// Harwness #185 once-only reads and #189 job grants are NOT browser permissions.
internal class AiDocumentAccess(
    private val authority: AiNativeAuthority,
    private val gestures: AiGesture.Issuer,
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    private class Pending(
        val live: AiLive, val review: AiReview, var lastTime: Long, var ticket: AiTicket? = null
    )

    private val owner = Thread.currentThread()
    private var pending: Pending? = null
    private var closed = false
    private var sampling = false

    fun stop() {
        check(Thread.currentThread() === owner)
        closed = true
        pending = null
    }

    // Fail closed on reentrant native callbacks, unavailable evidence and clock errors.
    private fun <T> guarded(block: () -> T?): T? {
        check(Thread.currentThread() === owner)
        if (closed) return null
        if (sampling) {
            stop()
            return null
        }
        sampling = true
        return try {
            val result = block()
            if (closed) null else result
        } catch (_: Exception) {
            stop()
            null
        } finally {
            sampling = false
        }
    }

    // Only native chrome sees the proposed bytes, including an empty search result.
    // There is no general tool dispatch, WebView handle, remote branch or network retry.
    fun review(channel: AiChannel, request: AiRead): AiReview? = guarded {
        pending = null
        val start = elapsedMs()
        if (start < 0 || start > Long.MAX_VALUE - REVIEW_MS) return@guarded null
        if (request is AiRead.LocalFind && (request.limit !in 1..8 ||
                request.literal.length !in 1..160 || !AiAccessPolicy.reviewLiteral(request.literal) ||
                !Normalizer.isNormalized(request.literal, Normalizer.Form.NFC))) return@guarded null
        val current = authority.current() ?: return@guarded null
        val live = AiAccessPolicy.snapshot(current, request.operation, channel, start)
            ?: return@guarded null
        val permission = live.permission ?: return@guarded null
        if (closed || !permission.grant.reserve()) return@guarded null
        val rows = mutableListOf<AiExcerpt>()
        for ((index, segment) in live.document.segments.withIndex()) {
            if (request is AiRead.LocalFind) {
                if (rows.size >= request.limit) break
                if (!segment.text.contains(request.literal)) continue
            }
            rows.add(AiExcerpt(index, live.scope.surface.revision, segment.text))
        }
        val deadline = minOf(start + REVIEW_MS, permission.expiresAt)
        val now = elapsedMs()
        if (closed || now < start || now >= deadline || now - start >= WORK_MS) return@guarded null
        val sheet = AiReview(live.scope.subject, live.scope.top, live.scope.tab, request,
            Collections.unmodifiableList(rows), deadline)
        pending = Pending(live, sheet, now)
        sheet
    }

    // Invoke only from an affirmative native user gesture for this exact visible sheet.
    // Dismissal/denial burns the reserved grant. No implicit acceptance on recreation.
    fun respond(review: AiReview, gesture: AiGesture?): AiTicket? = guarded {
        val saved = pending ?: return@guarded null
        pending = null
        val earliest = saved.lastTime
        if (gesture == null || saved.review !== review || saved.ticket != null ||
            !current(saved, saved.live.scope.subject.channel) ||
            !gesture.consume(gestures, review, earliest, saved.lastTime)) return@guarded null
        val ticket = AiTicket()
        saved.ticket = ticket
        pending = saved
        ticket
    }

    // Trusted controller hands the result synchronously to this same in-process
    // recipient only. A late callback cannot be retried, even after a failed check.
    fun take(ticket: AiTicket, channel: AiChannel): AiPage? = guarded {
        val saved = pending ?: return@guarded null
        pending = null
        if (saved.ticket !== ticket || !current(saved, channel)) return@guarded null
        AiPage(saved.review.request.operation, saved.review.excerpts)
    }

    private fun current(saved: Pending, channel: AiChannel): Boolean {
        val start = elapsedMs()
        if (start < saved.lastTime || start >= saved.review.expiresAt) return false
        val live = authority.current() ?: return false
        val now = elapsedMs()
        if (closed || now < start || now >= saved.review.expiresAt ||
            AiAccessPolicy.snapshot(live, saved.review.request.operation, channel, now) != saved.live)
            return false
        val end = elapsedMs()
        if (closed || end < now || end >= saved.review.expiresAt || end - start >= WORK_MS) return false
        saved.lastTime = end
        return true
    }

    private companion object {
        const val REVIEW_MS = 30_000L
        const val WORK_MS = 2_000L
    }
}
