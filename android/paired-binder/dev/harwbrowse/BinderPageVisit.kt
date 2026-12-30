package dev.harwbrowse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.harw.paired.JobCall
import dev.harw.paired.JobReply
import dev.harw.paired.Operation
import dev.harw.paired.PairedOwnerClient
import dev.harw.paired.isPin
import dev.harwbrowse.translation.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

// These capabilities must originate in the authenticated owner workflow.
// The Binder wire carries correlation, revision and receipt, never source text.
internal interface ReviewedBinderPage : AutoCloseable {
    val grant: WorldGrant
    fun current(): WorldGrant?
    fun onRevoked(callback: () -> Unit)
    // Match the exact capture and preview against the owner's independent review.
    // Return null until the owner has registered this approved first visit.
    suspend fun claim(original: Document, preview: Preview): BinderPageOffer?
}

internal interface BinderPageOffer : AutoCloseable {
    val correlation: String
    val original: Document
    val preview: Preview
    val document: ULong
    val revision: ULong
    // Nonblocking and thread-safe. A replacement connection permanently retires this offer.
    fun current(): Boolean
    fun onRevoked(callback: () -> Unit)
    fun consumeOpen(): Boolean
    // Each operation must already have a distinct reviewed owner action.
    suspend fun arm(call: JobCall): Proof?
    fun mayDisclose(commitment: JobReply.Commitment): Boolean

    interface Proof : AutoCloseable {
        val offer: BinderPageOffer
        val call: JobCall
        // Atomic, exact, one-use check at the IO boundary.
        fun consume(): Boolean
    }
}

// Only an authenticated first-issue producer may supply this subtype.
// No conversion from an ordinary offer or a restored visit.
internal abstract class SeriesPageOffer(val disclosure: PageSeriesDisclosure) : BinderPageOffer

internal class BinderPageVisit(
    private val activity: MainActivity,
    private val tab: Tab,
    private val review: ReviewedBinderPage,
    override val grant: WorldGrant,
    private val foreground: () -> Boolean
) : ControlledPageVisit {
    private var retired = false
    private var claimed = false
    private var undoOnly = false
    private var issue by mutableStateOf<BinderPageIssue?>(null)
    override val commands get() = issue?.takeUnless { it.finished }?.commands

    private fun liveReview() = !retired && foreground() && tab.sheet &&
        tab.slot === grant.surface && tab.permission == null && tab.currentArticle(grant.url)

    override fun current(): WorldGrant? {
        if (!liveReview()) return null
        val now = review.current() ?: return null
        if (retired || now.surface !== grant.surface ||
            !WorldPolicy.matches(grant, now, undoOnly)) return null
        return if (undoOnly) grant.copy(captureAllowed = false, shareWithPage = false)
        else grant.takeIf { issue?.deliveryCurrent() != false }
    }

    fun watch() = review.onRevoked(::revoke)

    override suspend fun firstIssue(document: Document, reviewed: Preview): NativePageIssue? {
        if (claimed || current() != grant || tab.paired !== this ||
            tab.article?.ownsOriginal(document) != true || reviewed.route != grant.route) return null
        claimed = true
        val offer = review.claim(document, reviewed) ?: return null
        val correlation = offer.correlation
        val ownerDocument = offer.document
        val revision = offer.revision
        if (!correlation.isPin() || ownerDocument == 0uL || grant.revision <= 0 ||
            revision != grant.revision.toULong() || document.admission.surface !== grant.surface ||
            document.admission.generation != grant.revision ||
            offer.original !== document || offer.preview !== reviewed || current() != grant) {
            offer.close()
            return null
        }
        val binding = BinderPageIssue(activity, offer, correlation, ownerDocument, revision, document, reviewed,
            foreground = { liveReview() && review.current() == grant && tab.paired === this },
            originalCurrent = { tab.article?.ownsOriginal(document) == true },
            ended = { if (!undoOnly) revoke() })
        issue = binding
        var accepted = false
        try {
            accepted = binding.open()
            return binding.takeIf { accepted }
        } finally { if (!accepted) binding.retire() }
    }

    fun keepUndo(): Boolean {
        val binding = issue ?: return false
        if (!binding.finished || current() != grant || tab.article?.hasConfirmedUndo != true) return false
        undoOnly = true
        issue = null
        binding.retire()
        return current()?.restoreAllowed == true
    }

    override fun revoke() {
        if (retired) return
        retired = true
        val old = issue
        issue = null
        old?.retire()
        runCatching { review.close() }
        if (tab.paired === this) tab.revoke()
    }
}

