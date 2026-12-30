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
    // Each confirmation gets a distinct object, even for identical choices.
    // Never retain a page, renderer, token or account snapshot in the rule.
    internal class Grant(
        val origin:String,val target:Target,val choice:HarwPageChoice,val endpoint:String,
        private val approval:PageAccountApproval?
    ) {
        @Volatile private var retired=false
        fun retire(){retired=true}
        fun live()=!retired && !ArticleApproval.requiresForegroundReview(origin) && (if(choice.accountRef==null) choice.provider!="chatgpt-plan"
            else approval?.current(choice)==true)
        fun accepts(current:PageAccountApproval?)=live() && (choice.accountRef==null ||
            (approval?.sameSession(current)==true && current?.current(choice)==true))
    }
    private val rules=mutableStateMapOf<String,Grant>()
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
        // Older versions let a website rule bypass the per-excerpt review.
        // Drop only ineligible intent, never a valid preference for another site.
        for((origin,target) in restored) if(!ArticleApproval.requiresForegroundReview(origin) &&
            origin !in touchedBeforeRestore && origin !in preferences &&
            preferences.size<SiteTranslationPreferenceCodec.MAX_SITES) preferences[origin]=target
        touchedBeforeRestore.clear();loaded=true;return true
    }
    fun preferenceSnapshot():List<String>?=if(loaded)SiteTranslationPreferenceCodec.encode(preferences.toMap())else null
    fun noteStorageResult(saved:Boolean){storageNotice=if(saved)"" else "Website-Regel konnte nicht gespeichert werden. Beim Neustart erfolgt keine automatische Übertragung ohne neue Freigabe."}
    fun prefers(origin:String,target:Target)=preferences[origin]==target
    fun grant(origin:String)=rules[origin]
    fun wants(origin:String,target:Target)=remaining>0 && rules[origin]?.let {it.target==target && it.live()}==true
    fun enabled(origin:String)=preferences.containsKey(origin)
    fun offer(origin:String,target:Target)=!ArticleApproval.requiresForegroundReview(origin) &&
        (wants(origin,target)||(prefers(origin,target)&&rules[origin]?.live()!=true&&reviewOffered[origin]!=true))
    fun noteReviewOffered(origin:String){if(origin in preferences)reviewOffered[origin]=true}
    // A manual switch of recipient revokes session authority. Encrypted
    // intent can prompt again but can no longer submit a pending request.
    fun pauseAll() {
        rules.values.toList().forEach(Grant::retire)
        rules.clear()
        reviewOffered.clear()
    }
    fun pauseForReview(origin:String){rules.remove(origin)?.retire();noteReviewOffered(origin)}
    fun pause(grant:Grant?) {
        if(grant!=null && rules[grant.origin]===grant) pauseForReview(grant.origin)
    }

    // Capture at dispatch. A delayed provider failure can only retire those
    // exact grants, including on other sites that still use the same account.
    fun providerGrants(choice:HarwPageChoice):List<Grant> {
        val account=choice.accountRef ?:return emptyList()
        return rules.values.filter {it.choice.provider==choice.provider && it.choice.accountRef==account}
    }

    fun matches(origin:String,target:Target,choice:HarwPageChoice)=
        wants(origin,target) && rules[origin]?.choice==choice

    fun enable(origin:String,target:Target,review:HarwDocumentReview,approval:PageAccountApproval?=null):Boolean {
        val next=Grant(origin,target,review.choice,review.endpoint,approval.takeIf {review.choice.accountRef!=null})
        if(!next.live() || ArticleApproval.requiresForegroundReview(origin))return false
        if(directOrigin(origin)!=origin||origin.length>512||review.endpoint.isBlank()||
            !ArticleApproval.validModel(review.choice.model)||!bounded(review)||
            (origin !in preferences&&preferences.size>=SiteTranslationPreferenceCodec.MAX_SITES))return false
        if(!restoreAttempted)touchedBeforeRestore.add(origin)
        preferences[origin]=target
        reviewOffered.remove(origin)
        rules.put(origin,next)?.retire()
        return true
    }
    fun disable(origin:String){if(!restoreAttempted)touchedBeforeRestore.add(origin);rules.remove(origin)?.retire();preferences.remove(origin);reviewOffered.remove(origin)}
    private fun bounded(review:HarwDocumentReview)=review.count in 1..512 && review.requests in 1..8 &&
        review.inputBytes in 1..(128*1024) && review.reservedOutputTokens in 1..65536
    fun canReserve(origin:String,target:Target,slot:EngineSlot,review:HarwDocumentReview,
                   expected:Grant?,approval:PageAccountApproval?):Boolean {
        if(ArticleApproval.requiresForegroundReview(origin))return false
        val rule=rules[origin]?:return false
        return rule===expected && rule.target==target && rule.choice==review.choice && rule.endpoint==review.endpoint &&
            bounded(review) && review.requests<=remaining && slot !in attempted && attempted.size<32 && rule.accepts(approval)
    }
    fun reserve(origin:String,target:Target,slot:EngineSlot,review:HarwDocumentReview,
                expected:Grant?=rules[origin],approval:PageAccountApproval?=null):Boolean {
        if(!canReserve(origin,target,slot,review,expected,approval))return false
        attempted.add(slot);remaining-=review.requests
        return true
    }
}
