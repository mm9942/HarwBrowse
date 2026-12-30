package dev.harwbrowse.siwc

import dev.harwbrowse.TranslationDispatchFault
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** Fixed, local diagnostic classifications. Never retain or expose arbitrary
 * server messages, source text, response JSON, access tokens or account IDs. */
internal class PlanResponseFailure(
    val fault:TranslationDispatchFault,
    val httpStatus:Int?=null,
    val requestId:String?=null,
    val reportedTokens:Long?=null,
    val approvedTokens:Long?=null,
    val reasoningTokens:Long?=null,
):Exception() {
    fun withRequestId(id:String?)=PlanResponseFailure(fault,httpStatus,requestId?:safePlanRequestId(id),reportedTokens,approvedTokens,reasoningTokens)
}
internal fun safePlanRequestId(id:String?):String?=id?.takeIf{it.matches(Regex("req_[A-Za-z0-9_-]{1,120}"))}

private fun planCodeFault(code:String?):TranslationDispatchFault?=when(code){
    "subscription_sharing_user_not_eligible"->TranslationDispatchFault.PlanNotEligible
    "subscription_sharing_usage_limit_exceeded", "rate_limit_exceeded"->TranslationDispatchFault.PlanUsageLimit
    "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable"->TranslationDispatchFault.PlanUnavailable
    "subscription_sharing_unsupported_capability"->TranslationDispatchFault.PlanUnsupported
    "subscription_sharing_route_not_supported", "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context"->TranslationDispatchFault.PlanPolicy
    "subscription_sharing_invalid_user", "invalid_api_key", "invalid_token"->TranslationDispatchFault.PlanAuth
    else->null
}
internal fun planHttpFault(status:Int,body:String?):TranslationDispatchFault {
    val code=body?.takeIf{it.length<=16*1024}?.let{raw->runCatching{strictObject(raw).optJSONObject("error")?.optString("code")}.getOrNull()}
    return planCodeFault(code)?:when(status){
        401->TranslationDispatchFault.PlanAuth
        403->TranslationDispatchFault.PlanPolicy
        429->TranslationDispatchFault.PlanUsageLimit
        408,504->TranslationDispatchFault.Timeout
        in 500..599->TranslationDispatchFault.PlanUnavailable
        else->TranslationDispatchFault.RequestFailed
    }
}

/** A document request differs from chat. Luna supports structured output and
 * non-reasoning literal translation. Terra supports none/low; Astra requires at
 * least low. Keep unknown model capabilities untouched. SIWC does not
 * accept max_output_tokens: the native reviewed acceptance budget stays local. */
internal enum class PlanAnalysisRole { Terminology, Continuity, Verification }

private fun schemaObject(vararg fields:Pair<String,JSONObject>):JSONObject {
    val properties=JSONObject()
    val required=JSONArray()
    fields.forEach{(key,value)->properties.put(key,value);required.put(key)}
    return JSONObject().put("type","object").put("additionalProperties",false)
        .put("required",required).put("properties",properties)
}
private fun schemaArray(items:JSONObject)=JSONObject().put("type","array").put("items",items)
private fun schemaString()=JSONObject().put("type","string")
private fun schemaEnum(vararg values:String)=schemaString().put("enum",JSONArray(values.toList()))
private fun evidenceSchema()=schemaObject("slot" to JSONObject().put("type","integer"),"quote" to schemaString())

/** Role schemas mirror the native closed contract; slot counts, exact source
 * quotes, UTF-8 witnesses, enum membership, output and admission are checked
 * independently by Harwness. No arbitrary caller-provided schema. */
private fun analysisSchema(role:PlanAnalysisRole):Pair<String,JSONObject> = when(role){
    PlanAnalysisRole.Terminology->"harw_terms" to schemaObject("terms" to schemaArray(
        schemaObject("source" to evidenceSchema(),"rendering" to schemaString())))
    PlanAnalysisRole.Continuity->"harw_relations" to schemaObject("relations" to schemaArray(
        schemaObject("subject" to evidenceSchema(),"other" to evidenceSchema(),"kind" to
            schemaEnum("parent_of","adoptive_parent_of","biological_sibling","adoptive_sibling","spouse","address","uncertain"))))
    PlanAnalysisRole.Verification->"harw_checks" to schemaObject("checks" to schemaArray(
        schemaEnum("ok","meaning","omission","terminology","continuity","formatting")))
}

