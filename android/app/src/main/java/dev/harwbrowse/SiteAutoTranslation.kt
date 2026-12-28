package dev.harwbrowse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Encrypted owner-local preference only. No path, text, model, recipient,
 * token, account, budget or authority is restored from disk. */
internal object SiteTranslationPreferenceCodec {
    const val MAX_SITES=16
    fun decode(encoded:List<String>):Map<String,Target>? {
        if(encoded.size>MAX_SITES)return null
        val result=linkedMapOf<String,Target>()
        for(row in encoded) {
            val fields=row.split('\t')
            if(fields.size!=2||fields[0].length>512||directOrigin(fields[0])!=fields[0])return null
            val target=Target.fromCode(fields[1])?:return null
            if(result.put(fields[0],target)!=null)return null
        }
        return result
    }
    fun encode(preferences:Map<String,Target>):List<String> =
        preferences.toSortedMap().map{(origin,target)->"$origin\t${target.code}"}.also{require(decode(it)==preferences)}
    val vault=LocalVault("harw.normal.site-translation.v1",{decode(it)!=null},16*1024)
}

/** Session-only provider authority, separate from the durable preference.
 * The rule cannot grant DOM or network authority; the original foreground IR
 * capture/native permit still decide. Reservations are never refunded/replayed. */
internal class SiteAutoTranslation(restorationPending:Boolean=false) {
    private data class Rule(val target:Target,val choice:HarwPageChoice,val endpoint:String)
    private val rules=mutableStateMapOf<String,Rule>()
    private val preferences=mutableStateMapOf<String,Target>()
    private val reviewOffered=mutableStateMapOf<String,Boolean>()
    private val attempted=mutableSetOf<EngineSlot>()
    private val touchedBeforeRestore=mutableSetOf<String>()
    private var remaining by mutableStateOf(32)
    private var loaded by mutableStateOf(!restorationPending)
    private var restoreAttempted=!restorationPending
    var storageNotice by mutableStateOf("")
        private set
    fun restorePreferences(encoded:List<String>?):Boolean {
        if(restoreAttempted)return false
        restoreAttempted=true
        val restored=encoded?.let(SiteTranslationPreferenceCodec::decode)
        if(restored==null){storageNotice="Gespeicherte Website-Regeln nicht verfügbar. Änderungen gelten nur für diese Sitzung.";return false}
        // Never overwrite a setting made before storage was loaded.
        for((origin,target) in restored)if(origin !in touchedBeforeRestore&&origin !in preferences&&preferences.size<SiteTranslationPreferenceCodec.MAX_SITES)preferences[origin]=target
        touchedBeforeRestore.clear();loaded=true;return true
    }
    fun preferenceSnapshot():List<String>?=if(loaded)SiteTranslationPreferenceCodec.encode(preferences.toMap())else null
    fun noteStorageResult(saved:Boolean){storageNotice=if(saved)"" else "Website-Regel konnte nicht gespeichert werden. Beim Neustart erfolgt keine automatische Übertragung ohne neue Freigabe."}
    fun prefers(origin:String,target:Target)=preferences[origin]==target
    fun wants(origin:String,target:Target)=rules[origin]?.target==target&&remaining>0
    fun enabled(origin:String)=preferences.containsKey(origin)
    fun offer(origin:String,target:Target)=wants(origin,target)||
        (prefers(origin,target)&&origin !in rules&&reviewOffered[origin]!=true)
    fun noteReviewOffered(origin:String){if(origin in preferences)reviewOffered[origin]=true}
    fun pauseForReview(origin:String){rules.remove(origin);noteReviewOffered(origin)}
    /** A provider/account rejection suspends, but never erases, all matching
     * session auto-grants. A new explicit review is required to re-arm them. */
    fun pauseProvider(choice:HarwPageChoice){
        val account=choice.accountRef?:return
        val affected=rules.filterValues{it.choice.provider==choice.provider&&it.choice.accountRef==account}.keys.toList()
        affected.forEach(::pauseForReview)
    }
    fun matches(origin:String,target:Target,choice:HarwPageChoice)=
        remaining>0&&rules[origin]?.let{it.target==target&&it.choice==choice}==true
    fun enable(origin:String,target:Target,review:HarwDocumentReview):Boolean {
        if(directOrigin(origin)!=origin||origin.length>512||review.endpoint.isBlank()||
            !ArticleApproval.validModel(review.choice.model)||!bounded(review)||
            (origin !in preferences&&preferences.size>=SiteTranslationPreferenceCodec.MAX_SITES))return false
        if(!restoreAttempted)touchedBeforeRestore.add(origin)
        preferences[origin]=target
        rules[origin]=Rule(target,review.choice,review.endpoint)
        return true
    }
    fun disable(origin:String){if(!restoreAttempted)touchedBeforeRestore.add(origin);rules.remove(origin);preferences.remove(origin);reviewOffered.remove(origin)}
    private fun bounded(review:HarwDocumentReview)=review.count in 1..512 && review.requests in 1..8 &&
        review.inputBytes in 1..(128*1024) && review.reservedOutputTokens in 1..65536
    fun reserve(origin:String,target:Target,slot:EngineSlot,review:HarwDocumentReview):Boolean {
        val rule=rules[origin]?:return false
        if(rule.target!=target||rule.choice!=review.choice||rule.endpoint!=review.endpoint||!bounded(review)||
            review.requests>remaining||slot in attempted||attempted.size>=32)return false
        attempted.add(slot);remaining-=review.requests
        return true
    }
}
