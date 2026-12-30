package dev.harwbrowse

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

internal enum class OmniEngine(val label: String, private val prefix: String) {
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q="),
    Google("Google", "https://www.google.com/search?q="),
    Bing("Bing", "https://www.bing.com/search?q="),
    Ecosia("Ecosia", "https://www.ecosia.org/search?q=");

    fun search(query: String) = prefix + URLEncoder.encode(query, "UTF-8")
}

internal enum class OmniScope { Normal, Private }

internal data class OmniTab(
    val id: String, val origin: String, val title: String, val selected: Long, val scope: OmniScope,
    val surface: EngineSlot? = null
)

internal data class OmniSources(
    val scope: OmniScope,
    val currentId: String,
    val tabs: List<OmniTab>,
    val favorites: List<String>,
    val history: List<String>,
    val recording: Boolean
)

internal sealed interface OmniChoice {
    data class Search(val query: String, val engine: OmniEngine) : OmniChoice
    data class Open(val url: String) : OmniChoice
    data class Switch(val id: String, val origin: String, val surface: EngineSlot? = null) : OmniChoice
}

internal enum class OmniKind { Address, Search, Tab, Favorite, History, Online }

internal data class OmniRow(
    val kind: OmniKind, val choice: OmniChoice, val text: String, val detail: String,
    val completion: String? = null, val explicitOnly: Boolean = false
)

// No saved query, independent index or disk access. Rebuild only from the caller's live snapshot.
internal object Omnibox {
    private val secret = Regex(
        """(?i)(?:^|[^a-z])(?:pass(?:word|wort|code)?|bearer|token|secret|geheim|api ?key|otp|pin|tan|kennwort|private key|recovery|seed|auth|code)(?:$|[^a-z])"""
    )
    private val explicitHost = Regex("""(?i)(?:localhost|[^/]*[.:\[\]/].*|[^?#]+[?#].+)""")
    private val scheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")
    private val hostPort = Regex("""(?i)^(?:localhost|[A-Za-z0-9.-]+\.[A-Za-z0-9-]+):[0-9]{1,5}(?:[/?#].*)?$""")

    private fun blockedChar(c: Char) = c.isISOControl() || c in '\u202a'..'\u202e' ||
        c in '\u2066'..'\u2069' || c in "\u200b\u200e\u200f\ufeff\\"

    private fun address(q: String): String? {
        if (q.any { it.isWhitespace() } || q.startsWith("//")) return null
        val explicit = q.startsWith("https://", true)
        if (!explicit && scheme.containsMatchIn(q) && !hostPort.matches(q)) return null
        val url = if (explicit) q else "https://$q"
        if (directOrigin(url) == null || URI(url).rawAuthority.orEmpty().endsWith(':')) return null
        return url
    }

    private val spaces = Regex("""[\s\p{Z}]+""")
    private val number = Regex("""[0-9]+""")
    private val secretNumber = Regex("""[0-9][0-9 -]{4,}[0-9]""")

    private fun searchAllowed(q: String): Boolean {
        if (q.length > 512 || secretNumber.matches(q) || q.any { it in "@\\=" }) return false
        if (q.contains("://") || scheme.containsMatchIn(q) || q.startsWith("//")) return false
        if (q.any(Char::isWhitespace) && q.split(spaces).any { part ->
                '/' in part || part.dropLast(1).any { it == '?' || it == '#' }
            }) return false
        if (q.split(' ').any { it.length >= 24 && it.any(Char::isDigit) && it.any(Char::isLetter) }) return false
        return true
    }

    private fun searchRow(text: String, engine: OmniEngine, online: Boolean = false) =
        OmniRow(if (online) OmniKind.Online else OmniKind.Search, OmniChoice.Search(text, engine),
            text, if (online) "Vorschlag · " + engine.label else "Suchen mit " + engine.label,
            if (online) text else null, explicitOnly = !online && (secret.containsMatchIn(text) || number.matches(text)))

