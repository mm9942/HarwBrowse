package dev.harwbrowse

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.harwbrowse.siwc.strictObject
import kotlinx.coroutines.*
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Explicit model discovery for the user's direct API project. This is not a
 * ChatGPT plan or Harw account; no page content, model call, or automatic fallback.
 */
internal object DirectModelCatalog {
    private const val MAX_RESPONSE = 262144
    private const val MAX_ENTRIES = 2048

    fun parse(raw: String, key: String): List<String> {
        require(ArticleApproval.validKey(key) && raw.length in 1 until MAX_RESPONSE)
        val root = strictObject(raw)
        require(root.opt("object") == "list")
        val data = root.getJSONArray("data")
        require(data.length() <= MAX_ENTRIES)
        val result = linkedSetOf<String>()
        for (i in 0 until data.length()) {
            val id = data.getJSONObject(i).opt("id") as? String
                ?: error("Invalid model catalog")
            if (ArticleApproval.validModel(id) && !id.contains(key)) result.add(id)
        }
        // IDs are only suggestions. A listing does not prove that a model
        // supports the Responses endpoint or that an alias returns the same ID.
        return result.take(256)
    }

    fun current(requestKey: String, liveKey: String, active: Boolean): Boolean =
        active && ArticleApproval.validKey(liveKey) && requestKey == liveKey

    fun fetch(key: String, transport: (String) -> String = ::get): List<String> {
        require(ArticleApproval.validKey(key))
        return parse(transport(key), key)
    }

    private fun get(key: String): String {
        val conn = URL("https://api.openai.com/v1/models").openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Accept", "application/json")
            check(conn.responseCode == 200)
            return java.io.InputStreamReader(conn.inputStream, Charsets.UTF_8.newDecoder()).buffered().use {
                val buffer = CharArray(MAX_RESPONSE)
                var n = 0
                while (n < buffer.size) {
                    val count = it.read(buffer, n, buffer.size - n)
                    if (count < 0) return@use String(buffer, 0, n)
                    n += count
                }
                error("Model catalog limit")
            }
        } finally {
            conn.disconnect()
        }
    }
}

@Composable
internal fun DirectModelCatalogControls(defaults: DirectDefaults) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var catalogKey by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var limit by remember { mutableIntStateOf(8) }
    var active by remember { mutableStateOf(true) }
    var catalogRevision by remember { mutableStateOf(Any()) }
    DisposableEffect(Unit) {
        onDispose {
            active = false
            catalogRevision = Any()
            job?.cancel()
            models = emptyList()
            catalogKey = ""
        }
    }
    LaunchedEffect(defaults.pageKey) {
        catalogRevision = Any()
        job?.cancel()
        busy = false
        models = emptyList()
        catalogKey = ""
        notice = ""
        filter = ""
        limit = 8
    }
    OutlinedButton({
        if (!busy && active && !defaults.linkChat) {
            val key = defaults.pageKey
            if (ArticleApproval.validKey(key)) {
                val revision = Any()
                catalogRevision = revision
                models = emptyList()
                catalogKey = ""
                notice = ""
                busy = true
                job = scope.launch {
                    try {
                        val discovered = withContext(Dispatchers.IO) { DirectModelCatalog.fetch(key) }
                        if (catalogRevision === revision && !defaults.linkChat &&
                            DirectModelCatalog.current(key, defaults.pageKey, active)) {
                            catalogKey = key
                            models = discovered
                            notice = if (discovered.isEmpty()) "Keine Modell-IDs erhalten."
                                else "Modell-IDs dieses API-Projekts geladen. Nicht jedes Modell unterstützt Seitenübersetzung."
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (catalogRevision === revision && DirectModelCatalog.current(key, defaults.pageKey, active))
                            notice = "Modellliste nicht verfügbar. API-Zugang prüfen oder Modell-ID direkt eingeben."
                    } finally {
                        if (catalogRevision === revision) busy = false
                    }
                }
            }
        }
    }, enabled = !busy && ArticleApproval.validKey(defaults.pageKey) && !defaults.linkChat,
        modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Modelle werden geladen …" else "API-Modelle laden") }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
    if (models.isNotEmpty() && DirectModelCatalog.current(catalogKey, defaults.pageKey, active)) {
        OutlinedTextField(filter, { filter = it.take(128); limit = 8 },
            modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Modell-ID suchen") })
        val found = models.filter { it.contains(filter.trim(), ignoreCase = true) }
        found.take(limit).forEach { id ->
            TextButton(
                onClick = {
                    if (DirectModelCatalog.current(catalogKey, defaults.pageKey, active) &&
                        !busy && id in models && !defaults.linkChat && ArticleApproval.validModel(id)) defaults.own = id
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (defaults.own == id) "✓ $id" else id) }
        }
        if (found.size > limit) TextButton({ limit += 8 }) { Text("Weitere Modelle") }
    }
    Text("Die Modellliste sendet keinen Seitentext. Wähle eine genaue Modell-ID und gib die Übersetzung auf der Seite separat frei.",
        style = MaterialTheme.typography.bodySmall)
}
