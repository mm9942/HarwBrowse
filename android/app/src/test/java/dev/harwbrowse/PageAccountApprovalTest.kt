package dev.harwbrowse

import android.os.SystemClock
import dev.harwbrowse.account.AccountIssue
import dev.harwbrowse.account.AccountStatus
import dev.harwbrowse.account.TranslationModel
import dev.harwbrowse.account.accountSnapshot
import dev.harwbrowse.siwc.PlanModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageAccountApprovalTest {
    private val account = "a".repeat(64)
    private val plan = HarwPageChoice("chatgpt-plan", "fixture", account)
    private val api = HarwPageChoice("api", "local")
    private val provider = ChatGptStatus(ChatGptPhase.CONNECTED, false, true,
        listOf(PlanModel("fixture", "Model")), 23L, Long.MAX_VALUE, account)
    private val active = provider.accountSnapshot(7L, true, true)
    private var owner: AccountStatus? = active
    private val pin = PageAccountApproval({ provider }, { owner }, SystemClock::elapsedRealtime)

    @Test fun localTranslationWithExternalAuxiliaryRequiresOwnerConsent() {
        val mixed = listOf(api, plan)
        check(pin.accepts(mixed, provider))
        val blocked = listOf(
            active.copy(welcomePending = true) to PageRoleBlock.Welcome,
            active.copy(issue = AccountIssue.Denied) to PageRoleBlock.Approval,
            active.copy(translationApproved = false) to PageRoleBlock.Approval,
            active.copy(localPreviewOnly = true) to PageRoleBlock.Preview,
            active.copy(validUntilElapsedMs = 0L) to PageRoleBlock.Expired,
            active.copy(accountRef = "b".repeat(64)) to PageRoleBlock.Account
        )
        for ((snapshot, reason) in blocked) {
            owner = snapshot
            check(pin.block(plan, provider) == reason)
            check(!pin.accepts(mixed, provider))
            check(pin.accepts(listOf(api), null))
        }
        owner = null
        check(!pin.accepts(mixed, provider))
    }

    @Test fun accountAndTransportRevisionsAreIndependentAndCannotBeReused() {
        check(pin.accepts(listOf(plan), provider))
        check(pin.block(plan, provider.copy(revision = 24L)) == PageRoleBlock.Changed)
        owner = active.copy(revision = 8L, issue = AccountIssue.Denied)
        check(!pin.accepts(listOf(plan), provider))
        owner = active.copy(revision = 9L)
        check(pin.block(plan, provider) == PageRoleBlock.Changed)
        val reopened = PageAccountApproval({ provider }, { owner }, SystemClock::elapsedRealtime)
        check(reopened.accepts(listOf(plan), provider))
    }

    @Test fun bothCataloguesAndTheExactAccountMustMatch() {
        val other = provider.copy(models = listOf(PlanModel("other", "Other")))
        check(pin.block(plan, other) == PageRoleBlock.Catalogue)
        check(pin.block(plan, provider.copy(accountRef = "c".repeat(64))) == PageRoleBlock.Account)
        check(pin.block(plan, null) == PageRoleBlock.NotConnected)
        owner = active.copy(models = listOf(TranslationModel("other")))
        check(pin.block(plan, provider) == PageRoleBlock.Catalogue)
        owner = active.copy(models = listOf(TranslationModel("fixture", " ")))
        check(!pin.accepts(listOf(plan), provider))
    }

    @Test fun rowLabelsOmitAliasesAndChangedRecipientsInvalidateTheQuote() {
        val role = PageAnalysisRole.Terminology
        val config = PageRoleConfiguration(mapOf(role to PageRoleOption(plan, null)))
        check(config.withinProjection(setOf(role),true))
        check(!config.withinProjection(setOf(role),false))
        val apiRoles=PageRoleConfiguration(mapOf(role to PageRoleOption(api,null)))
        check(apiRoles.withinProjection(setOf(role),false))
        check(!PageRoleConfiguration(emptyMap()).withinProjection(setOf(role),true))
        check(config[role]?.label == "ChatGPT · fixture")
        check(PageRoleOption(api, null).label == "api · local")
        val row = AnalysisCall(AnalysisRange(role, 0, 1), plan, PLAN_ANALYSIS_ENDPOINT, 250, 2048)
        check(config.matches(setOf(role), listOf(row)))
        check(!config.matches(setOf(role), emptyList()))
        check(!config.matches(setOf(role), listOf(row.copy(choice = api))))
        check(!config.matches(setOf(role), listOf(row.copy(choice = plan.copy(model = "other")))))
        check(!config.matches(setOf(role), listOf(row.copy(choice = plan.copy(accountRef = "d".repeat(64))))))
        owner = active.copy(revision = 8L)
        val changed = config.recheck(pin, provider)
        check(changed[role]?.blocked == PageRoleBlock.Changed)
        check(!changed.canPrepare(setOf(role)) && changed.canPrepare(emptySet()))
        check(!changed.permitsExistingAutoRule())
    }
}
