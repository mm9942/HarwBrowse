package dev.harwbrowse

import dev.harwbrowse.siwc.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlanResponseFaultTest {
    private fun failure(block:()->Unit):PlanResponseFailure {
        val error=runCatching(block).exceptionOrNull()
        assertTrue("Expected fixed typed response fault",error is PlanResponseFailure)
        return error as PlanResponseFailure
    }
    private fun completed(text:String,tokens:Int=42,model:String="gpt-6-luna",items:String?=null):String =
        "data: {\"type\":\"response.completed\",\"response\":{\"id\":\"fixture-response\",\"status\":\"completed\",\"model\":${JSONObject.quote(model)},\"usage\":{\"output_tokens\":$tokens},\"output\":${items ?: "[{\"type\":\"message\",\"role\":\"assistant\",\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":${JSONObject.quote(text)}}]}]"}}}\n\n"

    @Test fun exactHttpAndStreamingErrorsAreDistinctAndNeverLeakProviderMessage() {
        val body="""{"error":{"code":"subscription_sharing_usage_limit_exceeded","message":"private website text TOKEN"}}"""
        assertEquals(TranslationDispatchFault.PlanUsageLimit,planHttpFault(429,body))
        assertEquals(TranslationDispatchFault.PlanPolicy,planHttpFault(403,"""{"detail":"private"}"""))
        assertEquals(TranslationDispatchFault.PlanUnsupported,planHttpFault(400,"""{"error":{"code":"subscription_sharing_unsupported_capability","param":"input"}}"""))
        assertEquals(TranslationDispatchFault.PlanUnavailable,planHttpFault(503,"{}"))
        assertEquals(TranslationDispatchFault.PlanAuth,planHttpFault(401,"{}"))
        val stream="data: {\"type\":\"response.failed\",\"response\":$body}\n\n"
        val fault=failure{completedPlanText(stream,"gpt-6-luna",100)}
        assertEquals(TranslationDispatchFault.PlanUsageLimit,fault.fault)
        assertNull(fault.message)
        assertEquals(TranslationDispatchFault.OutputBudget,failure{completedPlanText(completed("{}",110),"gpt-6-luna",100)}.fault)
        val overflow=failure{completedPlanText(completed("{}",110).replace("\"output_tokens\":110","\"output_tokens\":110,\"output_tokens_details\":{\"reasoning_tokens\":90}"),"gpt-6-luna",100)}
        assertEquals(110L,overflow.reportedTokens);assertEquals(100L,overflow.approvedTokens);assertEquals(90L,overflow.reasoningTokens)
        assertEquals(TranslationDispatchFault.ModelMismatch,failure{completedPlanText(completed("{}",42,"other"),"gpt-6-luna",100)}.fault)
        assertEquals(TranslationDispatchFault.Incomplete,failure{completedPlanText("data: {\"type\":\"response.incomplete\"}\n\n","gpt-6-luna",100)}.fault)
        assertEquals(TranslationDispatchFault.Incomplete,failure{completedPlanText("data: {\"type\":\"response.output_text.delta\",\"delta\":\"secret\"}\n\n","gpt-6-luna",100)}.fault)
    }

    @Test fun completeReasoningAndMultipleTextFragmentsAreAcceptedButToolsAndRefusalsAreNot() {
        val items="""[{"type":"reasoning"},{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"{\"values\":["},{"type":"output_text","text":"\"hello\"]}"}]}]"""
        val response=completed("",items=items)
        val text=completedPlanText(response,"gpt-6-luna",100)
        assertEquals("""{"values":["hello"]}""",text.text)
        assertEquals(42,text.outputTokens)
        assertEquals(TranslationDispatchFault.ToolReply,failure{completedPlanText(completed("",items="""[{"type":"function_call"}]"""),"gpt-6-luna",100)}.fault)
        assertEquals(TranslationDispatchFault.ModelRefusal,failure{completedPlanText(completed("",items="""[{"type":"message","role":"assistant","status":"completed","content":[{"type":"refusal","refusal":"private"}]}]"""),"gpt-6-luna",100)}.fault)
    }

    @Test fun framedTerminalDoesNotWaitForStalledEof() {
        val bytes=completed("{}",42).encodeToByteArray()
        val input=object:java.io.InputStream(){
            var delivered=false
            override fun read():Int=error("Unbuffered read")
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                check(!delivered){"A completed stream must not wait for EOF"}
                delivered=true;bytes.copyInto(b,off);return bytes.size
            }
        }
        assertEquals("{}",completedPlanText(readPlanSse(input){},"gpt-6-luna",100).text)
    }

    @Test fun lunaDocumentRequestUsesNoReasoningAndStrictTextSchemaNotUnsupportedOutputCap() {
        val input="""{"source_locale":"und","target_locale":"en","groups":[["prose",["fixture"]]]}"""
        val doc=externalPlanRequest("gpt-6-luna",input,"Translate literals",1)
        assertEquals("none",doc.getJSONObject("reasoning").getString("effort"))
        assertFalse(doc.has("max_output_tokens"));assertFalse(doc.getBoolean("store"));assertTrue(doc.getBoolean("stream"))
        assertEquals(input,doc.getJSONArray("input").getJSONObject(0).getString("content"))
        val format=doc.getJSONObject("text").getJSONObject("format")
        assertEquals("json_schema",format.getString("type"));assertTrue(format.getBoolean("strict"))
        assertEquals("values",format.getJSONObject("schema").getJSONArray("required").getString(0))
        val chat=externalPlanRequest("gpt-6-luna","Hello","Chat",null)
        assertFalse(chat.has("reasoning"));assertFalse(chat.has("text"))
        val unknown=externalPlanRequest("other",input,"Translate literals",1)
        assertFalse(unknown.has("reasoning"));assertFalse(unknown.has("text"))
    }
    @Test fun exactSelectedTerraAndAstraUseSupportedBoundedReasoning() {
        val chat=externalPlanRequest("gpt-6.1-terra","Hello","Chat",null)
        assertEquals("low",chat.getJSONObject("reasoning").getString("effort"))
        assertFalse(chat.has("text"))
        val terra=externalPlanRequest("gpt-6.1-terra","literal","Translate",2)
        assertEquals("none",terra.getJSONObject("reasoning").getString("effort"))
        assertEquals("json_schema",terra.getJSONObject("text").getJSONObject("format").getString("type"))
        val astra=externalPlanRequest("gpt-6.3-astra","literal","Translate",2)
        assertEquals("low",astra.getJSONObject("reasoning").getString("effort"))
        assertEquals("gpt-6.3-astra",astra.getString("model"))
        assertFalse(astra.has("max_output_tokens"))
        assertEquals("json_schema",astra.getJSONObject("text").getJSONObject("format").getString("type"))
    }

    @Test fun auxiliaryPlanRolesUseExactTypedSchemaAndSupportedEffort() {
        for(role in PlanAnalysisRole.entries){
            val req=externalPlanRequest("gpt-6.1-terra","literal","Native reviewed instruction",null,role)
            assertFalse(req.has("max_output_tokens"))
            assertEquals("none",req.getJSONObject("reasoning").getString("effort"))
            val schema=req.getJSONObject("text").getJSONObject("format").getJSONObject("schema")
            val key=when(role){
                PlanAnalysisRole.Terminology->"terms"
                PlanAnalysisRole.Continuity->"relations"
                PlanAnalysisRole.Verification->"checks"
            }
            assertEquals(key,schema.getJSONArray("required").getString(0))
            assertFalse(schema.getBoolean("additionalProperties"))
            val astra=externalPlanRequest("gpt-6.3-astra","literal","Native reviewed instruction",null,role)
            assertEquals("low",astra.getJSONObject("reasoning").getString("effort"))
            assertEquals("gpt-6.3-astra",astra.getString("model"))
        }
        val unknown=externalPlanRequest("fixture-model","literal","Native reviewed instruction",null,PlanAnalysisRole.Terminology)
        assertFalse(unknown.has("reasoning"));assertFalse(unknown.has("text"))
        assertTrue(runCatching{externalPlanRequest("gpt-6.1-terra","literal","Native reviewed instruction",2,PlanAnalysisRole.Verification)}.isFailure)
    }

}
