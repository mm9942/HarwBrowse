package dev.harwbrowse

import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.harw.paired.JobCall
import dev.harw.paired.JobReply
import dev.harw.paired.Operation
import dev.harw.paired.PairedOwnerClient
import dev.harw.paired.Phase
import dev.harw.paired.isPin
import dev.harwbrowse.translation.TranslationJobObservation
import dev.harwbrowse.translation.TranslationJobState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Supplied by the trusted registration path after the owner offers a restored
// visit. No Intent, saved correlation, webpage or UI field can create an offer.
internal interface RestoredBinderOffer : AutoCloseable {
    val correlation: String
    // Nonblocking and thread-safe. Permanently false after revocation.
    fun current(): Boolean
    // Main thread, sticky notification. Includes replacement of the visit.
    fun onRevoked(callback: () -> Unit)
    fun consumeOpen(): Boolean
    // Acquire approval of this exact STATUS on the already opened visit.
    // Local authorization only. Cancellation retires any undelivered approval.
    suspend fun armStatus(call: JobCall): StatusProof?

    interface StatusProof : AutoCloseable {
        val offer: RestoredBinderOffer
        val call: JobCall
        // Atomic one-use consumption on IO for this exact visit and call.
        fun consume(): Boolean
    }
}

internal class BinderRestoredStatus(
    private val activity: MainActivity,
    private val offer: RestoredBinderOffer,
    override val handle: String,
    private val visible: () -> Boolean,
    private val release: () -> Unit
) : RestoredStatusReader {
    private val retired = AtomicBoolean()
    private val ready = CompletableDeferred<Boolean>()
    private val serial = Any()
    private var client: PairedOwnerClient? = null
    private var opened = false
    private var busy = false
    private var attempted = false
    private var sequence = 0uL
    private var revoked: (() -> Unit)? = null
    private val lifecycle = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_DESTROY) close()
    }

    private fun foreground() = !retired.get() && runCatching {
        visible() && activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            offer.correlation == handle && offer.current()
    }.getOrDefault(false) && !retired.get()

    override fun current() = opened && foreground()

    override fun onRevoked(callback: () -> Unit) {
        if (current()) revoked = callback else callback()
    }

    suspend fun open(): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        val signer = BuildConfig.HARW_OWNER_CERT_SHA256
        if (!handle.isPin() || !signer.isPin() || !foreground()) return false
        activity.lifecycle.addObserver(lifecycle)
        offer.onRevoked(::close)
        if (!foreground()) return false
        val endpoint = PairedOwnerClient.bind(activity, signer) { connected ->
            if (connected) ready.complete(true) else close()
        } ?: return false
        if (retired.get()) {
            endpoint.close()
            return false
        }
        client = endpoint
        if (withTimeoutOrNull(5_000L) { ready.await() } != true ||
            !foreground() || !offer.consumeOpen() || !foreground()) return false
        val response = withContext(Dispatchers.IO) {
            val job = currentCoroutineContext().job
            synchronized(serial) {
                job.ensureActive()
                if (retired.get() || !offer.current() || offer.correlation != handle) JobReply.Denied
                else {
                    attempted = true
                    endpoint.request(JobCall(handle, Operation.OPEN, 0uL))
                }
            }
        }
        opened = response === JobReply.Opened && foreground()
        return opened
    }

    override suspend fun read(): StatusRead {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!current() || busy || sequence >= Long.MAX_VALUE.toULong() - 1uL) return StatusRead.Invalid
        val endpoint = client ?: return StatusRead.Unavailable
        val call = JobCall(handle, Operation.STATUS, ++sequence)
        busy = true
        try {
            val proof = offer.armStatus(call) ?: return StatusRead.Unavailable
            val reply = try {
                if (proof.offer !== offer || proof.call != call || !current()) return StatusRead.Invalid
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext().job
                    synchronized(serial) {
                        job.ensureActive()
                        if (retired.get() || !offer.current() || !proof.consume() ||
                            retired.get() || !offer.current() || offer.correlation != handle ||
                            proof.offer !== offer || proof.call != call) JobReply.Denied
                        else {
                            job.ensureActive()
                            endpoint.request(call)
                        }
                    }
                }
            } finally { proof.close() }
            if (!current()) return StatusRead.Invalid
            return when (reply) {
                is JobReply.State -> StatusRead.Confirmed(
                    TranslationJobObservation(handle, reply.phase.toBrowserState(), reply.revision))
                JobReply.Unavailable, JobReply.AckUnknown -> StatusRead.Unavailable
                else -> StatusRead.Invalid
            }
        } finally { busy = false }
    }

    override fun close() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!retired.compareAndSet(false, true)) return
        activity.lifecycle.removeObserver(lifecycle)
        ready.complete(false)
        runCatching { offer.close() }
        val notify = revoked
        revoked = null
        runCatching { notify?.invoke() }
        val endpoint = client
        client = null
        val closing = sequence + 1uL
        if (endpoint == null) release()
        else CoroutineScope(Dispatchers.IO).launch {
            try {
                synchronized(serial) {
                    if (attempted) endpoint.request(JobCall(handle, Operation.CLOSE, closing))
                }
            } finally {
                withContext(Dispatchers.Main.immediate) {
                    try { endpoint.close() } finally { release() }
                }
            }
        }
    }
}

internal fun Phase.toBrowserState(): TranslationJobState = when (this) {
    Phase.PENDING -> TranslationJobState.Pending
    Phase.READY -> TranslationJobState.Ready
    Phase.RUNNING -> TranslationJobState.Running
    Phase.COMPLETED -> TranslationJobState.Completed
    Phase.BLOCKED -> TranslationJobState.Blocked
    Phase.FAILED -> TranslationJobState.Failed
    Phase.CANCELLED -> TranslationJobState.Cancelled
}
