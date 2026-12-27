// Adapted from Harwness mobile SiwcAuthorization, ChatgptSignIn and SiwcTokens
// 469ac01aa7d0c089bf90d9f5df18b72c674c72c5. Local plan flow only.
package dev.harwbrowse.siwc

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val SiwcIssuer = "https://auth.openai.com"
internal const val SiwcResource = "https://api.openai.com/v1"
internal const val SiwcPlanScope = "chatgpt.tokens.use.direct"
private const val CallbackPath = "/auth/callback"
private const val DynamicClient = "dynamic_agent_client"
private val Random = SecureRandom()
private val IssuedClient = Regex("oaiapp_[A-Za-z0-9_-]{1,249}")

internal sealed interface SiwcCallback {
    // Keep authorization codes out of generated toString output.
    class Code(val code: String, val clientId: String) : SiwcCallback
    data object Denied : SiwcCallback
}

internal class SiwcAttempt(port: Int, hostId: String, private val returningClient: String?) {
    val state = siwcRandomValue()
    val nonce = siwcRandomValue()
    val verifier = siwcRandomValue()
    val redirectUri = "http://127.0.0.1:$port$CallbackPath"
    val authorizeUrl = "$SiwcIssuer/api/accounts/authorize?" + siwcForm(
        listOfNotNull(
            "client_id" to (returningClient ?: DynamicClient),
            ("agent_name_hint" to "HarwBrowse").takeIf { returningClient == null },
            "ext_agent_host_id" to hostId,
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to "openid profile email offline_access resource.invoke $SiwcPlanScope",
            "resource" to SiwcResource,
            "state" to state,
            "nonce" to nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to siwcPkceChallenge(verifier),
        ),
    )

    init {
        require(port in 1..65535 && hostId.startsWith("urn:uuid:") && hostId.length == 45)
        require(returningClient == null || isSiwcClientId(returningClient))
    }

    fun callback(target: String): SiwcCallback {
        val uri = try {
            URI(target)
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid callback URI.")
        }
        require(!uri.isAbsolute && uri.rawAuthority == null && uri.rawPath == CallbackPath && uri.rawFragment == null)
        val fields = mutableMapOf<String, String>()
        for (field in requireNotNull(uri.rawQuery).split('&')) {
            val parts = field.split('=', limit = 2)
            require(parts.size == 2)
            val key = URLDecoder.decode(parts[0], "UTF-8")
            val value = URLDecoder.decode(parts[1], "UTF-8")
            require(fields.put(key, value) == null)
        }
        require(siwcEqual(state, fields["state"]))
        if ("error" in fields) {
            require("code" !in fields)
            return SiwcCallback.Denied
        }
        val issued = fields["client_id"]
        if (returningClient != null && issued != null) require(siwcEqual(returningClient, issued))
        val client = requireNotNull(returningClient ?: issued)
        val code = requireNotNull(fields["code"])
        require(isSiwcClientId(client) && code.length in 1..4096 && code.all { it in '!'..'~' })
        return SiwcCallback.Code(code, client)
    }
}

internal fun isSiwcClientId(value: String): Boolean = value != DynamicClient && IssuedClient.matches(value)

internal fun siwcPkceChallenge(verifier: String): String =
    siwcBase64(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))

internal fun siwcEqual(expected: String, actual: String?): Boolean =
    actual != null && MessageDigest.isEqual(expected.encodeToByteArray(), actual.encodeToByteArray())

internal fun siwcForm(values: List<Pair<String, String>>): String =
    values.joinToString("&") { (key, value) -> "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}" }

private fun siwcRandomValue(): String = siwcBase64(ByteArray(32).also(Random::nextBytes))

internal fun siwcBase64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

internal enum class SiwcStage { Starting, ListenerReady, BrowserOpened, CallbackReceived, CodeExchanged, TokenEnvelopeVerified, SigningKeysLoaded, AccessTokenVerified, IdentityVerified, Stored }
internal enum class SiwcFailureKind { CallbackTimeout, ListenerUnavailable, Denied, InvalidResponse }
internal class SiwcFailure(val kind: SiwcFailureKind = SiwcFailureKind.InvalidResponse) : Exception()
internal fun hasPlan(scope: String) = scope.split(' ').containsAll(
    listOf("openid", "offline_access", "resource.invoke", SiwcPlanScope)
)

