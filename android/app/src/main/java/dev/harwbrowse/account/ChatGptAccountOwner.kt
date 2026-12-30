package dev.harwbrowse.account

import android.content.SharedPreferences
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import dev.harwbrowse.ChatGptPhase
import dev.harwbrowse.ChatGptProvider
import dev.harwbrowse.ChatGptSignOut
import dev.harwbrowse.ChatGptStatus
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import dev.harwbrowse.translation.TranslationRoute
import dev.harwbrowse.siwc.SiwcFailure
import dev.harwbrowse.siwc.SiwcFailureKind
import dev.harwbrowse.siwc.SiwcStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Native host only. Target an external system browser in its own task. Do not
// resolve through HarwBrowse, use an embedded view, log the URI or fall back.
internal fun interface ExternalSignInBrowser {
    fun launch(uri: Uri)
}

// A phase-only diagnostic: never expose response bodies, callback URLs or tokens.
internal fun siwcFailureIssue(error: SiwcFailure): AccountIssue = when (error.kind) {
    SiwcFailureKind.CallbackTimeout -> AccountIssue.Timeout
    SiwcFailureKind.ListenerUnavailable -> AccountIssue.ListenerFailed
    SiwcFailureKind.Denied -> AccountIssue.Denied
    SiwcFailureKind.InvalidResponse -> AccountIssue.InvalidResponse
}

// For the normal profile only. The caller supplies its single, deployment-gated
// provider instance. This UI never provisions an eligible client on its own.
@Composable
internal fun rememberChatGptAccount(
    lifecycle: Lifecycle, provider: ChatGptProvider, normalPreferences: SharedPreferences,
    browser: ExternalSignInBrowser?
): TranslationAccount {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val owner = remember(scope, provider, normalPreferences, browser, context) {
        ChatGptAccountOwner(provider, normalPreferences, browser, context, scope)
    }
    return rememberTranslationAccount(lifecycle, owner)
}

// Pending operations owned here are published by runOperation. A CONNECTING
// snapshot read during restoration belongs to a previous owner. Offer a status
// recheck, never a cancel button that cannot reach that owner's job.
internal fun ChatGptStatus.accountSnapshot(
    uiRevision: Long, hasBrowser: Boolean, welcomeSeen: Boolean, issue: AccountIssue? = null
): AccountStatus {
    val link = when (phase) {
        ChatGptPhase.UNAVAILABLE -> LinkPhase.Unavailable
        ChatGptPhase.DISCONNECTED -> LinkPhase.SignedOut
        ChatGptPhase.CONNECTING -> LinkPhase.Checking
        ChatGptPhase.CONNECTED -> LinkPhase.Linked
        ChatGptPhase.EXPIRED -> LinkPhase.Expired
        ChatGptPhase.REVOKED -> LinkPhase.Revoked
    }
    val linked = link == LinkPhase.Linked
    val notice = when {
        phase == ChatGptPhase.CONNECTING -> AccountIssue.SignInPending
        // Cancellation can race the provider's non-cancellable credential commit.
        // A confirmed connection wins. It confers no permission to transmit pages.
        linked && issue == AccountIssue.Cancelled -> null
        issue != null -> issue
        canConnect && !hasBrowser -> AccountIssue.NoBrowser
        else -> null
    }
    return AccountStatus(
        revision = uiRevision, phase = link,
        // The provider pins a single returning subject in its local registration slot.
        accountNumber = if (linked) 1 else null,
        canConnect = canConnect && hasBrowser,
        canDisconnect = canDisconnect && link != LinkPhase.Revoked,
        // Only the provider's verified credential/catalog projection permits a
        // subsequent separate page review. A linked account alone remains preview-only.
        translationApproved = linked && canTranslate,
        validUntilElapsedMs = if (linked && canTranslate) grantUntilElapsedMs else 0L,
        localPreviewOnly = linked && !canTranslate,
        models = if (linked) models.map { TranslationModel(it.slug, it.displayName) } else emptyList(),
        issue = notice, welcomePending = linked && !welcomeSeen,
        accountRef=if(linked && canTranslate) accountRef else null
    )
}