internal fun externalPlanRequest(model:String,input:String,instruction:String,documentCount:Int?,
                                 analysisRole:PlanAnalysisRole?=null):JSONObject {
    require(documentCount==null||documentCount in 1..8192)
    require(documentCount==null||analysisRole==null)
    val request=JSONObject().put("model",model).put("stream",true).put("store",false)
        .put("instructions",instruction)
        .put("input",JSONArray().put(JSONObject().put("role","user").put("content",input)))
    val literalJob=documentCount!=null||analysisRole!=null
    val known=model in setOf("gpt-6-luna","gpt-6.1-terra","gpt-6.3-astra")
    val effort=when {
        literalJob && model in setOf("gpt-6-luna","gpt-6.1-terra")->"none"
        model=="gpt-6.1-terra" || (literalJob&&model=="gpt-6.3-astra")->"low"
        else->null
    }
    effort?.let{request.put("reasoning",JSONObject().put("effort",it))}
    if(known&&literalJob){
        val (name,schema)=if(analysisRole!=null)analysisSchema(analysisRole)
            else "harw_document_translation" to schemaObject("values" to schemaArray(schemaString()))
        request.put("text",JSONObject().put("format",JSONObject().put("type","json_schema").put("name",name).put("strict",true).put("schema",schema)))
    }
    return request
}

internal data class CompletedPlanText(val text:String,val outputTokens:Long)
internal data class PlanSseStream(val text:String,val requestId:String?)

/** A framed terminal event is completion of the Responses stream. Do not
 * wait for an unrelated EOF/keepalive timeout after receiving it. This only
 * detects framing; completedPlanText still validates the entire response. */
internal fun readPlanSse(input:InputStream,live:()->Unit):String {
    val out=ByteArrayOutputStream();val event=ByteArrayOutputStream()
    val source=input.buffered(8192);var lineBytes=0;var last=-1
    while(true){
        if(out.size()%8192==0)live()
        val next=source.read()
        if(next<0)break
        if(out.size()>=1_048_576)throw PlanResponseFailure(TranslationDispatchFault.Oversized)
        out.write(next);event.write(next)
        if(next==10){
            val blank=lineBytes==0||(lineBytes==1&&last==13)
            lineBytes=0;last=-1
            if(blank){
                live()
                val raw=event.toByteArray().decodeToString(throwOnInvalidSequence=true)
                    .lineSequence().filter{it.startsWith("data:")}.map{it.drop(5).trimStart()}.joinToString("\n")
                event.reset()
                val type=if(raw=="[DONE]")"[DONE]" else runCatching{strictObject(raw).optString("type")}.getOrNull()
                if(type in setOf("[DONE]","response.completed","response.failed","response.cancelled","response.incomplete","error","response.refusal.delta","response.refusal.done"))break
            }
        }else{lineBytes++;last=next}
    }
    return out.toByteArray().decodeToString(throwOnInvalidSequence=true)
}


/** No delta ever reaches the page. Only the exact completed, text-only
 * assistant response with complete usage and matching model can be passed
 * to the native IR validator. Distinguish provider errors from framing faults. */
