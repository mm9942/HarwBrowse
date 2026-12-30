package dev.harwbrowse.account

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.StateFlow
import dev.harwbrowse.siwc.SiwcStage

internal enum class TranslationProvider(val label: String) {
    ChatGPT("ChatGPT"), HarwUia("Harw · UIA"), HarwHost("Harw · Hoststandard"), OpenAiApi("OpenAI API")
}

internal enum class LinkPhase {
    Unavailable, Checking, SignedOut, Revoked, InBrowser, Verifying, Linked, Expired, Disconnecting
}

internal enum class AccountIssue {
    Cancelled, SignInPending, Denied, NoBrowser, ListenerFailed, Timeout, WrongAccount, InvalidResponse, Offline,
    DiscoveryFailed, DisconnectFailed, LocalSignOut, LimitReached
}

internal enum class AccountAction {
    Connect, SwitchAccount, Cancel, Discover, Disconnect, Check, ManageUsage, DismissWelcome
}

// Preserve the provider's listing order. Only the slug crosses the review boundary.
internal data class TranslationModel(val slug: String, val displayName: String = slug) {
    fun valid() = idPattern.matches(slug) && !slug.startsWith("sk-", ignoreCase = true) &&
        displayName.length in 1..128 && displayName.isNotBlank() &&
        !displayName.startsWith("sk-", ignoreCase = true) &&
        displayName.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

    private companion object {
        val idPattern = Regex("[A-Za-z0-9._:-]{1,128}")
    }
}

// Owner-supplied projection. No user identifiers, free-form errors, URLs or credentials.
// revision must increase on account, grant, route, operation or catalog changes, even
// after switching back. accountNumber is a local display ordinal, never a provider ID.
internal data class AccountStatus(
    val revision: Long = 0,
    val phase: LinkPhase = LinkPhase.Unavailable,
    val accountNumber: Int? = null,
    val canConnect: Boolean = false,
    val canDisconnect: Boolean = false,
    val canSwitchAccount: Boolean = false,
    val translationApproved: Boolean = false,
    val localPreviewOnly: Boolean = false,
    val validUntilElapsedMs: Long = 0,
    val models: List<TranslationModel> = emptyList(),
    val issue: AccountIssue? = null,
    val welcomePending: Boolean = false,
    val signInStage: SiwcStage? = null,
    val rejectedCallbacks: Int = 0,
    val accountRef:String?=null
) {
    val canChangeProvider: Boolean get() = phase != LinkPhase.InBrowser &&
        phase != LinkPhase.Verifying && phase != LinkPhase.Disconnecting

    fun expired(now: Long) = phase == LinkPhase.Expired ||
        (phase == LinkPhase.Linked && translationApproved && validUntilElapsedMs <= now)

    fun eligible(now: Long) = phase == LinkPhase.Linked && revision > 0 &&
        (accountNumber ?: 0) > 0 && translationApproved &&
        issue == null && !welcomePending && !expired(now)

    fun canPreview(now: Long) = eligible(now) || (localPreviewOnly && !translationApproved &&
        phase == LinkPhase.Linked && revision > 0 && (accountNumber ?: 0) > 0 && issue == null && !welcomePending)

    fun allows(provider: TranslationProvider, action: AccountAction, now: Long): Boolean {
        val linked = phase == LinkPhase.Linked || phase == LinkPhase.Expired
        return when (action) {
            AccountAction.Connect -> canConnect && (phase == LinkPhase.SignedOut || phase == LinkPhase.Revoked ||
                expired(now) || (phase == LinkPhase.Linked && !translationApproved))
            AccountAction.SwitchAccount -> linked && canSwitchAccount
            AccountAction.Cancel -> phase == LinkPhase.InBrowser || phase == LinkPhase.Verifying
            AccountAction.Discover -> canPreview(now) ||
                (issue == AccountIssue.DiscoveryFailed && copy(issue = null).canPreview(now))
            AccountAction.Disconnect -> canDisconnect && (linked || phase == LinkPhase.Unavailable)
            AccountAction.Check -> ((linked || phase == LinkPhase.Unavailable) && issue != null) ||
                (phase == LinkPhase.Checking && issue == AccountIssue.SignInPending)
            AccountAction.ManageUsage -> provider == TranslationProvider.ChatGPT && (linked || canConnect)
            AccountAction.DismissWelcome -> provider == TranslationProvider.ChatGPT && linked && welcomePending
        }
    }

    // Feed only exact, eligible page-translation IDs from the owner's model catalog.
    fun catalog(now: Long): List<TranslationModel> = if (canPreview(now)) {
        models.filter { it.valid() }.distinctBy { it.slug }
    } else emptyList()
}

