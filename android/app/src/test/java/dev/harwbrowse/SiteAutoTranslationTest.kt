package dev.harwbrowse

import org.junit.Test

class SiteAutoTranslationTest {
    private val origin="https://ncode.syosetu.com"
    private val choice=HarwPageChoice("chatgpt-plan","model-a","account-a")
    private val review=HarwDocumentReview(choice,"ChatGPT · Responses",8,2,1000,2048,1)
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
    @Test fun boundedPageAndSessionBudgetNoReplay() {
        val policy=SiteAutoTranslation()
        check(!policy.enable("https://ncode.syosetu.com/path",Target.Deutsch,review))
        check(policy.enable(origin,Target.Deutsch,review))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(requests=9)))
        check(!policy.reserve(origin,Target.Deutsch,slot,review.copy(reservedOutputTokens=65537)))
        repeat(16){check(policy.reserve(origin,Target.Deutsch,slot.copy(epoch=it.toLong()+1),review))}
        check(!policy.reserve(origin,Target.Deutsch,slot.copy(epoch=100),review))
    }
}
