package dev.harwbrowse

import org.junit.Test

class SiteAutoTranslationTest {
    private val origin="https://fiction.example.org"
    private val choice=HarwPageChoice("api","model-a")
    private val review=HarwDocumentReview(choice,"https://fixture.invalid",8,2,1000,2048,1)
    private val slot=EngineSlot("tab-a",1,1)
    @Test fun siteConsentCannotAuthorizeProtectedReaderAutomationEvenAfterUpgrade() {
        for(restricted in listOf("https://syosetu.com","https://ncode.syosetu.com","https://novel18.syosetu.com",
                "https://kakuyomu.jp","https://www.kakuyomu.jp")) {
            val policy=SiteAutoTranslation(restorationPending=true)
            check(policy.restorePreferences(listOf("$restricted\tde","$origin\ten")))
            check(!policy.prefers(restricted,Target.Deutsch) && !policy.enabled(restricted))
            check(!policy.offer(restricted,Target.Deutsch))
            check(!policy.enable(restricted,Target.Deutsch,review))
            check(!policy.wants(restricted,Target.Deutsch))
            check(!policy.reserve(restricted,Target.Deutsch,slot,review))
            check(policy.preferenceSnapshot()==listOf("$origin\ten"))
            check(needsExcerpt("$restricted/works/123",choice))
        }
    }

    @Test fun leavingTheRouteRetiresEverySiteGrantAndKeepsOnlyIntent() {
        val policy=SiteAutoTranslation()
        check(policy.enable(origin,Target.Deutsch,review))
        val old=checkNotNull(policy.grant(origin))
        policy.pauseAll()
        check(!old.live() && policy.prefers(origin,Target.Deutsch))
        check(!policy.wants(origin,Target.Deutsch) && policy.offer(origin,Target.Deutsch))
        check(!policy.reserve(origin,Target.Deutsch,slot,review,old))
    }

    @Test fun exactSiteAndRouteAndLanguageOnly() {
        val policy=SiteAutoTranslation()
        check(!policy.wants(origin,Target.Deutsch))
        check(policy.enable(origin,Target.Deutsch,review))
        check(policy.wants(origin,Target.Deutsch))
        check(!policy.wants("https://example.org",Target.Deutsch))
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
        check(policy.enable("https://other.example.com",Target.English,review))
        check(policy.restorePreferences(listOf("$origin\tde","https://other.example.com\tde")))
        check(!policy.enabled(origin))
        check(policy.prefers("https://other.example.com",Target.English))
        check(policy.preferenceSnapshot()==listOf("https://other.example.com\ten"))
        policy.pauseForReview("https://other.example.com")
        check(!policy.offer("https://other.example.com",Target.English))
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
        check(!policy.enable("$origin/path",Target.Deutsch,review))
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
