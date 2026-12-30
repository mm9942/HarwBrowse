package dev.harwbrowse

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Catalog-backed BCP-47 target. Never accept arbitrary model instructions as a language. */
internal class Target private constructor(val code:String) {
    private val locale=Locale.forLanguageTag(code)
    val name:String get()=when(code) {
        "de" -> "Deutsch"
        "en" -> "English"
        else -> locale.getDisplayName(Locale.GERMAN)
    }
    val nativeName:String get()=locale.getDisplayName(locale)
    val instructionName:String get()="$name ($code)"
    val profileToken:String get()=when(code) {
        "de" -> "Deutsch"
        "en" -> "English"
        else -> code
    }
    override fun equals(other:Any?)=other is Target && other.code==code
    override fun hashCode()=code.hashCode()
    companion object {
        val Deutsch=Target("de")
        val English=Target("en")
        private val variants=listOf("zh-Hans","zh-Hant","pt-BR","pt-PT","en-GB","en-US","es-419",
            "sr-Latn","sr-Cyrl","az-Latn","az-Cyrl","uz-Latn","uz-Cyrl","pa-Guru","pa-Arab",
            "fil","yue","haw","sco","gsw","ceb","ilo","kok","mai","mni","sat","bho","lus","ast","ckb","nan","wuu")
        val entries:List<Target> by lazy {
            val codes=(Locale.getISOLanguages().toList()+Locale.getAvailableLocales().map {it.language}+variants)
                .map {Locale.forLanguageTag(it).toLanguageTag()}.filter {it !in setOf("und","mul","zxx","mis") && it.matches(Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*"))}
                .distinct().filter {it!="de" && it!="en"}
            val collator=Collator.getInstance(Locale.GERMAN)
            listOf(Deutsch,English)+codes.map(::Target).sortedWith { a,b ->
                collator.compare(a.name,b.name).takeIf {it!=0} ?: a.code.compareTo(b.code)
            }
        }
        fun fromCode(code:String):Target?=entries.firstOrNull {it.code==code}
        fun fromProfileToken(value:String):Target?=when(value) {
            "Deutsch" -> Deutsch
            "English" -> English
            else -> fromCode(value)?.takeIf {it.profileToken==value}
        }
        private fun fold(text:String)=Normalizer.normalize(text,Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
        fun search(query:String):List<Target> {
            val needle=fold(query.trim())
            if(needle.isEmpty())return entries
            return entries.filter { t ->
                listOf(t.code,t.name,t.nativeName,t.locale.getDisplayName(Locale.ENGLISH)).any {fold(it).contains(needle)}
            }.sortedBy {if(it.code.equals(query.trim(),ignoreCase=true))0 else 1}
        }
    }
}


/** Persist a catalog code, never a free-form instruction. */
internal object TargetPreference {
    private const val KEY="translation-target-language"
    fun read(preferences:android.content.SharedPreferences):Target =
        runCatching {preferences.getString(KEY,null)?.let(Target::fromCode)}.getOrNull() ?: Target.Deutsch
    fun write(preferences:android.content.SharedPreferences,target:Target) {
        preferences.edit().putString(KEY,target.code).apply()
    }
}
