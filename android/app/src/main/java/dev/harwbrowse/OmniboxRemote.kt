package dev.harwbrowse

import java.io.ByteArrayOutputStream
import java.net.CookieHandler
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray

// Manual, one-shot lookup only. Never pass a browser URL, cookies, tab title or session.
internal object OmniboxRemote {
    private const val MAX_BYTES = 16 * 1024

    suspend fun fetch(
        text: String, sources: OmniSources, prefs: OmniPreferences, edited: Boolean,
        composing: Boolean
    ): List<String> = withContext(Dispatchers.IO) {
        if (!Omnibox.canRequest(text, sources, prefs.engine, prefs.remote, edited, composing))
            return@withContext emptyList()
        ensureActive()
        val out = try {
            if (CookieHandler.getDefault() != null) return@withContext emptyList()
            val url = URL("https://duckduckgo.com/ac/?type=list&q=" + URLEncoder.encode(text, "UTF-8"))
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 2400
                connection.readTimeout = 2400
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Cache-Control", "no-store")
                connection.setRequestProperty("User-Agent", "HarwBrowse")
                ensureActive()
                if (connection.responseCode != 200 || connection.contentLengthLong > MAX_BYTES)
                    return@withContext emptyList()
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                val deadline = System.nanoTime() + 3_000_000_000L
                connection.inputStream.use { stream ->
                    while (true) {
                        ensureActive()
                        if (System.nanoTime() - deadline >= 0) return@withContext emptyList()
                        val size = stream.read(buffer)
                        if (size < 0) break
                        if (bytes.size() + size > MAX_BYTES) return@withContext emptyList()
                        bytes.write(buffer, 0, size)
                    }
                }
                decode(bytes.toString("UTF-8"), text)
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            // No logging of query strings or provider response bodies.
            ensureActive()
            emptyList()
        }
        ensureActive()
        out
    }

    internal fun decode(data: String, query: String): List<String> {
        if (data.length > MAX_BYTES) return emptyList()
        val envelope = JSONArray(data)
        if (envelope.opt(0) != query) return emptyList()
        val list = envelope.optJSONArray(1) ?: return emptyList()
        return (0 until minOf(12, list.length())).mapNotNull { list.opt(it) as? String }
            .filter { it.startsWith(query, true) && !it.equals(query, true) && Omnibox.onlinePhrase(it) }
            .distinctBy { it.lowercase() }.take(4)
    }
}