// Android's default JSONObject(String) is lenient and silently accepts duplicate keys.
internal fun strictObject(text: String): JSONObject = JsonReader(text.reader()).use { reader ->
    fun value(depth: Int): Any {
        require(depth <= 32)
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    require(!has(key))
                    put(key, value(depth + 1))
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                reader.beginArray()
                while (reader.hasNext()) put(value(depth + 1))
                reader.endArray()
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString().let { it.toLongOrNull() ?: it.toDouble() }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
            else -> throw SiwcFailure()
        }
    }
    val result = value(0) as JSONObject
    require(reader.peek() == JsonToken.END_DOCUMENT)
    result
}

private fun JSONObject.string(key: String) = opt(key) as? String
private fun JSONObject.integer(key: String) = opt(key) as? Long
private fun JSONObject.token(key: String) = requireNotNull(string(key)).also { token ->
    require(token.length in 1..24576 && token.all { it in '!'..'~' })
}

internal fun verifySiwcJwt(token: String, jwks: JSONObject, audience: String, now: Long, client: String = audience): JSONObject {
    val jwt = token.split('.')
    require(jwt.size == 3 && jwt.all { it.isNotEmpty() })
    val decoder = Base64.getUrlDecoder()
    val header = strictObject(decoder.decode(jwt[0]).decodeToString(throwOnInvalidSequence = true))
    val kid = requireNotNull(header.string("kid"))
    require(header.string("alg") == "RS256" && !header.has("crit"))
    val key = jwks.getJSONArray("keys").let { keys -> (0 until keys.length()).map(keys::getJSONObject) }
        .single { it.string("kid") == kid }
    require(key.string("kty") == "RSA" && (!key.has("alg") || key.string("alg") == "RS256") &&
        (!key.has("use") || key.string("use") == "sig"))
    val modulus = BigInteger(1, decoder.decode(requireNotNull(key.string("n"))))
    val exponent = BigInteger(1, decoder.decode(requireNotNull(key.string("e"))))
    require(modulus.bitLength() in 2048..8192 && exponent.bitLength() in 2..32)
    val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
    val verifier = Signature.getInstance("SHA256withRSA").apply {
        initVerify(publicKey)
        update("${jwt[0]}.${jwt[1]}".encodeToByteArray())
    }
    require(verifier.verify(decoder.decode(jwt[2])))

    val claims = strictObject(decoder.decode(jwt[1]).decodeToString(throwOnInvalidSequence = true))
    require(claims.string("iss") == SiwcIssuer)
    when (val aud = claims.get("aud")) {
        is String -> require(aud == audience)
        is JSONArray -> {
            require((0 until aud.length()).any { aud.get(it) == audience })
            if (aud.length() > 1) require(claims.string("azp") == client)
        }
        else -> throw SiwcFailure()
    }
    if (claims.has("azp")) require(claims.string("azp") == client)
    require(requireNotNull(claims.integer("exp")) > now)
    if (claims.has("iat")) require(requireNotNull(claims.integer("iat")) <= now + 60)
    if (claims.has("nbf")) require(requireNotNull(claims.integer("nbf")) <= now)
    return claims
}

internal class Credentials(
    val client: String, val subject: String, val accessSubject: String, val access: String, val refresh: String,
    val identity: String, val scope: String, val expiry: Long, val earliest: Long
) {
    fun encode() = listOf(client, subject, accessSubject, access, refresh, identity, scope, expiry.toString(), earliest.toString())

    companion object {
        fun decode(v: List<String>): Credentials {
            require(v.size == 9 && isSiwcClientId(v[0]) && hasPlan(v[6]))
            require(v.take(7).all { it.isNotBlank() && it.length <= 24576 })
            return Credentials(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7].toLong(), v[8].toLong())
        }
    }
}