    fun rows(
        input: String, sources: OmniSources, engine: OmniEngine, suggestions: List<String> = emptyList()
    ): List<OmniRow> {
        val q = input.trim()
        if (input.length > 8192 || input.any(::blockedChar)) return emptyList()
        val needle = q.lowercase(Locale.ROOT).removePrefix("https://")
        val target = if (q.isEmpty() || number.matches(q) ||
            (q.last() in "?#" && q.dropLast(1).none { it in ".:/?#" })) null else address(q)
        val looksLikeAddress = q.isNotEmpty() && (q.startsWith("https://", true) ||
            (!q.any(Char::isWhitespace) && explicitHost.matches(q)) ||
            scheme.containsMatchIn(q) || "://" in q || '@' in q)
        // Never reinterpret a refused destination as a provider query.
        if (looksLikeAddress && target == null) return emptyList()
        val canSearch = q.isNotEmpty() && searchAllowed(q) &&
            (!looksLikeAddress || ('.' in q && q.none { it in "/:#?%" }))
        val visit = target?.let { OmniRow(OmniKind.Address, OmniChoice.Open(it), q, "Adresse öffnen") }
        val search = if (canSearch) searchRow(q, engine) else null
        if (q.isNotEmpty() && !looksLikeAddress && search == null) return emptyList()

        // Each origin keeps its strongest matching source. Active tabs carry IDs, never full URLs.
        val ranked = linkedMapOf<String, Pair<Int, OmniRow>>()
        val liveOrigins = mutableSetOf<String>()
        fun candidate(origin: String, kind: OmniKind, weight: Int, tab: OmniTab? = null) {
            if (origin.length > 512) return
            val host = origin.removePrefix("https://")
            val title = tab?.title.orEmpty().filterNot(::blockedChar).take(80)
            val match = when {
                needle.isEmpty() -> 0
                host == needle -> 6000
                host.startsWith(needle) -> 5000
                host.removePrefix("www.").startsWith(needle) -> 4000
                host.contains(needle) -> 3000
                title.startsWith(q, true) -> 2000
                title.contains(q, true) -> 1000
                else -> return
            }
            if (origin != directOrigin(origin)) return
            val score = match + weight
            // A favorite and history can share a destination. Two engines at
            // that same site are independent switch targets, including siblings.
            if (tab == null && origin in liveOrigins) return
            val identity = if (tab == null) origin else "tab/" + tab.id
            if ((ranked[identity]?.first ?: -1) >= score) return
            if (tab != null) liveOrigins.add(origin)
            val row = when {
                tab != null -> OmniRow(kind, OmniChoice.Switch(tab.id, origin, tab.surface), host,
                    if (title.isBlank()) "Zum Tab wechseln" else "Zum Tab wechseln · $title", origin)
                else -> OmniRow(kind, OmniChoice.Open(origin), host,
                    if (kind == OmniKind.Favorite) "Favorit" else "Verlauf", origin)
            }
            ranked[identity] = score to row
        }
        sources.tabs.filter { it.scope == sources.scope && it.id != sources.currentId }
            .sortedByDescending { it.selected }.take(8).forEachIndexed { index, tab ->
                candidate(tab.origin, OmniKind.Tab, 800 - index, tab)
            }
        if (sources.scope == OmniScope.Normal) {
            sources.favorites.take(256).forEachIndexed { i, origin ->
                candidate(origin, OmniKind.Favorite, 550 - i)
            }
            if (sources.recording) sources.history.take(256).forEachIndexed { i, origin ->
                candidate(origin, OmniKind.History, 256 - i)
            }
        }
        val siblings = ranked.values.map { it.second }.filter { it.kind == OmniKind.Tab }
            .groupingBy { it.completion }.eachCount()
        val number = mutableMapOf<String, Int>()
        val locals = ranked.values.sortedByDescending { it.first }.map { (_, row) ->
            val destination = row.completion
            if (row.kind != OmniKind.Tab || destination == null || (siblings[destination] ?: 0) <= 1) row
            else {
                val i = (number[destination] ?: 0) + 1
                number[destination] = i
                row.copy(detail = "Tab " + i + " · " + row.detail.removePrefix("Zum Tab wechseln · "))
            }
        }
        val firstOrigin = target?.let(::directOrigin)
        val knownHost = firstOrigin != null && (ranked.containsKey(firstOrigin) ||
            sources.tabs.any { it.scope == sources.scope && it.origin == firstOrigin })
        val openFirst = looksLikeAddress || knownHost
        val primary = if (openFirst) visit else search
        val secondary = if (openFirst) search else visit?.takeUnless { search?.explicitOnly == true }
        val seen = mutableSetOf<OmniChoice>()
        val rows = mutableListOf<OmniRow>()
        fun add(row: OmniRow?) {
            if (row != null && seen.add(row.choice)) rows.add(row)
        }
        add(primary)
        val exactRoot = target != null && URI(target).let {
            it.rawPath.orEmpty() in listOf("", "/") && it.rawQuery == null && it.rawFragment == null
        }
        locals.filterNot { it.kind != OmniKind.Tab && exactRoot && it.completion == firstOrigin }
            .take(8).forEach(::add)
        add(secondary)
        if (sources.scope == OmniScope.Normal && search != null && engine == OmniEngine.DuckDuckGo &&
            !looksLikeAddress && onlinePhrase(q) && !localMatch(q, sources)) {
            suggestions.take(4).filter { onlinePhrase(it) && it.startsWith(q, true) && !it.equals(q, true) }
                .distinctBy { it.lowercase(Locale.ROOT) }.forEach { add(searchRow(it, engine, true)) }
        }
        return rows
    }

    private val phrase = Regex("""\p{L}{1,18}(?: \p{L}{1,18}){0,6}""")
    fun onlinePhrase(text: String): Boolean = text.length in 3..64 && phrase.matches(text) &&
        !secret.containsMatchIn(text) && !text.equals("localhost", true)

    // Check the snapshot before deduplication, including the current tab and exact single-label hosts.
    private fun localMatch(text: String, sources: OmniSources): Boolean {
        fun matches(origin: String) = origin.removePrefix("https://").contains(text, ignoreCase = true)
        return sources.tabs.any { it.scope == sources.scope &&
            (matches(it.origin) || it.title.contains(text, ignoreCase = true)) } ||
            sources.favorites.any(::matches) || (sources.recording && sources.history.any(::matches))
    }

    fun canRequest(
        text: String, sources: OmniSources, engine: OmniEngine, enabled: Boolean,
        edited: Boolean, composing: Boolean
    ): Boolean = enabled && edited && !composing && sources.scope == OmniScope.Normal &&
        engine == OmniEngine.DuckDuckGo && onlinePhrase(text) && !localMatch(text, sources)

    fun defaultChoice(input: String, rows: List<OmniRow>): OmniChoice? =
        rows.firstOrNull()?.takeIf { input.isNotBlank() && !it.explicitOnly }?.choice

    // A removed selection is never silently replaced with a search on Enter.
    fun resolve(input: String, rows: List<OmniRow>, selected: OmniChoice?): OmniChoice? =
        if (selected == null) defaultChoice(input, rows) else selected.takeIf { choice ->
            rows.any { it.choice == choice }
        }

    fun move(rows: List<OmniRow>, selected: OmniChoice?, up: Boolean): OmniChoice? {
        if (rows.isEmpty()) return null
        val current = rows.indexOfFirst { it.choice == selected }
        return rows[(current + if (up) 1 else -1).coerceIn(rows.indices)].choice
    }
}
