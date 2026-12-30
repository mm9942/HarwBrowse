package dev.harwbrowse

import dev.harwbrowse.siwc.RegisteredMobileAttempt
import dev.harwbrowse.siwc.RegisteredMobileClient
import dev.harwbrowse.siwc.RegisteredMobileCallback
import dev.harwbrowse.siwc.siwcPkceChallenge
import org.junit.Assert.*
import org.junit.Test

class RegisteredMobileAttemptTest {
    private val redirect = "https://example.invalid/auth/openai/callback"
    private val client = RegisteredMobileClient("oaiapp_synthetic", redirect)

    @Test fun authorizationUsesExactRegisteredLinkAndFreshValues() {
        val first = RegisteredMobileAttempt(client, 1_000L)
        val second = RegisteredMobileAttempt(client, 1_000L)
        assertNotEquals(first.state, second.state)
        assertNotEquals(first.nonce, second.nonce)
        assertNotEquals(first.verifier, second.verifier)
        assertTrue(first.authorizeUrl.startsWith("https://auth.openai.com/api/accounts/authorize?"))
        assertTrue(first.authorizeUrl.contains("redirect_uri=https%3A%2F%2Fexample.invalid%2Fauth%2Fopenai%2Fcallback"))
        assertTrue(first.authorizeUrl.contains("code_challenge=" + siwcPkceChallenge(first.verifier)))
        assertTrue(first.authorizeUrl.contains("scope=openid+profile+email"))
        assertFalse(first.authorizeUrl.contains(first.verifier))
        assertFalse(first.authorizeUrl.contains("chatgpt.tokens.use.direct"))
    }

    @Test fun callbackIsBoundToOneLiveAttemptAndSingleUse() {
        val attempt = RegisteredMobileAttempt(client, 1_000L)
        val callback = "$redirect?state=${attempt.state}&code=synthetic"
        val result = attempt.consume(callback, 1_001L) as RegisteredMobileCallback.Code
        assertEquals("synthetic", result.code)
        assertEquals(attempt.nonce, result.nonce)
        assertEquals(attempt.verifier, result.verifier)
        assertTrue(result.tokenForm().contains("redirect_uri=https%3A%2F%2Fexample.invalid%2Fauth%2Fopenai%2Fcallback"))
        assertFalse(result.tokenForm().contains("client_secret"))
        assertNull(attempt.consume(callback, 1_002L))
        assertFalse(result.toString().contains("synthetic"))
    }

    @Test fun invalidCallbackConsumesAttemptAndNeverReplays() {
        val badUris = listOf<(String) -> String>(
            { state -> "https://other.invalid/auth/openai/callback?state=$state&code=x" },
            { state -> "$redirect?state=$state&%73tate=$state&code=x" },
            { state -> "$redirect?state=$state&code=x&error=access_denied" },
            { state -> "$redirect?state=$state&code=x#fragment" },
            { state -> "$redirect?state=$state&code=x&client_id=oaiapp_other" },
            { _ -> "$redirect?state=wrong&code=x" },
        )
        for (make in badUris) {
            val attempt = RegisteredMobileAttempt(client, 1_000L)
            assertNull(attempt.consume(make(attempt.state), 1_001L))
            assertNull(attempt.consume("$redirect?state=${attempt.state}&code=x", 1_002L))
        }
        val expired = RegisteredMobileAttempt(client, 1_000L)
        assertNull(expired.consume("$redirect?state=${expired.state}&code=x", 1_000L + 300_000L))
        val denied = RegisteredMobileAttempt(client, 1_000L)
        assertSame(RegisteredMobileCallback.Denied, denied.consume("$redirect?state=${denied.state}&error=access_denied", 1_001L))
    }

    @Test fun onlyRegisteredPublicHttpsLinksCanBeConfigured() {
        for (url in listOf("http://example.invalid/cb", "https://example.invalid/cb?x=1",
            "https://u@example.invalid/cb", "https://example.invalid:443/cb", "https://example.invalid/cb#x",
            "https://example.invalid/../cb", "https://example.invalid/%63b")) {
            assertTrue("Unexpectedly accepted: $url", runCatching { RegisteredMobileClient("oaiapp_synthetic", url) }.isFailure)
        }
        assertTrue(runCatching { RegisteredMobileClient("dynamic_agent_client", redirect) }.isFailure)
    }
}