private fun exchange(client: String, form: List<Pair<String, String>>, subject: String?,
                     nonce: String?, previous: Credentials? = null, onStage: (SiwcStage) -> Unit = {}): Credentials {
    val response = openAiJson("/api/accounts/oauth/token",
        siwcForm(form + listOf("client_id" to client, "resource" to SiwcResource)).encodeToByteArray())
    // Clock for lifetime starts when the response arrives, not before a
    // remote token exchange that can take seconds and issue a later nbf/iat.
    val receivedAt = Instant.now().epochSecond
    onStage(SiwcStage.CodeExchanged)
    require(response.string("token_type").equals("Bearer", ignoreCase = true))
    val scope = if (response.has("scope")) requireNotNull(response.string("scope")) else requireNotNull(previous).scope
    if (!hasPlan(scope)) throw SiwcFailure(SiwcFailureKind.Denied)
    val lifetime = requireNotNull(response.integer("expires_in"))
    require(lifetime in 1..86400)
    onStage(SiwcStage.TokenEnvelopeVerified)
    val keys = openAiJson("/.well-known/jwks.json")
    onStage(SiwcStage.SigningKeysLoaded)
    val access = response.token("access_token")
    val refresh = response.token("refresh_token")
    val claims = verifySiwcJwt(access, keys, SiwcResource, Instant.now().epochSecond, client)
    require(claims.string("client_id") == client && hasPlan(requireNotNull(claims.string("scope"))))
    // Resource and OIDC subjects may be pairwise. Pin each in its own namespace.
    val accessSubject = requireNotNull(claims.string("sub"))
    require(accessSubject.isNotBlank() && accessSubject.length <= 1024 && accessSubject.none(Char::isISOControl))
    if (previous != null) require(siwcEqual(previous.accessSubject, accessSubject))
    onStage(SiwcStage.AccessTokenVerified)
    val idToken = if (nonce != null) response.token("id_token") else requireNotNull(previous).identity
    val verified = if (nonce != null) {
        val id = verifySiwcJwt(idToken, keys, client, Instant.now().epochSecond)
        require(siwcEqual(nonce, id.string("nonce")))
        requireNotNull(id.string("sub")).also {
            require(it.isNotBlank() && it.length <= 1024 && it.none(Char::isISOControl))
            if (subject != null) require(siwcEqual(subject, it))
        }
    } else requireNotNull(subject)
    val earliest = when (val date = response.opt("earliest_refresh_at")) {
        null, JSONObject.NULL -> 0L
        is Long -> date
        is String -> date.toLongOrNull() ?: Instant.parse(date).epochSecond
        else -> throw SiwcFailure()
    }
    val expiry = minOf(receivedAt + lifetime, requireNotNull(claims.integer("exp")))
    require(expiry > Instant.now().epochSecond)
    onStage(SiwcStage.IdentityVerified)
    return Credentials(client, verified, accessSubject, access, refresh, idToken, scope, expiry, earliest)
}

internal fun renew(record: Credentials): Credentials {
    require(Instant.now().epochSecond >= record.earliest)
    return exchange(record.client, listOf("grant_type" to "refresh_token",
        "refresh_token" to record.refresh), record.subject, null, record)
}

internal fun revoke(record: Credentials) {
    val discovery = openAiJson("/.well-known/openid-configuration")
    require(discovery.string("issuer") == SiwcIssuer)
    val path = "/api/accounts/oauth/revoke"
    require(discovery.string("revocation_endpoint") == SiwcIssuer + path)
    openAiJson(path, siwcForm(listOf("token" to record.refresh, "token_type_hint" to "refresh_token",
        "client_id" to record.client)).encodeToByteArray(), emptyReply = true)
}

internal suspend fun signInWithChatgpt(
    hostId: String, returningClient: String?, expectedSubject: String?,
    openBrowser: (String) -> Unit, onStage: (SiwcStage) -> Unit, onRejected: () -> Unit, beforeTokenExchange: (String) -> Unit
): Credentials = withContext(Dispatchers.IO) {
    val (attempt, callback) = openLoopbackListener().use { server ->
        val attempt = SiwcAttempt(server.localPort, hostId, returningClient)
        onStage(SiwcStage.ListenerReady)
        withContext(Dispatchers.Main.immediate) { openBrowser(attempt.authorizeUrl) }
        onStage(SiwcStage.BrowserOpened)
        attempt to awaitLoopbackCallback(server, attempt, onRejected = onRejected)
    }
    if (callback !is SiwcCallback.Code) throw SiwcFailure(SiwcFailureKind.Denied)
    onStage(SiwcStage.CallbackReceived)
    beforeTokenExchange(callback.clientId)
    currentCoroutineContext().ensureActive()
    exchange(callback.clientId, listOf("grant_type" to "authorization_code", "code" to callback.code,
        "code_verifier" to attempt.verifier, "redirect_uri" to attempt.redirectUri), expectedSubject, attempt.nonce, onStage = onStage)
}

