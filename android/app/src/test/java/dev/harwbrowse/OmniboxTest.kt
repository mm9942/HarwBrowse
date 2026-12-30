package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class OmniboxTest {
    private val engine = OmniEngine.DuckDuckGo
    private val origin = "https://syosetu.com"
    private val normal = OmniScope.Normal
    private val empty = OmniSources(normal, "current", emptyList(), emptyList(), emptyList(), false)
    private val tab = OmniTab("other", origin, "小説", 2L, normal)

    @Test fun prefixOffersSearchCompletionAndLiteralHostWithoutAutoSwitching() {
        val sources = empty.copy(favorites = listOf(origin))
        val rows = Omnibox.rows("syos", sources, engine)
        assertEquals(OmniChoice.Search("syos", engine), rows.first().choice)
        assertEquals(OmniKind.Favorite, rows[1].kind)
        assertEquals(origin, rows[1].completion)
        assertEquals(OmniChoice.Open(origin), rows[1].choice)
        assertEquals(OmniChoice.Open("https://syos"), rows.last().choice)
        assertEquals(OmniChoice.Open(origin), Omnibox.rows(origin, sources, engine).single().choice)
        assertTrue(Omnibox.rows("syos", empty, engine).none { it.completion == origin })
    }

    @Test fun exactDomainStillOffersSeparateSearchAndTabSwitch() {
        val sources = empty.copy(tabs = listOf(tab), favorites = listOf(origin),
            recording = true, history = listOf(origin))
        assertEquals(listOf(OmniChoice.Open(origin), OmniChoice.Switch("other", origin),
            OmniChoice.Search("syosetu.com", engine)),
            Omnibox.rows("syosetu.com", sources, engine).map { it.choice })
        val canonical = Omnibox.rows("HTTPS://SYosetu.com:443/", sources.copy(tabs = emptyList()), engine)
        assertEquals(1, canonical.size)
        assertEquals(OmniChoice.Open("HTTPS://SYosetu.com:443/"), canonical.single().choice)
    }

    @Test fun distinctSiblingSwitchesSuppressSameOriginBookmarksAndHistory() {
        val sources = empty.copy(tabs = listOf(tab, tab.copy(id = "current", selected = 99L),
            tab.copy(id = "recent", selected = 3L)), favorites = listOf(origin), history = listOf(origin),
            recording = true)
        val rows = Omnibox.rows("小説", sources, engine)
        assertEquals(listOf(OmniChoice.Switch("recent", origin), OmniChoice.Switch("other", origin)),
            rows.filter { it.kind == OmniKind.Tab }.map { it.choice })
        val hits = Omnibox.rows("syo", sources, engine).filter { it.completion == origin }
        assertEquals(2, hits.size)
        assertTrue(hits.all { it.kind == OmniKind.Tab })
        assertEquals(2, hits.map { it.detail }.distinct().size)
        val choice = hits.first().choice
        val changed = sources.copy(tabs = listOf(tab.copy(id = "recent", origin = "https://example.org")))
        assertTrue(Omnibox.rows("syo", changed, engine).none { it.choice == choice })
    }

    @Test fun replacingDocumentWithinSameSiteRetiresTheSwitchChoice() {
        val page = EngineSlot("surface", 4, 5)
        fun rows(slot: EngineSlot) = Omnibox.rows("syo",
            empty.copy(tabs = listOf(tab.copy(surface = slot))), engine)
        val target = rows(page).single { it.kind == OmniKind.Tab }.choice
        assertTrue(rows(page.copy(revision = 6)).none { it.choice == target })
    }

    @Test fun prefixRanksAboveSubstringThenUsesSourceAndRecency() {
        val sources = empty.copy(tabs = listOf(tab.copy(origin = "https://other-syos.example")),
            favorites = listOf("https://www.syos.example"), recording = true,
            history = listOf(origin, "https://syos.example"))
        val matches = Omnibox.rows("SYOS", sources, engine).mapNotNull { it.completion }
        assertEquals(listOf(origin, "https://syos.example", "https://www.syos.example",
            "https://other-syos.example"), matches)
    }

    @Test fun sessionDeletionAndDisabledHistoryImmediatelyRemoveCompletions() {
        val history = OriginHistory()
        history.enabled = true
        history.committed(origin)
        fun choices() = Omnibox.rows("syos",
            empty.copy(history = history.entries.toList(), recording = history.enabled), engine)
        assertTrue(choices().any { it.kind == OmniKind.History })
        history.enabled = false
        assertTrue(choices().none { it.kind == OmniKind.History })
        history.enabled = true
        history.entries.forget(origin)
        assertTrue(choices().none { it.kind == OmniKind.History })
        history.committed(origin)
        history.clear()
        assertTrue(choices().none { it.kind == OmniKind.History })
    }

    @Test fun privateScopeExcludesNormalSourcesAndOnlineRepliesInBothDirections() {
        val privateTab = tab.copy(id = "private", scope = OmniScope.Private, origin = "https://syos.private")
        val sources = empty.copy(tabs = listOf(tab, privateTab), recording = true,
            favorites = listOf("https://syos.favorite"), history = listOf("https://syos.history"))
        val rows = Omnibox.rows("syos", sources.copy(scope = OmniScope.Private), engine, listOf("syos book"))
        assertEquals(listOf(privateTab.origin), rows.mapNotNull { it.completion })
        assertTrue(Omnibox.rows("syos", sources, engine).none { it.completion == privateTab.origin })
    }

    @Test fun deniedOrAmbiguousAddressesNeverFallThroughToSearch() {
        listOf("https://x.onion./", "site.onion", "http://example.org", "javascript:1",
            "javascript:alert(1)", "data:text/html,hi", "https://user:pass@example.org",
            "https://%61.example", "https://example.org:0", "example.org:65536", "user@example.org",
            "https://example.org\\path", "https://bad host", "example.org/path extra",
            "word\nsecret", "https://example.org:", "//example.org", "https://ex\u202eample.org")
            .forEach { assertTrue(it, Omnibox.rows(it, empty, engine).isEmpty()) }
    }

    @Test fun preserveTypedPathsAndEncodeSearchOnce() {
        listOf("https://[::1]:8443/Foo?a=1#Bar", "https://example.org/A%20B?flag=1&v=two")
            .forEach { assertEquals(OmniChoice.Open(it), Omnibox.rows(it, empty, engine).single().choice) }
        assertEquals(OmniChoice.Open("https://example.org:8080/News"),
            Omnibox.rows("example.org:8080/News", empty, engine).single().choice)
        val query = "Köln & C++"
        for (provider in OmniEngine.entries) {
            assertEquals(OmniChoice.Search(query, provider), Omnibox.rows(query, empty, provider).first().choice)
            assertTrue(provider.search(query).endsWith("K%C3%B6ln+%26+C%2B%2B"))
            assertTrue(allowsNavigation(false, provider.search(query)))
        }
    }

    @Test fun remoteNeedsManualConsentEligibleTextAndNoLocalMatch() {
        fun allowed(q: String = "garten", scope: OmniScope = normal, enabled: Boolean = true,
                    edited: Boolean = true, composing: Boolean = false, provider: OmniEngine = engine,
                    sources: OmniSources = empty) = Omnibox.canRequest(q, sources.copy(scope = scope), provider, enabled,
            edited, composing)
        assertFalse(OmniPreferences().remote)
        assertTrue(allowed())
        assertFalse(allowed(enabled = false))
        assertFalse(allowed(edited = false))
        assertFalse(allowed(composing = true))
        assertFalse(allowed(scope = OmniScope.Private))
        assertFalse(allowed(provider = OmniEngine.Google))
        assertFalse(allowed("syos", sources = empty.copy(tabs = listOf(tab))))
        listOf("https://example.org", "example.org", "localhost", "a@b", "OTP", "token geheim",
            "passwort", "bearer abc", "123456", "ab", "private key", "foo/bar", "a".repeat(32))
            .forEach { assertFalse(it, allowed(it)) }
    }

    @Test fun providerTextCannotTriggerNavigationOrChangeTheKeyboardChoice() {
        val rows = Omnibox.rows("garten", empty, engine)
        val later = Omnibox.rows("garten", empty, engine, listOf("garten", "garten blumen",
            "Garten Blumen", "https://example.org"))
        assertEquals(OmniChoice.Search("garten blumen", engine), later.single { it.kind == OmniKind.Online }.choice)
        val selected = Omnibox.move(rows, rows.first().choice, true)
        assertEquals(rows[1].choice, selected)
        assertEquals(rows.first().choice, Omnibox.move(later, selected, false))
        assertEquals(later.last().choice, Omnibox.move(later, later.last().choice, true))
        assertNull(Omnibox.move(emptyList(), null, true))
    }

    @Test fun localSingleLabelAndCurrentTabAreNeverOfferedToSuggestionService() {
        val localHost = "https://myserver"
        for (sources in listOf(
            empty.copy(favorites = listOf(localHost)),
            empty.copy(recording = true, history = listOf(localHost)),
            empty.copy(tabs = listOf(tab.copy(id = "current", origin = localHost)))
        )) {
            val rows = Omnibox.rows("myserver", sources, engine, listOf("myserver secret"))
            assertEquals(OmniChoice.Open(localHost), Omnibox.defaultChoice("myserver", rows))
            assertFalse(Omnibox.canRequest("myserver", sources, engine, true, true, false))
            assertFalse(Omnibox.canRequest("myserv", sources, engine, true, true, false))
            assertTrue(rows.none { it.kind == OmniKind.Online })
        }
    }

    @Test fun ordinaryPunctuationIsSearchWhileAmbiguousTermsRequireSelection() {
        for (input in listOf("C#", "Wetter?", "Köln heute")) {
            val rows = Omnibox.rows(input, empty, engine)
            assertEquals(OmniChoice.Search(input, engine), Omnibox.resolve(input, rows, null))
        }
        for (input in listOf("Visual Studio Code", "Was ist ein Passwort", "2026")) {
            val rows = Omnibox.rows(input, empty, engine)
            assertNull(Omnibox.resolve(input, rows, null))
            assertEquals(OmniChoice.Search(input, engine), Omnibox.resolve(input, rows, rows.first().choice))
        }
        for (input in listOf("intranet/reports confidential", "portal?report intern",
            "server#topic privat", "123456", "123 456")) {
            assertTrue(input, Omnibox.rows(input, empty, engine).isEmpty())
        }
    }

    @Test fun staleChoiceNeverTurnsIntoSearchAndEditsUseCurrentText() {
        val first = Omnibox.rows("syos", empty.copy(tabs = listOf(tab)), engine)
        val up = Omnibox.move(first, Omnibox.defaultChoice("syos", first), true)
        assertEquals(OmniChoice.Switch(tab.id, origin), Omnibox.resolve("syos", first, up))
        val afterClose = Omnibox.rows("syos", empty, engine)
        assertNull(Omnibox.resolve("syos", afterClose, up))
        val afterEdit = Omnibox.rows("syose", empty, engine)
        assertEquals(OmniChoice.Search("syose", engine), Omnibox.resolve("syose", afterEdit, null))
        assertNull(Omnibox.resolve("", Omnibox.rows("", empty.copy(tabs = listOf(tab)), engine), null))
    }
}