internal class ChatGptAccountOwner(
    private val provider: ChatGptProvider,
    private val preferences: SharedPreferences,
    private val browser: ExternalSignInBrowser?,
    private val context: Context,
    private val scope: CoroutineScope
) : TranslationAccountOwner {
    private val chat = TranslationProvider.ChatGPT
    private val state = MutableStateFlow(mapOf(chat to AccountStatus()))
    override val accounts = state.asStateFlow()
    private var revision = 0L
    private var restored = false
    private var busy = false
    private var operation: Job? = null
    private var observedAttempt = 0L
    private var last: ChatGptStatus? = null
    private val welcomeKey = "page-translation.chatgpt.welcome.v1"

    private fun publish(status: ChatGptStatus, issue: AccountIssue? = null, stage: SiwcStage? = null, rejected: Int = 0) {
        last = status
        val seen = status.phase != ChatGptPhase.CONNECTED || preferences.getBoolean(welcomeKey, false)
        state.value = mapOf(chat to status.accountSnapshot(++revision, browser != null, seen, issue).copy(signInStage = stage, rejectedCallbacks = rejected))
    }

    override fun onForeground() {
        if (busy) return
        val signIn = OAuthSignInSession.state.value
        if (signIn.id > observedAttempt) {
            observeSignIn(signIn.id)
            return
        }
        if (!restored) {
            runOperation(AccountAction.Check)
        } else {
            // restore() rotates the provider session. Do not call it on every resume.
            val current = provider.status()
            // Only a new foreground transition from a previously verified
            // live grant may attempt the owner's existing guarded renewal.
            if(current.phase==ChatGptPhase.EXPIRED&&last?.phase==ChatGptPhase.CONNECTED)
                runOperation(AccountAction.Check)
            else if (current != last) publish(current)
        }
    }

    override fun onDetach() {
        operation?.cancel()
        invalidateReview()
    }

    override fun invalidateReview() = provider.clearSelection()

    override fun pageAssignmentChanged(expectedRevision: Long) {
        val current = state.value.getValue(chat)
        // A pending account operation has already retired the prior generation.
        // A delayed store callback must never revoke a newer session.
        if (busy || current.revision != expectedRevision) return
        invalidateReview()
        state.value = mapOf(chat to current.copy(revision = ++revision))
    }

    override fun isLive(choice: TranslationChoice): Boolean {
        val current = provider.status()
        return !busy && choice.provider == chat && choice.revision == state.value.getValue(chat).revision &&
            current.phase == ChatGptPhase.CONNECTED && current == last &&
            current.models.any { it.slug == choice.model }
    }

    fun previewRoute(account: TranslationAccount, target: Target, limit: Usage): TranslationRoute? {
        if (account.owner !== this) return null
        val choice = account.previewChoiceOrNull() ?: return null
        return provider.previewRoute(choice.model, target, limit)
    }

    override fun request(provider: TranslationProvider, revision: Long, action: AccountAction) {
        val status = state.value.getValue(chat)
        if (provider != chat || revision != status.revision || !status.allows(chat, action, SystemClock.elapsedRealtime())) return
        if (action == AccountAction.Cancel) {
            val pending = OAuthSignInSession.state.value
            if (pending.active && pending.id == observedAttempt) OAuthSignInSession.cancel(pending.id)
            else operation?.cancel()
            return
        }
        if (busy) return
        val current = this.provider.status()
        if (current != last) {
            publish(current)
            return
        }
        when (action) {
            AccountAction.Connect -> {
                val launcher = browser ?: return
                invalidateReview()
                val id = OAuthSignInSession.begin(context, this.provider, launcher)
                if (id == null) publish(current, AccountIssue.ListenerFailed)
                else observeSignIn(id)
            }
            AccountAction.DismissWelcome -> {
                preferences.edit().putBoolean(welcomeKey, true).apply()
                publish(current)
            }
            AccountAction.ManageUsage -> {
                try {
                    checkNotNull(browser).launch(Uri.parse("https://chatgpt.com/settings/usage"))
                } catch (_: Exception) {
                    publish(current, AccountIssue.NoBrowser)
                }
            }
            AccountAction.SwitchAccount, AccountAction.Cancel -> Unit
            else -> runOperation(action)
        }
    }

    // The Activity owns only this subscription; disposing the UI never cancels
    // the service's attempt. Recreated owners read the same process snapshot.
    private fun observeSignIn(id: Long) {
        observedAttempt = id
        busy = true
        invalidateReview()
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                OAuthSignInSession.state.first { snapshot ->
                    if (snapshot.id != id) return@first true
                    if (snapshot.active) {
                        val phase = if (snapshot.stage.ordinal < SiwcStage.CallbackReceived.ordinal)
                            LinkPhase.InBrowser else LinkPhase.Verifying
                        state.value = mapOf(chat to AccountStatus(++revision, phase, signInStage = snapshot.stage, rejectedCallbacks = snapshot.rejectedCallbacks))
                        false
                    } else {
                        restored = true
                        publish(provider.status(), snapshot.issue, snapshot.stage, snapshot.rejectedCallbacks)
                        true
                    }
                }
            } finally { busy = false }
        }
    }

    private fun runOperation(action: AccountAction) {
        busy = true
        invalidateReview()
        val pending = when (action) {
            AccountAction.Disconnect -> LinkPhase.Disconnecting
            else -> LinkPhase.Checking
        }
        state.value = mapOf(chat to AccountStatus(++revision, pending))
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var issue: AccountIssue? = null
            try {
                when (action) {
                    AccountAction.Check -> {
                        val saved=provider.restore()
                        restored = true
                        // Restore the account-bound model list once, without executing a model.
                        if(saved.phase in setOf(ChatGptPhase.CONNECTED,ChatGptPhase.EXPIRED) && saved.models.isEmpty()) {
                            val discovered=provider.loadModels()
                            if(discovered.phase==ChatGptPhase.CONNECTED&&discovered.models.isEmpty())
                                issue=AccountIssue.DiscoveryFailed
                        }
                    }
                    AccountAction.Discover -> {
                        val result = provider.loadModels()
                        if (result.phase == ChatGptPhase.CONNECTED && result.models.isEmpty()) issue = AccountIssue.DiscoveryFailed
                    }
                    AccountAction.Disconnect -> issue = when (provider.disconnect()) {
                        ChatGptSignOut.CONFIRMED -> null
                        ChatGptSignOut.LOCAL_ONLY -> AccountIssue.LocalSignOut
                        ChatGptSignOut.STORAGE_FAILED, ChatGptSignOut.UNAVAILABLE -> AccountIssue.DisconnectFailed
                    }
                    else -> error("Unsupported account action")
                }
            } catch (cancelled: CancellationException) {
                issue = AccountIssue.Cancelled
                throw cancelled
            } catch (failure: SiwcFailure) {
                if (issue == null) issue = siwcFailureIssue(failure)
            } catch (_: Exception) {
                if (issue == null) issue = AccountIssue.InvalidResponse
            } finally {
                busy = false
                publish(provider.status(), issue)
            }
        }
    }
}
