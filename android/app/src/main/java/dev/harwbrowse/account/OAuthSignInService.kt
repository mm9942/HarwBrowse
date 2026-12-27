package dev.harwbrowse.account

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.harwbrowse.ChatGptPhase
import dev.harwbrowse.ChatGptProvider
import dev.harwbrowse.siwc.SiwcFailure
import dev.harwbrowse.siwc.SiwcStage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A local attempt reference and closed enum only. No account data or OAuth URL. */
internal data class OAuthProgress(
    val id: Long = 0, val active: Boolean = false,
    val stage: SiwcStage = SiwcStage.Starting, val issue: AccountIssue? = null,
    val rejectedCallbacks: Int = 0
)

internal class OAuthProgressTracker {
    private val current = MutableStateFlow(OAuthProgress())
    val state = current.asStateFlow()

    @Synchronized fun begin(): Long? {
        val old = current.value
        if (old.active || old.id == Long.MAX_VALUE) return null
        val next = old.id + 1
        current.value = OAuthProgress(next, true)
        return next
    }

    @Synchronized fun advance(id: Long, stage: SiwcStage): Boolean {
        val old = current.value
        if (!old.active || old.id != id || stage.ordinal != old.stage.ordinal + 1) return false
        current.value = old.copy(stage = stage)
        return true
    }

    @Synchronized fun rejected(id: Long) {
        val old = current.value
        if (old.active && old.id == id) current.value = old.copy(rejectedCallbacks = (old.rejectedCallbacks + 1).coerceAtMost(99))
    }

    @Synchronized fun finish(id: Long, issue: AccountIssue?): Boolean {
        val old = current.value
        if (!old.active || old.id != id) return false
        current.value = old.copy(active = false, issue = issue ?: if (old.stage == SiwcStage.Stored) null else AccountIssue.InvalidResponse)
        return true
    }
}

/** Main-thread handoff of the explicit user action to a private Android service.
 * Nothing is reconstructed after process death. The service consumes the request
 * once, and the UI observes progress without owning the authorization coroutine. */
internal object OAuthSignInSession {
    private val tracker = OAuthProgressTracker()
    val state = tracker.state
    private var pending: Request? = null
    private var running: Pair<Long, Job>? = null
    private val handler = Handler(Looper.getMainLooper())

    internal class Request(val id: Long, val provider: ChatGptProvider, var browser: ExternalSignInBrowser?)

    private fun main() = check(Looper.myLooper() == Looper.getMainLooper())

    fun begin(context: Context, provider: ChatGptProvider, browser: ExternalSignInBrowser): Long? {
        main()
        if (!provider.status().canConnect) return null
        val id = tracker.begin() ?: return null
        pending = Request(id, provider, browser)
        try {
            context.startForegroundService(Intent(context, OAuthSignInService::class.java)
                .putExtra(OAuthSignInService.Attempt, id))
            // No silent launch if Android never acknowledges the foreground-service start.
            handler.postDelayed({
                if (pending?.id == id) finish(id, AccountIssue.ListenerFailed)
            }, 10_000)
        } catch (_: Exception) {
            finish(id, AccountIssue.ListenerFailed)
        }
        return id
    }

    fun take(id: Long): Request? {
        main()
        val ready = pending?.takeIf { it.id == id && state.value.active && state.value.id == id } ?: return null
        pending = null
        return ready
    }

    fun attach(id: Long, job: Job): Boolean {
        main()
        if (running != null || !state.value.active || state.value.id != id) return false
        running = id to job
        return true
    }

    // Called on the socket/exchange runtime too; tracker fences stale callbacks.
    fun advance(id: Long, stage: SiwcStage) = tracker.advance(id, stage)
    fun rejected(id: Long) = tracker.rejected(id)

    fun finish(id: Long, issue: AccountIssue?) {
        main()
        if (pending?.id == id) { pending?.browser = null; pending = null }
        if (running?.first == id) running = null
        tracker.finish(id, issue)
    }

    fun cancel(id: Long) {
        main()
        if (!state.value.active || state.value.id != id) return
        if (running?.first == id) running?.second?.cancel()
        else finish(id, AccountIssue.Cancelled)
    }
}

/** User-started, bounded OAuth listener lifetime. No exported Binder or callback
 * activity, no restart on boot/process death, no arbitrary URL in an Intent. */
internal class OAuthSignInService : Service() {
    companion object {
        const val Attempt = "dev.harwbrowse.oauth.attempt"
        private const val Channel = "harwbrowse.oauth"
        private const val NotificationId = 8401
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var serviceAttempt: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(Attempt, 0) ?: 0
        // The user selected Connect while the activity was visible. Promote
        // promptly even if a pending request was cancelled before delivery.
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(Channel, "ChatGPT-Anmeldung", NotificationManager.IMPORTANCE_LOW))
            val note = Notification.Builder(this, Channel)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("HarwBrowse · ChatGPT-Anmeldung")
                .setContentText("Wartet auf den sicheren Browser-Rückruf")
                .setOngoing(true).setOnlyAlertOnce(true).build()
            if (Build.VERSION.SDK_INT >= 34) startForeground(NotificationId, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NotificationId, note)
        } catch (_: Exception) {
            OAuthSignInSession.finish(id, AccountIssue.ListenerFailed)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val request = OAuthSignInSession.take(id)
        if (request == null) {
            if (serviceAttempt == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var issue: AccountIssue? = null
            try {
                val result = request.provider.connect(onStage = { stage ->
                    OAuthSignInSession.advance(id, stage)
                }, onRejected = { OAuthSignInSession.rejected(id) }) { raw ->
                    val launch = request.browser.also { request.browser = null }
                    try { checkNotNull(launch).launch(Uri.parse(raw)) }
                    catch (_: Exception) { issue = AccountIssue.NoBrowser; throw SiwcFailure() }
                }
                if (result.phase != ChatGptPhase.CONNECTED) issue = AccountIssue.InvalidResponse
            } catch (cancelled: CancellationException) {
                issue = AccountIssue.Cancelled
                throw cancelled
            } catch (failure: SiwcFailure) {
                if (issue == null) issue = siwcFailureIssue(failure)
            } catch (_: Exception) {
                if (issue == null) issue = AccountIssue.InvalidResponse
            } finally {
                request.browser = null
                // A credential commit that already won the race remains valid.
                if (request.provider.status().phase == ChatGptPhase.CONNECTED) issue = null
                serviceAttempt = null
                OAuthSignInSession.finish(id, issue)
                stopSelfResult(startId)
            }
        }
        if (!OAuthSignInSession.attach(id, job)) {
            request.browser = null
            job.cancel()
            OAuthSignInSession.finish(id, AccountIssue.ListenerFailed)
            stopSelfResult(startId)
        } else {
            serviceAttempt = id
            job.start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
