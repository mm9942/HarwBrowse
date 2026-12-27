package dev.harwbrowse

import dev.harwbrowse.siwc.*
import dev.harwbrowse.account.accountSnapshot
import dev.harwbrowse.translation.Literal
import dev.harwbrowse.translation.Preview
import dev.harwbrowse.translation.TranslationRoute
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatGptProviderTest {
    private val host = "urn:uuid:00000000-0000-4000-8000-000000000001"
    private val client = "oaiapp_sample"

    @Test fun verifiedCatalogGrantProjectsARealBoundedPlanChoice() {
        val now = android.os.SystemClock.elapsedRealtime()
        val model = PlanModel("sample", "Sample")
        val deadline = planGrantDeadline(1010L, 1000L, now)
        assertEquals(now + 10_000L, deadline)
        assertEquals(0L, planGrantDeadline(1000L, 1000L, now))
        assertEquals(0L, planGrantDeadline(Long.MAX_VALUE, 1000L, now))
        val linked = ChatGptStatus(ChatGptPhase.CONNECTED, false, true, listOf(model), 9L, deadline)
        assertTrue(linked.canTranslate)
        val snapshot = linked.accountSnapshot(1, true, true)
        assertTrue(snapshot.translationApproved)
        assertEquals(deadline, snapshot.validUntilElapsedMs)
        assertTrue(snapshot.eligible(now))
        assertFalse(snapshot.eligible(deadline))
        assertFalse(linked.copy(phase = ChatGptPhase.EXPIRED).canTranslate)
        assertFalse(linked.copy(models = emptyList()).canTranslate)
        assertFalse(linked.copy(grantUntilElapsedMs = 0L).canTranslate)
    }

    @Test fun externalAccountAliasIsLocalStableAndBoundToVerifiedAccount() {
        val secret=ByteArray(32){(it+1).toByte()}
        val first=opaquePlanAccount(secret,client,"fixture-subject")
        assertTrue(first.matches(Regex("[0-9a-f]{64}")))
        assertEquals(first,opaquePlanAccount(secret,client,"fixture-subject"))
        assertNotEquals(first,opaquePlanAccount(secret,client,"other-subject"))
        assertNotEquals(first,opaquePlanAccount(secret,"other-client","fixture-subject"))
        assertNotEquals(first,opaquePlanAccount(ByteArray(32){9},client,"fixture-subject"))
        val now=android.os.SystemClock.elapsedRealtime()
        val snapshot=ChatGptStatus(ChatGptPhase.CONNECTED,false,true,listOf(PlanModel("fixture","Fixture")),1,now+1000,first)
        assertEquals(first,snapshot.accountSnapshot(1,true,true).accountRef)
        assertNull(snapshot.copy(phase=ChatGptPhase.EXPIRED).accountSnapshot(2,true,true).accountRef)
        assertNull(ChatGptProvider().externalLease(first,"fixture"))
    }

    @Test fun signInUsesTheNormalSystemBrowserTask() {
        val valid = android.net.Uri.parse("https://auth.openai.com/api/accounts/authorize?state=synthetic")
        val intent = dev.harwbrowse.account.externalSignInIntent(valid, "com.example.browser")
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertTrue(intent.hasCategory(android.content.Intent.CATEGORY_BROWSABLE))
        assertEquals("com.example.browser", intent.`package`)
        assertEquals(valid, intent.data)
        assertTrue(intent.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertNull(intent.extras)
        assertTrue(runCatching { dev.harwbrowse.account.externalSignInIntent(
            android.net.Uri.parse("https://example.invalid/api/accounts/authorize"), "com.example.browser") }.isFailure)
    }

    @Test fun signInErrorsExposeOnlyBoundedPhases() {
        assertEquals(dev.harwbrowse.account.AccountIssue.Timeout,
            dev.harwbrowse.account.siwcFailureIssue(SiwcFailure(SiwcFailureKind.CallbackTimeout)))
        assertEquals(dev.harwbrowse.account.AccountIssue.Denied,
            dev.harwbrowse.account.siwcFailureIssue(SiwcFailure(SiwcFailureKind.Denied)))
        assertEquals(dev.harwbrowse.account.AccountIssue.InvalidResponse,
            dev.harwbrowse.account.siwcFailureIssue(SiwcFailure()))
        assertNull(SiwcFailure(SiwcFailureKind.CallbackTimeout).message)
    }

    @Test fun signedTokenIssuedDuringNetworkExchangeUsesVerificationClock() {
        val pair=java.security.KeyPairGenerator.getInstance("RSA").apply {initialize(2048)}.generateKeyPair()
        val pub=pair.public as java.security.interfaces.RSAPublicKey
        fun unsigned(v:java.math.BigInteger)=v.toByteArray().let {if(it[0]==0.toByte()) it.copyOfRange(1,it.size) else it}
        val jwks=JSONObject().put("keys",org.json.JSONArray().put(JSONObject()
            .put("kid","fixture").put("kty","RSA").put("alg","RS256").put("use","sig")
            .put("n",siwcBase64(unsigned(pub.modulus))).put("e",siwcBase64(unsigned(pub.publicExponent)))))
        val header=siwcBase64("""{"alg":"RS256","kid":"fixture"}""".toByteArray())
        val payload=siwcBase64(JSONObject().put("iss",SiwcIssuer).put("aud",SiwcResource)
            .put("nbf",1005L).put("iat",1005L).put("exp",1010L).put("client_id",client)
            .put("sub","fixture-subject").toString().toByteArray())
        val signed="$header.$payload"
        val signature=java.security.Signature.getInstance("SHA256withRSA").apply {
            initSign(pair.private);update(signed.toByteArray())
        }.sign()
        val token="$signed.${siwcBase64(signature)}"
        assertTrue(runCatching {verifySiwcJwt(token,jwks,SiwcResource,1000L,client)}.isFailure)
        assertEquals("fixture-subject",verifySiwcJwt(token,jwks,SiwcResource,1005L,client).getString("sub"))
        assertTrue(runCatching {verifySiwcJwt(token,jwks,SiwcResource,1010L,client)}.isFailure)
        assertTrue(runCatching {verifySiwcJwt(token,jwks,"https://wrong.example",1005L,client)}.isFailure)
    }

    @Test fun noDeploymentGrantMeansNoSignInOrRequests() = runBlocking {
        val provider = ChatGptProvider()
        assertFalse(provider.restore().canConnect)
        assertEquals(ChatGptPhase.UNAVAILABLE, provider.connect { fail("Unexpected browser") }.phase)
        assertTrue(provider.loadModels().models.isEmpty())
        assertNull(provider.previewRoute("example", Target.Deutsch, Usage(1, 100, 0)))
        assertFalse(provider.status().canTranslate)
        assertEquals(ChatGptSignOut.UNAVAILABLE, provider.disconnect())
    }

    @Test fun sessionChangesInvalidateMatchingCatalogSnapshots() {
        val client = ChatGptProvider()
        assertEquals(client.status(), client.status())
        assertNotEquals(client.status(), ChatGptProvider().status())
        val model = PlanModel("demo", "Demo")
        val first = ChatGptStatus(ChatGptPhase.CONNECTED, false, true, listOf(model), 1L)
        val later = first.copy(revision = 2L)
        assertNotEquals(first, later)
        assertFalse(later.canTranslate)
    }

    @Test fun registrationAndReturningAccountAreDistinct() {
        val first = SiwcAttempt(49152, host, null)
        val again = SiwcAttempt(49153, host, client)
        assertTrue(first.authorizeUrl.contains("agent_name_hint=HarwBrowse"))
        assertTrue(first.authorizeUrl.contains("code_challenge_method=S256"))
        assertFalse(first.authorizeUrl.contains(first.verifier))
        assertFalse(again.authorizeUrl.contains("agent_name_hint"))
        assertNotEquals(first.state, again.state)
        assertNotEquals(first.nonce, again.nonce)
        assertNotEquals(first.verifier, again.verifier)
        val callback = "/auth/callback?state=" + first.state + "&code=sample"
        assertTrue(runCatching { first.callback(callback) }.isFailure)
        assertTrue(first.callback(callback + "&client_id=" + client) is SiwcCallback.Code)
        val returning = "/auth/callback?state=" + again.state + "&code=sample"
        assertTrue(again.callback(returning) is SiwcCallback.Code)
        for (invalid in listOf(callback, returning + "&state=duplicate", returning + "&error=access_denied",
            returning + "&client_id=oaiapp_other", returning + "#fragment", "https://example.org" + returning)) {
            assertTrue(runCatching { again.callback(invalid) }.isFailure)
        }
        assertEquals(SiwcCallback.Denied, again.callback("/auth/callback?state=" + again.state + "&error=access_denied"))
    }

    @Test fun identityDoesNotGrantPlanUsage() {
        val scopes = "openid offline_access resource.invoke chatgpt.tokens.use.direct"
        assertTrue(hasPlan(scopes))
        scopes.split(" ").forEach { assertFalse(hasPlan(scopes.replace(it, ""))) }
        assertFalse(hasPlan("openid profile email"))
        assertFalse(hasPlan(scopes + ".extra"))
        assertFalse(ChatGptStatus(ChatGptPhase.CONNECTED, false, true).canTranslate)
    }

    @Test fun discoveryPreservesOrderAndRejectsDuplicateSlugsAndKeys() {
        val a = """{"slug":"a","visibility":"list","display_name":"Alpha"}"""
        val b = """{"slug":"b","visibility":"list","display_name":"Beta"}"""
        val hidden = """{"visibility":"hidden"}"""
        fun catalog(items: String) = visibleModels("""{"models":[$items]}""")
        assertEquals(listOf("b", "a"), catalog("$b,$hidden,$a").map { it.slug })
        assertTrue(runCatching { catalog("$a,$a") }.isFailure)
        assertTrue(runCatching { strictObject("""{"scope":"x","scope":"y"}""") }.isFailure)
    }

    @Test fun closedDeploymentDoesNotReadThePageOrAcceptFabricatedAuthority() {
        val provider = ChatGptProvider()
        val route = TranslationRoute(Destination("local", "openai-chatgpt-plan", "example", "stamp"),
            Target.Deutsch, Usage(1, 2048, 0))
        val shown = Preview(route, "digest", 0, 1, listOf(Literal("n0", "Sample")))
        assertFalse(provider.issuedHere(Any()))
        var sampled = false
        assertNull(PlanPageApproval.onClick(provider, shown) { sampled = true; null })
        assertFalse(sampled)
        assertEquals("Sample", reviewedSlots(shown, setOf("n0")).single().text)
        assertTrue(runCatching { reviewedSlots(shown, emptySet()) }.isFailure)
        assertTrue(runCatching { reviewedSlots(shown, setOf("n1")) }.isFailure)
        val secret = Preview(route, "digest", 0, 1, listOf(Literal("n0", "Password")))
        assertTrue(runCatching { reviewedSlots(secret, setOf("n0")) }.isFailure)
    }

    @Test fun onlyCompleteExactSlotSetsCanReachTheCompiler() {
        val rows = listOf(Literal("n0", "One"), Literal("n1", "Two"))
        fun event(values: String): String {
            val body = JSONObject.quote(values)
            return """data: {"type":"response.completed","response":{"id":"sample","status":"completed","model":"demo","usage":{"output_tokens":12},"output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":$body}]}]}}""" + "\n\n"
        }
        val valid = event("""{"n1":"Zwei","n0":"Eins"}""")
        fun read(stream: String) = completedPlan(stream, "demo", rows, 20)
        assertEquals(listOf("Eins", "Zwei"), read(valid).map { it.text })
        for (invalid in listOf(
            "data: [DONE]\n\n", valid + valid, valid.replace("demo", "other"),
            valid.replace("output_tokens\":12", "output_tokens\":25"),
            event("""{"n0":"Eins"}"""), event("""{"n0":"Eins","n2":"Falsch"}"""),
            event("""{"n0":"Eins","n1":"Zwei","n1":"Drei"}"""),
            event("""{"n0":"Eins","n1":"<button>"}""")
        )) assertTrue(runCatching { read(invalid) }.isFailure)
    }

    @Test fun refreshNeverSpendsBeforeDurableMarkerOrClearsItBeforeCommit() {
        val binding = listOf("host", "client", "subject")
        val marked = binding + "reauthorize"
        var saved = binding
        val steps = mutableListOf<String>()
        fun rotate(failAt: String): String = rotateGrant(binding,
            saveBinding = { value ->
                val step = if (value == marked) "block" else "enable"
                steps.add(step)
                if (step == failAt) false else { saved = value; true }
            },
            exchange = {
                assertEquals(marked, saved)
                steps.add("exchange")
                check(failAt != "exchange")
                "replacement"
            },
            saveGrant = {
                assertEquals(marked, saved)
                steps.add("commit")
                failAt != "commit"
            })
        val sequence = listOf("block", "exchange", "commit", "enable")
        sequence.forEachIndexed { i, failed ->
            steps.clear()
            saved = binding
            assertTrue(runCatching { rotate(failed) }.isFailure)
            assertEquals(sequence.take(i + 1), steps)
            assertEquals(if (i == 0) binding else marked, saved)
        }
        steps.clear()
        saved = binding
        assertEquals("replacement", rotate(""))
        assertEquals(sequence, steps)
        assertEquals(binding, saved)
    }

    @Test fun onlyTheReviewedSinglePlanAllowanceIsAccepted() {
        val single = Usage(1, 2048, 0)
        assertFalse(admitsPlan(single.copy(tokens = 4096)))
        assertFalse(admitsPlan(single.copy(micros = 1)))
        assertFalse(admitsPlan(single.copy(requests = 2)))
        assertTrue(admitsPlan(single))
    }
}
