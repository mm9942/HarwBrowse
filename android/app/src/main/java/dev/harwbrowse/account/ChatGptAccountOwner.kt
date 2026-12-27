package dev.harwbrowse.account

import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Native host only. Target an external system browser in its own task. Do not
// resolve through HarwBrowse, use an embedded view, log the URI or fall back.
internal fun interface ExternalSignInBrowser {
    fun launch(uri: Uri)
}

// A phase-only diagnostic: never expose response bodies, callback URLs or tokens.
internal fun siwcFailureIssue(error: SiwcFailure): AccountIssue = when (error.kind) {
    SiwcFailureKind.CallbackTimeout -> AccountIssue.Timeout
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
    val owner = remember(scope, provider, normalPreferences, browser) {
        ChatGptAccountOwner(provider, normalPreferences, browser, scope)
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
        issue = notice, welcomePending = linked && !welcomeSeen
    )
}

internal class ChatGptAccountOwner(
    private val provider: ChatGptProvider,
    private val preferences: SharedPreferences,
    private val browser: ExternalSignInBrowser?,
    private val scope: CoroutineScope
) : TranslationAccountOwner {
    private val chat = TranslationProvider.ChatGPT
    private val state = MutableStateFlow(mapOf(chat to AccountStatus()))
    override val accounts = state.asStateFlow()
    private var revision = 0L
    private var restored = false
    private var busy = false
    private var operation: Job? = null
    private var last: ChatGptStatus? = null
    private val welcomeKey = "page-translation.chatgpt.welcome.v1"

    private fun publish(status: ChatGptStatus, issue: AccountIssue? = null) {
        last = status
        val seen = status.phase != ChatGptPhase.CONNECTED || preferences.getBoolean(welcomeKey, false)
        state.value = mapOf(chat to status.accountSnapshot(++revision, browser != null, seen, issue))
    }

    override fun onForeground() {
        if (busy) return
        if (!restored) {
            runOperation(AccountAction.Check)
        } else {
            // restore() rotates the provider session. Do not call it on every resume.
            val current = provider.status()
            if (current != last) publish(current)
        }
    }

    override fun onDetach() {
        operation?.cancel()
        invalidateReview()
    }

    override fun invalidateReview() = provider.clearSelection()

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
            operation?.cancel()
            return
        }
        if (busy) return
        val current = this.provider.status()
        if (current != last) {
            publish(current)
            return
        }
        when (action) {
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

    private fun runOperation(action: AccountAction) {
        busy = true
        invalidateReview()
        val pending = when (action) {
            AccountAction.Connect -> LinkPhase.InBrowser
            AccountAction.Disconnect -> LinkPhase.Disconnecting
            else -> LinkPhase.Checking
        }
        state.value = mapOf(chat to AccountStatus(++revision, pending))
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var issue: AccountIssue? = null
            try {
                when (action) {
                    AccountAction.Check -> {
                        provider.restore()
                        restored = true
                    }
                    AccountAction.Connect -> {
                        val result = provider.connect(onVerifying = {
                            state.value = mapOf(chat to AccountStatus(++revision, LinkPhase.Verifying))
                        }) { raw ->
                            val uri = Uri.parse(raw)
                            check(uri.scheme == "https" && uri.encodedAuthority == "auth.openai.com" &&
                                uri.encodedPath == "/api/accounts/authorize" && uri.fragment == null)
                            try {
                                checkNotNull(browser).launch(uri)
                            } catch (e: Exception) {
                                issue = AccountIssue.NoBrowser
                                throw e
                            }
                        }
                        if (result.phase != ChatGptPhase.CONNECTED && issue == null) issue = AccountIssue.InvalidResponse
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