private class BinderPageIssue(
    private val activity: MainActivity,
    private val offer: BinderPageOffer,
    private val handle: String,
    override val document: ULong,
    override val revision: ULong,
    override val original: Document,
    override val reviewed: Preview,
    private val foreground: () -> Boolean,
    private val originalCurrent: () -> Boolean,
    private val ended: () -> Unit
) : NativePageIssue {
    private val series = (offer as? SeriesPageOffer)?.disclosure
    private val retired = AtomicBoolean()
    private val ready = CompletableDeferred<Boolean>()
    private val terminal = CompletableDeferred<Unit>()
    private val serial = Any()
    private var endpoint: PairedOwnerClient? = null
    private var attempted = false
    private var sequence = 0uL
    private var busy = false
    private var opened = false
    private var submitted = false
    private var resolved = false
    private var commitment: JobReply.Commitment? = null
    var finished by mutableStateOf(false)
        private set

    val commands = RegisteredCommands(handle, ::current, { false }, { ticket ->
        check(ticket == null && submitted)
        exchange(Operation.STATUS).observation(handle)
    }, { observation ->
        if (observation.state in setOf(TranslationJobState.Completed, TranslationJobState.Failed,
                TranslationJobState.Cancelled)) terminal.complete(Unit)
    })

    private fun live() = !retired.get() && foreground() && series?.current() != false && offer.correlation == handle &&
        offer.current() && offer.original === original && offer.preview === reviewed &&
        offer.document == document && offer.revision == revision && !retired.get()

    fun deliveryCurrent() = live() && (commitment?.let(offer::mayDisclose) ?: true)
    override fun current() = opened && !finished && deliveryCurrent()

    suspend fun open(): Boolean {
        val signer = BuildConfig.HARW_OWNER_CERT_SHA256
        if (!signer.isPin() || !live() || !originalCurrent()) return false
        if (series != null && !series.matches(handle, document, revision,
                original.admission.slots.map { it.bindingId.toULong() })) return false
        offer.onRevoked(::retire)
        if (!live()) return false
        val bound = PairedOwnerClient.bind(activity, signer) { connected ->
            if (connected) ready.complete(true) else retire()
        } ?: return false
        if (retired.get()) { bound.close(); return false }
        endpoint = bound
        if (withTimeoutOrNull(5_000L) { ready.await() } != true ||
            !live() || !originalCurrent() || !offer.consumeOpen() || !live()) return false
        opened = transmit(bound, JobCall(handle, Operation.OPEN, 0uL), null) === JobReply.Opened && live()
        return opened
    }

    private suspend fun exchange(op: Operation, receipt: JobReply.Commitment? = null): JobReply {
        val client = endpoint ?: return JobReply.Unavailable
        if (!current() || busy || sequence >= Long.MAX_VALUE.toULong() - 1uL) return JobReply.Denied
        val call = if (op == Operation.RESOLVE && receipt != null)
            JobCall(handle, op, ++sequence, revision, document, receipt.epoch, receipt.receipt)
        else JobCall(handle, op, ++sequence)
        suspend fun send(): JobReply {
            val proof = offer.arm(call) ?: return JobReply.Denied
            try {
                if (proof.offer !== offer || proof.call != call || !current() || !originalCurrent())
                    return JobReply.Denied
                val reply = transmit(client, call, proof)
                return if (current()) reply else JobReply.AckUnknown
            } finally { proof.close() }
        }
        busy = true
        try {
            return if (series != null && op == Operation.RESOLVE) series.resolve(call) { send() }
            else send()
        } finally { busy = false }
    }

    private suspend fun transmit(client: PairedOwnerClient, call: JobCall, proof: BinderPageOffer.Proof?): JobReply =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext().job
            synchronized(serial) {
                job.ensureActive()
                if (retired.get() || series?.current() == false || !offer.current() ||
                    proof?.consume() == false || retired.get() || series?.current() == false ||
                    !offer.current() || offer.correlation != handle ||
                    (proof != null && (proof.offer !== offer || proof.call != call))) JobReply.Denied
                else {
                    job.ensureActive()
                    attempted = true
                    client.request(call)
                }
            }
        }

    override suspend fun submitOnce() {
        check(!submitted && current())
        submitted = true
        val reply = exchange(Operation.SUBMIT)
        check(commands.accept(checkNotNull(reply.observation(handle))))
    }

    override suspend fun awaitSettlement(): PageSettlement {
        check(submitted && withTimeoutOrNull(180_000L) { terminal.await(); true } == true)
        check(current() && commands.terminal && commands.completed())
        val result = exchange(Operation.RESULT) as? JobReply.Commitment ?: error("No owner commitment")
        check(result.epoch != 0uL && current())
        commitment = result
        check(current())
        return PageSettlement(result.epoch, result.receipt.pageDigest())
    }

    override suspend fun resolvePage(): ResolvedPage? {
        val expected = commitment ?: return null
        if (resolved || !current()) return null
        resolved = true
        val page = exchange(Operation.RESOLVE, expected) as? JobReply.Page ?: return null
        if (!current() || page.document != document || page.revision != revision ||
            page.epoch != expected.epoch || page.receipt != expected.receipt || !page.result.isPin()) return null
        val ids = original.admission.slots.map { it.bindingId.toULong() }
        if (ids.size !in 1..8 || page.slots.map { it.id } != ids ||
            page.slots.any { !WorldPolicy.literal(it.text) } ||
            page.slots.sumOf { it.text.toByteArray().size } > 10_240) return null
        return ResolvedPage(document, revision, page.epoch, expected.receipt.pageDigest(),
            page.result.pageDigest(), page.slots.map { OrderedTextSlot(it.id, it.text) })
    }

    override fun close() {
        if (finished) return
        finished = true
        terminal.cancel()
        commands.close()
    }

    fun retire() {
        if (!retired.compareAndSet(false, true)) return
        series?.retire()
        close()
        ready.complete(false)
        runCatching { offer.close() }
        val client = endpoint
        endpoint = null
        val closing = sequence + 1uL
        if (client != null) CoroutineScope(Dispatchers.IO).launch {
            try {
                synchronized(serial) {
                    if (attempted) client.request(JobCall(handle, Operation.CLOSE, closing))
                }
            } finally { client.close() }
        }
        ended()
    }
}

private fun String.pageDigest(): PageDigest {
    require(isPin())
    return PageDigest(ByteArray(32) { index -> substring(index * 2, index * 2 + 2).toInt(16).toByte() })
}

private fun JobReply.observation(handle: String): TranslationJobObservation? =
    (this as? JobReply.State)?.let {
        TranslationJobObservation(handle, it.phase.toBrowserState(), it.revision)
    }