/**
 * Activity-scoped adapter. Publish immutable snapshots. Atomically reject stale
 * revisions, serialize requests and publish pending state before launching work.
 * Only the owner may launch approved external browser auth, validate the callback,
 * handle cancellation, store secrets, discover models and recheck grants at dispatch.
 * On resume reconcile pending work; never start sign-in or translation automatically.
 */
internal interface TranslationAccountOwner {
    val accounts: StateFlow<Map<TranslationProvider, AccountStatus>>
    fun onForeground()
    fun invalidateReview() = Unit
    /** Retire page grants on an explicit role change, including an uncertain native write. */
    fun pageAssignmentChanged(expectedRevision: Long) = Unit
    fun onDetach() = invalidateReview()
    fun isLive(choice: TranslationChoice): Boolean = true
    fun request(provider: TranslationProvider, revision: Long, action: AccountAction)
}

// A review selection, never an authorization. Retain the same instance for a
// reviewed page and invalidate its approval when isCurrent becomes false.
internal class TranslationChoice internal constructor(
    val provider: TranslationProvider, val revision: Long, val model: String, val accountNumber: Int
)

internal class TranslationAccount(
    internal val owner: TranslationAccountOwner,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {
    var provider by mutableStateOf(TranslationProvider.ChatGPT)
        private set
    private var selected by mutableStateOf<TranslationChoice?>(null)

    private var detached = false

    internal fun detach() {
        if (detached) return
        detached = true
        selected = null
        owner.onDetach()
    }

    fun select(route: TranslationProvider) {
        if (detached || owner.accounts.value[provider]?.canChangeProvider == false) return
        if (route != provider) {
            owner.invalidateReview()
            selected = null
            provider = route
        }
    }

    fun selectModel(route: TranslationProvider, revision: Long, model: String): Boolean {
        val current = owner.accounts.value[route] ?: return false
        if (detached || route != provider || current.revision != revision ||
            current.catalog(clock()).none { it.slug == model }) return false
        val next = TranslationChoice(route, revision, model, requireNotNull(current.accountNumber))
        if (!owner.isLive(next)) return false
        owner.invalidateReview()
        selected = next
        return true
    }

    fun previewChoiceOrNull(): TranslationChoice? = selected?.takeIf { choice ->
        val current = owner.accounts.value[provider]
        provider == choice.provider && current != null && current.revision == choice.revision &&
            choice.accountNumber == current.accountNumber && current.catalog(clock()).any { it.slug == choice.model } &&
            owner.isLive(choice)
    }

    fun choiceOrNull(): TranslationChoice? = previewChoiceOrNull()?.takeIf {
        val current = owner.accounts.value[it.provider]
        current != null && current.revision == it.revision && current.eligible(clock()) && !current.localPreviewOnly
    }

    fun isCurrent(reviewed: TranslationChoice) = choiceOrNull() === reviewed

    fun request(route: TranslationProvider, revision: Long, action: AccountAction) {
        val current = owner.accounts.value[route] ?: return
        if (detached || route != provider || current.revision != revision || !current.allows(route, action, clock())) return
        if (action != AccountAction.ManageUsage) {
            owner.invalidateReview()
            selected = null
        }
        owner.request(route, revision, action)
    }
}
