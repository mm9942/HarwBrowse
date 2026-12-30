package dev.harwbrowse

import org.junit.Test

class SiteAutoTranslationTest {
    private val origin="https://ncode.syosetu.com"
    private val choice=HarwPageChoice("api","model-a")
    private val review=HarwDocumentReview(choice,"https://fixture.invalid",8,2,1000,2048,1)
    private val slot=EngineSlot("tab-a",1,1)
    @Test fun exactSiteAndRouteAndLanguageOnly() {
        val policy=SiteAutoTranslation()
        check(!policy.wants(origin,Target.Deutsch))
        check(policy.enable(origin,Target.Deutsch,review))
        check(policy.wants(origin,Target.Deutsch))
        check(!policy.wants("https://syosetu.com",Target.Deutsch))
        check(!policy.wants(origin,Target.English))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(choice=choice.copy(accountRef="other"))))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(endpoint="other")))
        check(policy.reserve(origin,Target.Deutsch,slot,review))
        check(!policy.reserve(origin,Target.Deutsch,slot,review))
        check(policy.reserve(origin,Target.Deutsch,slot.copy(epoch=2),review))
        policy.disable(origin)
        check(!policy.wants(origin,Target.Deutsch))
        check(!policy.reserve(origin,Target.Deutsch,slot.copy(epoch=3),review))
    }
    @Test fun encryptedPreferenceRestoresIntentNotDispatchAuthority() {
        val first=SiteAutoTranslation()
        check(first.enable(origin,Target.Deutsch,review))
        val saved=checkNotNull(first.preferenceSnapshot())
        check(saved==listOf("$origin\tde"))
        val second=SiteAutoTranslation(restorationPending=true)
        check(second.preferenceSnapshot()==null)
        check(second.restorePreferences(saved))
        check(second.prefers(origin,Target.Deutsch))
        check(!second.wants(origin,Target.Deutsch))
        check(second.offer(origin,Target.Deutsch))
        check(!second.reserve(origin,Target.Deutsch,slot,review))
        second.noteReviewOffered(origin)
        check(!second.offer(origin,Target.Deutsch))
        check(second.enable(origin,Target.Deutsch,review))
        check(second.reserve(origin,Target.Deutsch,slot,review))
        second.disable(origin)
        check(second.preferenceSnapshot()==emptyList<String>())
        check(!second.offer(origin,Target.Deutsch))
    }
    @Test fun earlyRevocationAndNewChoiceWinOverLateStorageRead() {
        val policy=SiteAutoTranslation(restorationPending=true)
        policy.disable(origin)
        check(policy.enable("https://kakuyomu.jp",Target.English,review))
        check(policy.restorePreferences(listOf("$origin\tde","https://kakuyomu.jp\tde")))
        check(!policy.enabled(origin))
        check(policy.prefers("https://kakuyomu.jp",Target.English))
        check(policy.preferenceSnapshot()==listOf("https://kakuyomu.jp\ten"))
        policy.pauseForReview("https://kakuyomu.jp")
        check(!policy.offer("https://kakuyomu.jp",Target.English))
    }
    @Test fun corruptStoredRulesDoNotArmOrOverwriteTheVault() {
        val policy=SiteAutoTranslation(restorationPending=true)
        check(!policy.restorePreferences(listOf("$origin\tde","$origin\ten")))
        check(policy.preferenceSnapshot()==null)
        check(!policy.offer(origin,Target.Deutsch))
        check(SiteTranslationPreferenceCodec.decode(listOf("$origin/path\tde"))==null)
        check(SiteTranslationPreferenceCodec.decode(listOf("$origin\tnot-a-language"))==null)
        check(SiteTranslationPreferenceCodec.decode(listOf("$origin\tde\tsecret"))==null)
    }
    @Test fun boundedPageAndSessionBudgetNoReplay() {
        val policy=SiteAutoTranslation()
        check(!policy.enable("https://ncode.syosetu.com/path",Target.Deutsch,review))
        check(policy.enable(origin,Target.Deutsch,review))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(requests=9)))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(reservedOutputTokens=65537)))
        repeat(16){check(policy.reserve(origin,Target.Deutsch,slot.copy(epoch=it.toLong()+1),review))}
        check(!policy.reserve(origin,Target.Deutsch,slot.copy(epoch=100),review))
        check(!policy.offer(origin,Target.Deutsch))
    }
    @Test fun lateCancellationCannotPauseANewConfirmationEvenForSameRoute() {
        val policy=SiteAutoTranslation()
        check(policy.enable(origin,Target.Deutsch,review))
        val first=checkNotNull(policy.grant(origin))
        check(policy.canReserve(origin,Target.Deutsch,slot,review,first,null))
        check(policy.enable(origin,Target.Deutsch,review))
        val next=checkNotNull(policy.grant(origin))
        check(first!==next && !first.live())
        policy.pause(first)
        check(!policy.reserve(origin,Target.Deutsch,slot,review,first,null))
        check(policy.reserve(origin,Target.Deutsch,slot,review,next,null))
        policy.pause(next)
        check(!next.live() && !policy.wants(origin,Target.Deutsch))
        check(policy.prefers(origin,Target.Deutsch))
        check(!policy.reserve(origin,Target.Deutsch,slot.copy(epoch=2),review,next,null))
    }
}
