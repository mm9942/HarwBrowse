package dev.harwbrowse

import android.os.SystemClock
import dev.harwbrowse.account.AccountStatus
import dev.harwbrowse.account.accountSnapshot
import dev.harwbrowse.siwc.PlanModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SiteAutoTranslationConsentTest {
    private val origin = "https://fiction.example.org"
    private val slot = EngineSlot("tab-a", 1, 1)
    private val plan = HarwPageChoice("chatgpt-plan", "model-a", "a".repeat(64))
    private val review = HarwDocumentReview(plan, PLAN_ANALYSIS_ENDPOINT, 8, 2, 1000, 2048)
    private val target = Target.Deutsch
    private val policy = SiteAutoTranslation()
    private val ownerKey = Any()
    private var provider = ChatGptStatus(ChatGptPhase.CONNECTED, false, true,
        listOf(PlanModel("model-a", "A"), PlanModel("model-b", "B")), 23L, Long.MAX_VALUE, plan.accountRef)
    private var account: AccountStatus? = provider.accountSnapshot(7L, true, true)
    private fun approval(key: Any = ownerKey) =
        PageAccountApproval({ provider }, { account }, SystemClock::elapsedRealtime, key)

    @Test fun evenALiveAccountCannotSkipPerPageReaderReview() {
        for (restricted in listOf("https://ncode.syosetu.com","https://kakuyomu.jp")) {
            check(!policy.enable(restricted,target,review,approval()))
            check(!policy.canReserve(restricted,target,slot,review,null,approval()))
        }
    }

    @Test fun externalRouteRequiresBothRevisionsAndTheSameAccountOwner() {
        check(!policy.enable(origin, target, review))
        check(policy.enable(origin, target, review, approval()))
        val grant = checkNotNull(policy.grant(origin))
        check(policy.matches(origin, target, plan))
        check(!policy.reserve(origin, target, slot, review, grant, null))
        check(!policy.reserve(origin, target, slot, review, grant, approval(Any())))
        check(policy.reserve(origin, target, slot, review, grant, approval()))
        check(policy.preferenceSnapshot() == listOf("$origin\tde"))
        check(!policy.reserve(origin, target, slot, review, grant, approval()))
    }

    @Test fun logoutAndSameAccountReturnCannotReuseApprovalOrSpendBudget() {
        check(policy.enable(origin, target, review, approval()))
        val old = checkNotNull(policy.grant(origin))
        val connected = provider
        account = null
        provider = provider.copy(phase = ChatGptPhase.DISCONNECTED, revision = 24L)
        check(!policy.wants(origin, target))
        check(!policy.reserve(origin, target, slot, review, old, approval()))
        provider = connected.copy(revision = 25L)
        account = provider.accountSnapshot(9L, true, true)
        check(!policy.matches(origin, target, plan) && policy.offer(origin, target))
        check(!policy.reserve(origin, target, slot, review, old, approval()))
        check(policy.enable(origin, target, review, approval()))
        val fresh = checkNotNull(policy.grant(origin))
        policy.pause(old)
        repeat(16) {
            check(policy.reserve(origin, target, slot.copy(epoch = it.toLong() + 1), review, fresh, approval()))
        }
        check(!policy.wants(origin, target))
    }

    @Test fun independentCatalogueAndOwnerChangesBetweenPreflightAndSendFailClosed() {
        check(policy.enable(origin, target, review, approval()))
        val original = checkNotNull(policy.grant(origin))
        check(policy.canReserve(origin, target, slot, review, original, approval()))
        provider = provider.copy(revision = 26L)
        check(!policy.reserve(origin, target, slot, review, original, approval()))
        check(!policy.matches(origin, target, plan))
        account = provider.accountSnapshot(8L, true, true)
        check(policy.enable(origin, target, review, approval()))
        val replacement = checkNotNull(policy.grant(origin))
        account = provider.accountSnapshot(9L, true, true)
        check(!policy.matches(origin, target, plan))
        check(!policy.reserve(origin, target, slot, review, replacement, approval()))
        check(policy.prefers(origin, target))
    }

    @Test fun providerRejectionOnlyRetiresMatchingGrantsThatExistedAtDispatch() {
        val other = "https://other.example.com"
        val renewed = "https://example.org"
        val independent = "https://example.com"
        val unrelated = "https://example.net"
        val secondProvider = provider.copy(accountRef = "b".repeat(64), revision = 50L)
        val secondAccount = secondProvider.accountSnapshot(8L, true, true)
        val secondApproval = PageAccountApproval({ secondProvider }, { secondAccount }, SystemClock::elapsedRealtime)
        check(policy.enable(unrelated, target, review.copy(choice = plan.copy(accountRef = secondProvider.accountRef)), secondApproval))
        check(policy.enable(origin, target, review, approval()))
        check(policy.enable(other, target, review.copy(choice = plan.copy(model = "model-b")), approval()))
        check(policy.enable(renewed, target, review, approval()))
        check(policy.enable(independent, target, review.copy(choice = HarwPageChoice("api", "fixture"))))
        val affected = policy.providerGrants(plan)
        check(policy.enable(renewed, target, review, approval()))
        affected.forEach(policy::pause)
        check(!policy.wants(origin, target) && !policy.wants(other, target))
        check(policy.prefers(origin, target) && policy.prefers(other, target))
        check(policy.wants(renewed, target) && policy.wants(independent, target))
        check(policy.wants(unrelated, target))
    }
}
