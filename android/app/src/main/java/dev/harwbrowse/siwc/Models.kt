package dev.harwbrowse.siwc

import dev.harwbrowse.ArticleApproval
import dev.harwbrowse.translation.WorldPolicy
import java.io.ByteArrayOutputStream
import java.net.CookieHandler
import java.net.Proxy
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal class PlanUnauthorized : Exception()
internal data class PlanModel(val slug: String, val displayName: String)

// Only GET /models. Accepts no prompt, webpage, URL or model selection.
internal fun catalog(account: Credentials): List<PlanModel> {
    check(CookieHandler.getDefault() == null)
    val conn = URI.create("$SiwcResource/models").toURL().openConnection(Proxy.NO_PROXY) as HttpsURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 12_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("Authorization", "Bearer " + account.access)
        val code = conn.responseCode
        if (code == 401 || code == 403) throw PlanUnauthorized()
        check(code == 200)
        return conn.inputStream.use { input ->
            val bytes = ByteArrayOutputStream()
            val block = ByteArray(8192)
            val deadline = System.nanoTime() + 30_000_000_000L
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                check(System.nanoTime() < deadline && bytes.size() + n <= 1024 * 1024)
                bytes.write(block, 0, n)
            }
            visibleModels(bytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
        }
    } finally {
        conn.disconnect()
    }
}

internal fun visibleModels(json: String): List<PlanModel> {
    val models = strictObject(json).getJSONArray("models")
    require(models.length() <= 1024)
    val listed = (0 until models.length()).mapNotNull { i ->
        val model = models.getJSONObject(i)
        if (model.opt("visibility") != "list") return@mapNotNull null
        val id = model.get("slug") as String
        val name = model.get("display_name") as String
        require(ArticleApproval.validModel(id) && name.length in 1..128 && WorldPolicy.literal(name))
        PlanModel(id, name)
    }
    require(listed.map { it.slug }.distinct().size == listed.size)
    return listed.take(200)
}
