package dev.harwbrowse.account

import dev.harw.mobile.AppProviderRole
import dev.harwbrowse.ChatGptProvider
import dev.harwbrowse.HarwPageChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

class BrowserRoleOptionsTest {
    private val chat = TranslationProvider.ChatGPT
    private val linked = AccountStatus(
        revision = 7, phase = LinkPhase.Linked, accountNumber = 1,
        translationApproved = true, validUntilElapsedMs = 100,
        models = listOf(TranslationModel("small"), TranslationModel("small"),
            TranslationModel("other"), TranslationModel("sk-fixture")),
        accountRef = "a".repeat(64)
    )
    private val saved = HarwPageChoice(PLAN_PROVIDER, "small", linked.accountRef)
    private val owner = object : TranslationAccountOwner {
        override val accounts = MutableStateFlow(mapOf(chat to linked))
        override fun onForeground() = Unit
        override fun request(provider: TranslationProvider, revision: Long, action: AccountAction) = Unit
        override fun isLive(choice: TranslationChoice) = choice.model != "other" &&
            choice.revision == accounts.value.getValue(chat).revision && choice.accountNumber == 1
    }

    private fun publish(status: AccountStatus) {
        owner.accounts.value = mapOf(chat to status)
    }

    @Test fun onlyCompiledRolesCanBePicked() {
        val roles = AppProviderRole.entries
        assertEquals(setOf(AppProviderRole.CHAT, AppProviderRole.TRANSLATION),
            roles.filter { it.supported(false) }.toSet())
        assertEquals(5, roles.count { it.supported(true) })
        assertEquals(5, roles.map { it.title }.distinct().size)
    }

    @Test fun exactLiveCatalogueOnlyAndNeverAnApiSubstitute() {
        val plan = owner.planChoices(linked, 10)
        assertEquals(listOf(saved), plan)
        assertNull(savedModelProblem(saved, linked, plan, emptyList(), 10))
        val api = ApiRoleOptions("api", true, true, listOf("small"), listOf("small"))
        assertNotNull(savedModelProblem(saved, linked, emptyList(), listOf(api), 10))
        assertNotNull(savedModelProblem(saved.copy(accountRef = "b".repeat(64)), linked, plan, listOf(api), 10))
        assertNotNull(savedModelProblem(saved.copy(provider = "api"), linked, plan, listOf(api), 10))
        assertNotNull(savedModelProblem(saved.copy(accountRef = null), linked, plan, listOf(api), 10))
    }

    @Test fun expiredUnapprovedOrPreviewOnlyAccountsOfferNothing() {
        assertTrue(owner.planChoices(linked, 100).isEmpty())
        for (invalid in listOf(linked.copy(welcomePending = true), linked.copy(translationApproved = false),
            linked.copy(localPreviewOnly = true), linked.copy(accountRef = "invalid"),
            linked.copy(phase = LinkPhase.SignedOut))) {
            publish(invalid)
            assertTrue(owner.planChoices(invalid, 10).isEmpty())
        }
    }

    @Test fun retryRequiresNewEvidenceEvenIfTheModelNameComesBack() {
        val failed = linked.copy(revision = 8, issue = AccountIssue.DiscoveryFailed)
        publish(failed)
        assertTrue(failed.allows(chat, AccountAction.Discover, 10))
        assertTrue(owner.planChoices(failed, 10).isEmpty())
        assertNotNull(savedModelProblem(saved, failed, emptyList(), emptyList(), 10))
        val again = linked.copy(revision = 9)
        publish(again)
        assertTrue(owner.planChoices(linked, 10).isEmpty())
        assertEquals(listOf(saved), owner.planChoices(again, 10))
    }

    @Test fun logoutAndReturnToSameAliasDoNotReviveOldSelection() {
        val ui = TranslationAccount(owner) { 10L }
        assertTrue(ui.selectModel(chat, linked.revision, saved.model))
        val reviewed = requireNotNull(ui.choiceOrNull())
        publish(AccountStatus(revision = 8, phase = LinkPhase.SignedOut))
        publish(linked.copy(revision = 9, accountNumber = 2, accountRef = "b".repeat(64)))
        val again = linked.copy(revision = 10)
        publish(again)
        assertTrue(owner.planChoices(linked, 10).isEmpty())
        assertEquals(listOf(saved), owner.planChoices(again, 10))
        assertFalse(ui.isCurrent(reviewed))
    }

    @Test fun mergedDefaultsAndStaleOrUntrustedIdsAreNeverOffered() {
        val ids = listOf("org/model", "gone", "sk-fixture", "spoof\u202e", "white space")
        val result = ApiRoleOptions("api", true, true, ids,
            listOf("org/model", "org/model", "new", "sk-fixture", "spoof\u202e", "white space"))
        val exact = HarwPageChoice("api", "org/model")
        assertEquals(listOf(exact), result.choices)
        assertNull(result.reason(exact))
        assertNotNull(result.reason(exact.copy(model = "gone")))
        assertNotNull(result.reason(exact.copy(provider = "other")))
    }

    @Test fun disabledUnkeyedUndiscoveredAndReservedRoutesAreBlocked() {
        val ids = listOf("small")
        for (route in listOf(ApiRoleOptions("api", false, true, ids, ids),
            ApiRoleOptions("api", true, false, ids, ids),
            ApiRoleOptions("api", true, true, ids, null),
            ApiRoleOptions("api", true, true, ids, emptyList()),
            ApiRoleOptions(PLAN_PROVIDER, true, true, ids, ids))) {
            assertTrue(route.choices.isEmpty())
            assertNotNull(route.reason())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class BrowserRoleRevisionTest {
    @Test fun roleChangesRetireOldReviewAndLateCallbacksCannotRetireANewerOne() {
        val app = RuntimeEnvironment.getApplication()
        val owner = ChatGptAccountOwner(ChatGptProvider(), app.getSharedPreferences("role-fixture", 0),
            null, app, CoroutineScope(Dispatchers.Unconfined))
        fun current() = owner.accounts.value.getValue(TranslationProvider.ChatGPT)
        val initial = current()
        owner.pageAssignmentChanged(initial.revision)
        val changed = current()
        assertTrue(changed.revision > initial.revision)
        assertEquals(initial.copy(revision = changed.revision), changed)
        owner.pageAssignmentChanged(initial.revision)
        assertSame(changed, current())
        owner.pageAssignmentChanged(changed.revision)
        assertTrue(current().revision > changed.revision)
    }
}
