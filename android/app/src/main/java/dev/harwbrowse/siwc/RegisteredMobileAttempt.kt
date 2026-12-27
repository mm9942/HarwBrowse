package dev.harwbrowse.siwc

import java.net.URI
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/** A deployment-provisioned public client and exact HTTPS App Link.
 * This validates shape, not whether OpenAI or Android has approved the registration.
 * No default client or callback is supplied; this is not a plan-use grant.
 */
internal class RegisteredMobileClient(val id: String, val redirect: String) {
    internal val uri = URI(redirect)
    init {
        require(isSiwcClientId(id) && redirect.length <= 2048)
        require(uri.scheme == "https" && uri.host != null && uri.rawAuthority == uri.host &&
            uri.host == uri.host.lowercase(java.util.Locale.ROOT) && uri.port == -1 &&
            uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null &&
            uri.rawPath.matches(Regex("/[A-Za-z0-9._~/-]{1,1024}")) &&
            uri.normalize() == uri && !uri.rawPath.contains("//") &&
            uri.rawPath.split('/').none { it == "." || it == ".." })
    }
}

internal sealed interface RegisteredMobileCallback {
    // Do not generate a data-class toString containing the authorization code or verifier.
    class Code internal constructor(
        val code: String,
        val client: RegisteredMobileClient,
        val verifier: String,
        val nonce: String,
    ) : RegisteredMobileCallback {
        // Identity-only token exchange using the registered public client (no secret).
        fun tokenForm(): String = siwcForm(listOf(
            "grant_type" to "authorization_code", "client_id" to client.id,
            "code" to code, "redirect_uri" to client.redirect, "code_verifier" to verifier,
        ))
    }
    data object Denied : RegisteredMobileCallback
}

/** An in-memory OAuth transaction tied to the exact registered Android App Link.
 * The future Activity adapter must validate Android's domain association before
 * launching, keep this object only in the initiating session, and verify ID-token
 * issuer/signature/audience/nonce before creating an identity session. No plan scopes.
 */
internal class RegisteredMobileAttempt(private val client: RegisteredMobileClient, private val started: Long) {
    private val consumed = AtomicBoolean(false)
    val state = fresh()
    val nonce = fresh()
    val verifier = fresh()
    val authorizeUrl = "$SiwcIssuer/api/accounts/authorize?" + siwcForm(listOf(
        "client_id" to client.id, "redirect_uri" to client.redirect,
        "response_type" to "code", "scope" to "openid profile email",
        "state" to state, "nonce" to nonce, "code_challenge_method" to "S256",
        "code_challenge" to siwcPkceChallenge(verifier),
    ))

    init { require(started >= 0) }

    fun consume(callback: String, now: Long): RegisteredMobileCallback? {
        // Close before parsing, including errors, so a failed callback cannot be retried.
        if (!consumed.compareAndSet(false, true) || now < started || now - started >= 300_000L ||
            callback.length > 8192) return null
        return runCatching {
            val uri = URI(callback)
            require(uri.scheme == client.uri.scheme && uri.rawAuthority == client.uri.rawAuthority &&
                uri.rawPath == client.uri.rawPath && uri.rawFragment == null)
            val fields = mutableMapOf<String, String>()
            for (field in requireNotNull(uri.rawQuery).split('&')) {
                val parts = field.split('=', limit = 2)
                require(parts.size == 2)
                val key = URLDecoder.decode(parts[0], "UTF-8")
                val value = URLDecoder.decode(parts[1], "UTF-8")
                require(fields.put(key, value) == null)
            }
            require(siwcEqual(state, fields["state"]))
            fields["client_id"]?.let { require(siwcEqual(client.id, it)) }
            fields["iss"]?.let { require(siwcEqual(SiwcIssuer, it)) }
            if ("error" in fields) {
                require("code" !in fields && !fields["error"].isNullOrBlank())
                RegisteredMobileCallback.Denied
            } else {
                val code = requireNotNull(fields["code"])
                require(code.length in 1..4096 && code.all { it in '!'..'~' })
                RegisteredMobileCallback.Code(code, client, verifier, nonce)
            }
        }.getOrNull()
    }

    private companion object {
        val random = SecureRandom()
        fun fresh(): String = siwcBase64(ByteArray(32).also(random::nextBytes))
    }
}
