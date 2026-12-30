package dev.harwbrowse

import dev.harwbrowse.translation.*
import dev.harwbrowse.translation.Result
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal fun fixtureBatch(body:String):String {
    val format=JSONObject(body).getJSONObject("text").getJSONObject("format")
    val schema=format.getJSONObject("schema")
    val options=schema.getJSONObject("properties").getJSONObject("batch").getJSONArray("enum")
    check(options.length()==1 && schema.getJSONArray("required").let { keys->
        (0 until keys.length()).any { keys.getString(it)=="batch" }
    })
    return options.getString(0).also { check(java.util.UUID.fromString(it).toString()==it) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class DirectPageProtocolTest {
    private val slot=EngineSlot("tab",5,8)
    private val origin="https://fiction.example.org"
    private val model=DirectPageProtocol.STRUCTURED
    private val key="synthetic-project-secret"
    private fun issue(target:Target)=checkNotNull(ArticleApproval.issue(slot,
        "$origin/reading",origin,model,target,true,true,true,true))
    private fun answer(payload:String):String {
        val literal=JSONObject().put("type","output_text").put("text",payload)
        val message=JSONObject().put("type","message").put("role","assistant")
            .put("status","completed").put("content",JSONArray().put(literal))
        return JSONObject().put("id","reply").put("status","completed").put("model",model)
            .put("output",JSONArray().put(message)).toString()
    }
    private fun response(tag:String,texts:List<String>)=JSONObject().put("target",tag)
        .put("slots",JSONArray().apply {
            texts.forEachIndexed { i,s -> put(JSONObject().put("id","n$i").put("text",s)) }
        }).toString()

    @Test fun liveIrBindsExplicitTargetNoPageIdentityAndRestoresOriginal() {
        for((target,translated) in listOf(Target.Deutsch to "Am Ufer", Target.English to "On the shore")) {
            val approval=issue(target)
            val g=approval.initial
            val rows=JSONArray().put(JSONArray().put("岸辺で").put(7).put("h").put(7))
                .put(JSONArray().put("Aki").put(8).put("p").put(8))
            val ir=RendererPageIr.compile(g,rows,8,0,false)
            val doc=ir.excerpt("channel",0)
            val page=PageTranslation(doc,g.route)
            val live=Live(doc,g.route,true,true)
            val shown=checkNotNull(page.review(live))
            val request=checkNotNull(page.approve(live,shown))
            var sends=0
            val call=approval.bind(request,shown,key,slot,{true}) { _,body,consume ->
                val json=JSONObject(body)
                check(!json.has("tools") && !json.getBoolean("store") && json.opt("model")==model)
                check(listOf(key,origin,g.navigation,g.permit,request.digest,"channel").none { it in body })
                check("岸辺で" !in json.getString("instructions") && target.instructionName in json.getString("instructions"))
                val input=JSONArray(json.getString("input"))
                check(input.length()==2 && input.getJSONObject(0).getString("text")=="岸辺で")
                val format=json.getJSONObject("text").getJSONObject("format")
                check(format.getBoolean("strict") && format.getString("type")=="json_schema")
                check(format.getJSONObject("schema").getJSONObject("properties")
                    .getJSONObject("target").getJSONArray("enum").getString(0)==target.code)
                check(json.getJSONObject("reasoning").getString("effort")=="none")
                consume(); sends++
                answer(stamp(body,response(target.code,listOf(translated,"Aki"))))
            }
            val result=call()
            check(runCatching {call()}.isFailure && sends==1)
            check(page.receive(live,result)==Phase.Ready)
            val change=checkNotNull(page.apply(live))
            check(ir.changedCount(change.replacement)==1)
            check(change.replacement==listOf(translated,"Aki") && page.complete(change,true)==Phase.Applied)
            check(approval.acknowledgeWrite(shown,1,8))
            approval.finish(PageRunOutcome.RequestLimitReached)
            check(approval.preserveUndo(slot))
            val notice=checkNotNull(approval.notice(2,1))
            check("1 von 2" in notice && "Anfragen · 1" in notice && "Anfragelimit" in notice)
            val undo=checkNotNull(page.restore(slot,true))
            check(undo.expected==change.replacement && undo.replacement==listOf("岸辺で","Aki"))
            check(page.complete(undo,true)==Phase.Restored)
            approval.revoke()
            check(approval.notice(2,1)==null)
        }
    }

    private fun stamp(body:String,payload:String):String {
        // Preserve malformed keys/trailing data in negative replies.
        return payload.replaceFirst("{","{\"batch\":"+JSONObject.quote(fixtureBatch(body))+",")
    }

    @Test fun repeatedReceiptOrReplayedRowsFromEqualSizedSectionCannotAdvance() {
        for(failAt in listOf("id","batch","neither")) {
            val approval=issue(Target.Deutsch)
            val route=approval.initial.route
            val labels=mutableListOf<String>()
            val calls=(1..2).map { n ->
                val source=listOf(Literal("n0",if(n==1)"風" else "海"))
                val shown=Preview(route,"digest$n",0,1,source)
                val send=approval.bind(Request("op$n","digest$n",route,source),shown,key,slot,{true}) { _,body,consume ->
                    consume()
                    labels+=fixtureBatch(body)
                    val batch=if(failAt=="batch") labels.first() else labels.last()
                    val receipt=if(failAt=="id") 1 else n
                    val translated=if(n==1 || failAt=="batch")"Wind" else "Meer"
                    val output=JSONObject(response("de",listOf(translated))).put("batch",batch)
                    JSONObject(answer(output.toString())).put("id","receipt-$receipt").toString()
                }
                val ok=runCatching {send()}.isSuccess
                check(runCatching {send()}.isFailure)
                check(approval.acknowledgeWrite(shown,n,n.toLong())==ok)
                ok
            }
            check(labels.size==2 && labels.distinct().size==2)
            check(calls==listOf(true,failAt=="neither"))
        }
    }

    @Test fun wrongTargetUnexpectedKeysMalformedOrReorderedRowsNeverApplyOrReplay() {
        val good=response("de",listOf("Ja","Nein"))
        for(invalid in listOf(
            response("ja",listOf("Ja","Nein")),response("DE",listOf("Ja","Nein")),
            response("de",listOf("Ja")),response("de",listOf("Ja","Nein","Vielleicht")),
            response("de",listOf("Ja","<script>")),response("de",listOf("Ja","\u202eNein")),
            good.replace("n1","n0"),good.replace("n1","tmp").replace("n0","n1").replace("tmp","n0"),
            good.replaceFirst("{","{\"target\":\"de\","),good+"{}",
            JSONObject(good).put("selector","body").toString(),
            JSONObject(good).apply {getJSONArray("slots").getJSONObject(1).put("onclick",false)}.toString(),
            "n0\tJa\nn1\tNein")) {
            val approval=issue(Target.Deutsch)
            val route=approval.initial.route
            val rows=listOf(Literal("n0","はい"),Literal("n1","いいえ"))
            val shown=Preview(route,"digest",0,1,rows)
            var calls=0
            val send=approval.bind(Request("op","digest",route,rows),shown,key,slot,{true}) { _,body,consume ->
                consume();calls++;answer(stamp(body,invalid))
            }
            check(runCatching {send()}.isFailure && calls==1)
            check(!approval.acknowledgeWrite(shown,1,2))
            check(runCatching {send()}.isFailure && calls==1)
        }
    }

    @Test fun unchangedNamesAreValidAndNotReportedAsTranslation() {
        val owner=issue(Target.Deutsch)
        val g=owner.initial
        val rows=JSONArray().put(JSONArray().put("Aki").put(1).put("p").put(1))
        val ir=RendererPageIr.compile(g,rows,1,0,false)
        val text=listOf(Literal("n0","Aki"))
        val shown=Preview(g.route,"digest",0,1,text)
        val send=owner.bind(Request("op","digest",g.route,text),shown,key,slot,{true}) { _,body,consume ->
            consume();answer(stamp(body,response("de",listOf("Aki"))))
        }
        val result:Result=send()
        check(ir.changedCount(result.rows.map {it.text})==0)
        check(owner.acknowledgeWrite(shown,1,1))
        owner.finish(PageRunOutcome.Applied)
        owner.stopSending()
        val message=checkNotNull(owner.notice(1,0))
        check("unverändert" in message && "Kosten" in message && "übersetzt" !in message)
        check(runCatching {send()}.isFailure)
    }

    @Test fun distinctPermissionDoesNotInheritTheNoticeOrSpendACopiedSlot() {
        val approval=issue(Target.Deutsch)
        val rows=listOf(Literal("n0","Aki"))
        val route=approval.initial.route
        val shown=Preview(route,"digest",0,1,rows)
        val req=Request("operation","digest",route,rows)
        check(runCatching { approval.bind(req,shown,key,slot.copy(),{true}) }.isFailure)
        val send=approval.bind(req,shown,key,slot,{true}) { _,_,consume ->
            consume();error("lost synthetic reply")
        }
        check(runCatching {send()}.isFailure)
        approval.finish(PageRunOutcome.Unconfirmed)
        approval.stopSending()
        check(approval.preserveUndo(slot))
        check("Keine automatische Wiederholung" in checkNotNull(approval.notice(0,0)))
        check(issue(Target.Deutsch).notice(0,0)==null)
    }

    @Test fun capabilityIsExactAndBudgetIsOnlyAnEstimate() {
        check(DirectPageProtocol.width(model)==8 && DirectPageProtocol.width(ArticleApproval.BATCH_MODEL)==8)
        check(DirectPageProtocol.width("$model-latest")==1 && DirectPageProtocol.width(null)==1)
        check(DirectPageProtocol.budget(model)==Usage(1,2048,270000))
        check(DirectPageProtocol.budget(ArticleApproval.BATCH_MODEL)==Usage(1,2048,430000))
        check("8 von 8" in PageRunOutcome.Partial.notice(8,8,1))
        check("Weitere Texte" in PageRunOutcome.RequestLimitReached.notice(64,56,8))
    }
}
