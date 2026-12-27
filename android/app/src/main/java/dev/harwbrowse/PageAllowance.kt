package dev.harwbrowse

import dev.harwbrowse.translation.Preview
import dev.harwbrowse.translation.TranslationRoute

/** UI-thread consent. A new page, provider, slot or uncertain write ends the run. */
internal class PageAllowance(
    private val slot:EngineSlot, private val url:String, private val route:TranslationRoute,
    private val elapsed:()->Long
) {
    private val start=elapsed()
    private var last=start
    private var pending:Preview?=null
    private val digests=mutableSetOf<String>()
    private var stopped=false

    fun active():Boolean {
        val now=elapsed()
        if(now<last || now-start !in 0L until DURATION) stop()
        last=now
        return !stopped
    }
    fun issue(surface:EngineSlot, address:String, shown:Preview):Boolean {
        val digest=shown.digest
        val valid=active() && pending==null && slot===surface && address==url &&
            route==shown.route && route.limit.requests==1 && route.limit.tokens==2048L &&
            shown.index==0 && shown.count==1 && shown.rows.size in 1..8 &&
            (shown.rows.size==1 || route.destination.model==ArticleApproval.BATCH_MODEL) &&
            shown.rows.sumOf {it.text.length}<=4096 &&
            digest.matches(Regex("[0-9a-f]{64}")) && digests.size<MAX && digests.add(digest)
        if(!valid) {stop();return false}
        pending=shown
        return true
    }
    fun acknowledge(shown:Preview, confirmed:Boolean):Boolean {
        if(!active() || pending!==shown || !confirmed) {stop();return false}
        pending=null
        return true
    }
    fun stop() {stopped=true;pending=null}
    companion object {
        const val DURATION=180000L
        const val MAX=8
    }
}
