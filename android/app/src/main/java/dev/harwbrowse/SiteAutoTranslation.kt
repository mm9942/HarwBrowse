package dev.harwbrowse

import androidx.compose.runtime.mutableStateMapOf

/** Session-only user opt-in. The rule cannot grant DOM or network authority;
 * the normal foreground IR capture and native provider permit still decide.
 * Charge reservations are conservative and never refunded/replayed here. */
internal class SiteAutoTranslation {
    private data class Rule(val target:Target,val choice:HarwPageChoice,val endpoint:String)
    private val rules=mutableStateMapOf<String,Rule>()
    private val attempted=mutableSetOf<EngineSlot>()
    private var remaining=32
    fun wants(origin:String,target:Target)=rules[origin]?.target==target
    fun enabled(origin:String)=rules.containsKey(origin)
    fun matches(origin:String,target:Target,choice:HarwPageChoice)=
        rules[origin]?.let{it.target==target&&it.choice==choice}==true
    fun enable(origin:String,target:Target,review:HarwDocumentReview):Boolean {
        if(directOrigin(origin)!=origin||origin.length>512||review.endpoint.isBlank()||
            !ArticleApproval.validModel(review.choice.model)||!bounded(review)||
            (origin !in rules&&rules.size>=16))return false
        rules[origin]=Rule(target,review.choice,review.endpoint)
        return true
    }
    fun disable(origin:String){rules.remove(origin)}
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
