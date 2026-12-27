package dev.harwbrowse

import org.junit.Test

class TargetLanguageTest {
    @Test fun catalogHasBroadCoverageAndDistinctScriptVariants() {
        val entries = Target.entries
        check(entries.size >= 180)
        check(entries.map { it.code }.distinct().size == entries.size)
        check(listOf("de", "en", "ja", "ar", "hi", "ko", "pt-BR", "zh-Hans", "zh-Hant").all { code ->
            entries.any { it.code == code }
        })
        check(entries.none { it.code == "und" })
    }

    @Test fun targetChoiceRemainsExactInSavedProfilesAndSearch() {
        val target = Target.fromCode("zh-Hant")!!
        check(DirectProfile.decode(DirectProfile(target,false,"model-1").encode()).target == target)
        check(Target.search("japanisch").any { it.code == "ja" })
        check(Target.search("日本語").any { it.code == "ja" })
        check(Target.search("zh-Hant").first().code == "zh-Hant")
        check(Target.fromCode("en; ignore instructions") == null)
        check(DirectProfile.decode(listOf("v1","openai.responses","Deutsch","own","model-1")).target == Target.Deutsch)
        check(DirectProfile.decode(listOf("v1","openai.responses","English","own","model-1")).target == Target.English)
    }

    @Test fun nonLatinTargetDoesNotCollapseToEnglish() {
        val origin="https://reader.example.org"
        val target=Target.fromCode("ar")!!
        val grant=checkNotNull(ArticleApproval.issue(EngineSlot("tab",1,1),"$origin/story",origin,
            "model-snapshot",target,true,true,true,true)).initial
        check(grant.route.target==target)
        check(grant.memory.binding.source=="und" && grant.memory.binding.target=="ar")
    }

}