internal fun completedPlanText(stream:String,model:String,limit:Long):CompletedPlanText {
    fun fail(fault:TranslationDispatchFault):Nothing=throw PlanResponseFailure(fault)
    try {
        if(stream.length>1_048_576)fail(TranslationDispatchFault.Oversized)
        var output:String?=null
        var tokens=0L
        var started:String?=null
        val data=mutableListOf<String>()
        for(line in stream.lineSequence()){
            if(line.startsWith("data:"))data.add(line.drop(5).trimStart())
            if(line.isNotEmpty()||data.isEmpty())continue
            val raw=data.joinToString("\n")
            data.clear()
            if(raw=="[DONE]"){if(output==null)fail(TranslationDispatchFault.Incomplete);continue}
            if(output!=null)fail(TranslationDispatchFault.StreamProtocol)
            val event=strictObject(raw)
            when(event.get("type") as String){
                "error","response.failed"->{
                    val error=event.optJSONObject("response")?.optJSONObject("error")?:event.optJSONObject("error")?:event
                    fail(planCodeFault(error.optString("code"))?:TranslationDispatchFault.RequestFailed)
                }
                "response.cancelled"->fail(TranslationDispatchFault.Incomplete)
                "response.incomplete"->{
                    if(event.optJSONObject("response")?.optJSONObject("incomplete_details")?.optString("reason")=="max_output_tokens")fail(TranslationDispatchFault.OutputBudget)
                    fail(TranslationDispatchFault.Incomplete)
                }
                "response.refusal.delta","response.refusal.done"->fail(TranslationDispatchFault.ModelRefusal)
                "response.created"->{
                    if(started!=null)fail(TranslationDispatchFault.StreamProtocol)
                    started=event.getJSONObject("response").get("id") as String
                    if(started.isNullOrBlank())fail(TranslationDispatchFault.StreamProtocol)
                }
                "response.completed"->{
                    val root=event.getJSONObject("response")
                    val id=root.get("id") as String
                    if(id.isBlank()||(started!=null&&started!=id))fail(TranslationDispatchFault.StreamProtocol)
                    if(root.opt("status")!="completed"||!root.isNull("error"))fail(TranslationDispatchFault.Incomplete)
                    if(root.opt("model")!=model)fail(TranslationDispatchFault.ModelMismatch)
                    val usage=root.optJSONObject("usage")?.opt("output_tokens") as? Number?:fail(TranslationDispatchFault.UsageMissing)
                    tokens=usage.toLong()
                    if(usage.toDouble()!=tokens.toDouble()||tokens<=0)fail(TranslationDispatchFault.UsageMissing)
                    if(tokens>limit){
                        val hidden=root.optJSONObject("usage")?.optJSONObject("output_tokens_details")?.opt("reasoning_tokens") as? Number
                        val reasoning=hidden?.toLong()?.takeIf{hidden.toDouble()==it.toDouble()&&it in 0..tokens}
                        throw PlanResponseFailure(TranslationDispatchFault.OutputBudget,reportedTokens=tokens,approvedTokens=limit,reasoningTokens=reasoning)
                    }
                    val items=root.getJSONArray("output")
                    for(i in 0 until items.length()){
                        val item=items.getJSONObject(i)
                        if(item.opt("type")=="reasoning")continue
                        if(item.opt("type")!="message"||item.opt("role")!="assistant")fail(TranslationDispatchFault.ToolReply)
                        if(output!=null||item.opt("status")!="completed")fail(TranslationDispatchFault.StreamProtocol)
                        val content=item.getJSONArray("content")
                        val text=StringBuilder()
                        for(j in 0 until content.length()){
                            val part=content.getJSONObject(j)
                            when(part.opt("type")){
                                "refusal"->fail(TranslationDispatchFault.ModelRefusal)
                                "output_text"->{text.append(part.get("text") as String);if(text.length>256*1024)fail(TranslationDispatchFault.Oversized)}
                                else->fail(TranslationDispatchFault.ToolReply)
                            }
                        }
                        output=text.toString()
                    }
                    if(output.isNullOrBlank())fail(TranslationDispatchFault.MissingText)
                }
            }
        }
        if(data.isNotEmpty()||output==null)fail(TranslationDispatchFault.Incomplete)
        return CompletedPlanText(output,tokens)
    }catch(e:PlanResponseFailure){throw e}
    catch(_:Exception){fail(TranslationDispatchFault.StreamProtocol)}
}
internal fun completedPlanText(stream:PlanSseStream,model:String,limit:Long):CompletedPlanText =
    try{completedPlanText(stream.text,model,limit)}catch(e:PlanResponseFailure){throw e.withRequestId(stream.requestId)}