internal fun openLoopbackListener(): ServerSocket {
    val server = ServerSocket()
    try {
        server.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 4)
        server.soTimeout = 350
        return server
    } catch (_: Exception) {
        runCatching { server.close() }
        throw SiwcFailure(SiwcFailureKind.ListenerUnavailable)
    }
}

internal suspend fun awaitLoopbackCallback(
    server: ServerSocket,
    attempt: SiwcAttempt,
    timeoutMillis: Long = TimeUnit.MINUTES.toMillis(5),
    onRejected: () -> Unit = {},
): SiwcCallback {
    require(timeoutMillis in 1..TimeUnit.MINUTES.toMillis(5))
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() < deadline) {
        currentCoroutineContext().ensureActive()
        val socket = try {
            server.accept()
        } catch (_: SocketTimeoutException) {
            continue
        }
        socket.use {
            val callback = try {
                readChatgptCallback(socket, attempt, server.localPort, deadline)
            } catch (_: Exception) {
                null
            }
            val message = when (callback) {
                is SiwcCallback.Code -> "Return to HarwBrowse to finish linking your ChatGPT account."
                SiwcCallback.Denied -> "Sign-in was canceled. You can return to HarwBrowse."
                null -> "This request could not complete HarwBrowse sign-in."
            }
            runCatching { writeCallbackReply(socket, callback != null, message) }
            if (callback != null) return callback
            onRejected()
        }
    }
    throw SiwcFailure(SiwcFailureKind.CallbackTimeout)
}

private fun readChatgptCallback(socket: Socket, attempt: SiwcAttempt, port: Int, deadline: Long): SiwcCallback {
    socket.soTimeout = 1_500
    val requestDeadline = minOf(deadline, System.nanoTime() + TimeUnit.SECONDS.toNanos(3))
    val input = socket.getInputStream().buffered()
    val request = asciiLine(input, requestDeadline).split(' ')
    require(request.size == 3 && request[0] == "GET" && request[2] == "HTTP/1.1")
    var host: String? = null
    var headerBytes = 0
    while (true) {
        val header = asciiLine(input, requestDeadline)
        if (header.isEmpty()) break
        headerBytes += header.length
        require(headerBytes <= 16_384)
        if (header.substringBefore(':').equals("Host", ignoreCase = true)) {
            require(host == null)
            host = header.substringAfter(':').trim()
        }
    }
    require(host == "127.0.0.1:$port")
    return attempt.callback(request[1])
}

private fun asciiLine(input: InputStream, deadline: Long): String {
    val bytes = ByteArrayOutputStream()
    while (bytes.size() < 8192 && System.nanoTime() < deadline) {
        val next = input.read()
        if (next == '\r'.code) {
            require(input.read() == '\n'.code)
            return bytes.toString(Charsets.US_ASCII.name())
        }
        require(next in 32..126 || next == '\t'.code)
        bytes.write(next)
    }
    throw IllegalArgumentException("Local HTTP line too long.")
}

private fun writeCallbackReply(socket: Socket, accepted: Boolean, message: String) {
    val body = "<!doctype html><meta charset=utf-8><title>HarwBrowse</title><p>$message</p>".encodeToByteArray()
    val status = if (accepted) "200 OK" else "400 Bad Request"
    val headers = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
        "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'\r\n" +
        "Connection: close\r\nContent-Length: ${body.size}\r\n\r\n"
    socket.getOutputStream().apply {
        write(headers.encodeToByteArray())
        write(body)
        flush()
    }
}

private fun openAiJson(
    path: String,
    form: ByteArray? = null,
    emptyReply: Boolean = false,
): JSONObject {
    val connection = URI.create("$SiwcIssuer$path").toURL().openConnection(Proxy.NO_PROXY) as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        require(java.net.CookieHandler.getDefault() == null)
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "application/json")
        if (form != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setFixedLengthStreamingMode(form.size)
            connection.outputStream.use { it.write(form) }
        }
        if (connection.responseCode != 200) {
            throw SiwcFailure()
        }
        if (emptyReply) return JSONObject()
        val bytes = connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (out.size() + count > 256 * 1024) throw SiwcFailure()
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        return try {
            strictObject(bytes.decodeToString(throwOnInvalidSequence = true))
        } finally {
            bytes.fill(0)
        }
    } finally {
        form?.fill(0)
        connection.disconnect()
    }
}
