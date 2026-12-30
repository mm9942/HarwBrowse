package dev.harwbrowse.account

import dev.harwbrowse.ChatGptPhase
import dev.harwbrowse.ChatGptStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class TranslationAccountTest {
    private val chat = TranslationProvider.ChatGPT
    private val api = TranslationProvider.OpenAiApi
    private val active = AccountStatus(
        revision = 7, phase = LinkPhase.Linked, accountNumber = 1, canDisconnect = true,
        canSwitchAccount = true, translationApproved = true, validUntilElapsedMs = 100,
        models = listOf(TranslationModel("small", "Small model"), TranslationModel("large"))
    )
    private var now = 10L
    private val events = mutableListOf<AccountAction>()
    private val owner = object : TranslationAccountOwner {
        override val accounts = MutableStateFlow(mapOf(chat to active, api to active))
        override fun onForeground() = Unit
        override fun request(provider: TranslationProvider, revision: Long, action: AccountAction) {
            assertEquals(chat, provider)
            assertEquals(accounts.value.getValue(chat).revision, revision)
            events.add(action)
        }
    }
    private val ui = TranslationAccount(owner) { now }
    private fun publish(status: AccountStatus) {
        owner.accounts.value = mapOf(chat to status, api to active)
    }

    @Test fun noContractAndIdentityOnlyCannotStartInference() {
        publish(AccountStatus())
        ui.request(chat, 0, AccountAction.Connect)
        assertTrue(events.isEmpty())
        publish(active.copy(translationApproved = false))
        ui.request(chat, 7, AccountAction.Discover)
        assertTrue(events.isEmpty())
        assertFalse(ui.selectModel(chat, 7, "small"))
        assertNull(ui.choiceOrNull())
    }

    @Test fun connectCancelAndDisconnectAreRevisionBound() {
        publish(AccountStatus(1, LinkPhase.SignedOut, canConnect = true))
        ui.request(chat, 1, AccountAction.Connect)
        publish(AccountStatus(2, LinkPhase.InBrowser, canConnect = true))
        ui.request(chat, 1, AccountAction.Connect)
        ui.request(chat, 2, AccountAction.Connect)
        ui.request(chat, 2, AccountAction.Cancel)
        publish(active)
        ui.request(chat, 2, AccountAction.Cancel)
        assertTrue(ui.selectModel(chat, 7, "small"))
        ui.request(chat, 7, AccountAction.Disconnect)
        assertNull(ui.choiceOrNull())
        assertEquals(listOf(AccountAction.Connect, AccountAction.Cancel, AccountAction.Disconnect), events)
    }

    @Test fun providerChangeCannotHideAReachableCancelOrInterruptSignOut() {
        for (phase in listOf(LinkPhase.InBrowser, LinkPhase.Verifying, LinkPhase.Disconnecting)) {
            publish(AccountStatus(8, phase))
            ui.select(api)
            assertEquals(chat, ui.provider)
            ui.request(chat, 8, AccountAction.Cancel)
        }
        assertEquals(listOf(AccountAction.Cancel, AccountAction.Cancel), events)
        publish(AccountStatus(9, LinkPhase.SignedOut))
        ui.select(api)
        assertEquals(api, ui.provider)
        ui.detach()
        ui.select(chat)
        assertEquals(api, ui.provider)
    }

    @Test fun restoredPendingConnectionCanBeRecheckedButNotCancelledByTheNewOwner() {
        val pending = ChatGptStatus(ChatGptPhase.CONNECTING, false, false)
            .accountSnapshot(4, hasBrowser = true, welcomeSeen = false)
        assertEquals(AccountIssue.SignInPending, pending.issue)
        assertTrue(pending.allows(chat, AccountAction.Check, now))
        assertFalse(pending.allows(chat, AccountAction.Cancel, now))
        assertFalse(pending.canPreview(now))
    }

    @Test fun completedSignInWinsLateCancellationAndRemainsLocalOnly() {
        val status = ChatGptStatus(ChatGptPhase.CONNECTED, false, true)
        val before = status.accountSnapshot(5, true, false, AccountIssue.Cancelled)
        assertEquals(LinkPhase.Linked, before.phase)
        assertNull(before.issue)
        assertTrue(before.welcomePending)
        assertFalse(before.canPreview(now))
        val after = status.accountSnapshot(6, true, true)
        assertTrue(after.canPreview(now))
        assertFalse(after.eligible(now))
        assertTrue(after.allows(chat, AccountAction.Disconnect, now))
        val cancelled = ChatGptStatus(ChatGptPhase.DISCONNECTED, true, false)
            .accountSnapshot(7, true, true, AccountIssue.Cancelled)
        assertEquals(AccountIssue.Cancelled, cancelled.issue)
        assertFalse(cancelled.canPreview(now))
    }

    @Test fun signInRequiresBothBrowserAndProviderPermission() {
        val available = ChatGptStatus(ChatGptPhase.DISCONNECTED, true, false)
        val noBrowser = available.accountSnapshot(1, false, false)
        assertFalse(noBrowser.allows(chat, AccountAction.Connect, now))
        assertEquals(AccountIssue.NoBrowser, noBrowser.issue)
        val unavailable = ChatGptStatus(ChatGptPhase.UNAVAILABLE, false, false)
        assertFalse(unavailable.accountSnapshot(2, true, false).allows(chat, AccountAction.Connect, now))
        assertTrue(available.accountSnapshot(3, true, false).allows(chat, AccountAction.Connect, now))
    }

    @Test fun explicitCatalogChoiceOnlyAndNoCrossProviderReuse() {
        assertNull(ui.choiceOrNull())
        assertFalse(ui.selectModel(api, 7, "small"))
        assertFalse(ui.selectModel(chat, 6, "small"))
        assertFalse(ui.selectModel(chat, 7, "other"))
        assertTrue(ui.selectModel(chat, 7, "small"))
        val review = requireNotNull(ui.choiceOrNull())
        assertTrue(ui.isCurrent(review))
        ui.select(api)
        assertNull(ui.choiceOrNull())
        assertTrue(ui.selectModel(api, 7, "small"))
        assertFalse(ui.isCurrent(review))
        ui.select(chat)
        assertNull(ui.choiceOrNull())
        assertTrue(ui.selectModel(chat, 7, "small"))
        assertFalse(ui.isCurrent(review))
    }

    @Test fun modelRefreshSwitchAndExpiryInvalidateReviewWithoutFallback() {
        assertTrue(ui.selectModel(chat, 7, "small"))
        val review = requireNotNull(ui.choiceOrNull())
        ui.request(chat, 7, AccountAction.Discover)
        assertNull(ui.choiceOrNull())
        assertTrue(ui.selectModel(chat, 7, "large"))
        assertFalse(ui.isCurrent(review))
        ui.request(chat, 7, AccountAction.SwitchAccount)
        assertNull(ui.choiceOrNull())
        publish(active.copy(revision = 8, accountNumber = 2))
        assertFalse(ui.selectModel(chat, 7, "small"))
        assertTrue(ui.selectModel(chat, 8, "small"))
        now = 100
        assertNull(ui.choiceOrNull())
        assertFalse(ui.selectModel(chat, 8, "small"))
        assertEquals(listOf(AccountAction.Discover, AccountAction.SwitchAccount), events)
    }

    @Test fun staleAccountAndPermissionChangesBlockImmediately() {
        assertTrue(ui.selectModel(chat, 7, "small"))
        val review = requireNotNull(ui.choiceOrNull())
        publish(active.copy(revision = 8))
        assertFalse(ui.isCurrent(review))
        for (phase in LinkPhase.entries.filter { it != LinkPhase.Linked }) {
            publish(active.copy(phase = phase))
            assertNull(ui.choiceOrNull())
        }
        for (issue in AccountIssue.entries) {
            publish(active.copy(issue = issue))
            assertNull(ui.choiceOrNull())
        }
        publish(active.copy(welcomePending = true))
        assertNull(ui.choiceOrNull())
        publish(active.copy(models = listOf(TranslationModel("large"))))
        assertNull(ui.choiceOrNull())
        owner.accounts.value = emptyMap()
        assertNull(ui.choiceOrNull())
    }

    @Test fun malformedAndDuplicateCatalogEntriesStayOutOfPicker() {
        val catalog = active.copy(models = listOf("small", "small", "bad id", "SK-example", "x".repeat(129))
            .map { TranslationModel(it) } + TranslationModel("large", "bad\nname"))
        assertEquals(listOf(TranslationModel("small")), catalog.catalog(now))
    }

    @Test fun localReviewCanNeverAuthorizePageSend() {
        publish(active.copy(translationApproved = false, localPreviewOnly = true))
        assertTrue(ui.selectModel(chat, 7, "small"))
        val preview = requireNotNull(ui.previewChoiceOrNull())
        assertNull(ui.choiceOrNull())
        assertFalse(ui.isCurrent(preview))
        publish(active.copy(phase = LinkPhase.Expired, translationApproved = false, localPreviewOnly = true))
        assertNull(ui.previewChoiceOrNull())
    }

    @Test fun labelIsNotAnIdAndDisposedProfileCannotOperate() {
        assertFalse(ui.selectModel(chat, 7, "Small model"))
        assertTrue(ui.selectModel(chat, 7, "small"))
        val reviewed = requireNotNull(ui.choiceOrNull())
        assertEquals("small", reviewed.model)
        ui.detach()
        assertFalse(ui.isCurrent(reviewed))
        assertFalse(ui.selectModel(chat, 7, "small"))
        ui.request(chat, 7, AccountAction.Disconnect)
        assertTrue(events.isEmpty())
    }
}
