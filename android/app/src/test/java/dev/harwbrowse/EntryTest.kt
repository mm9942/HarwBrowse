package dev.harwbrowse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp")
class EntryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun icon(s:String) {
        ui.onNodeWithContentDescription(s).performClick()
        ui.mainClock.advanceTimeBy(600)
    }
    private fun click(s:String) {
        ui.onNodeWithText(s).performScrollTo().performClick()
        ui.mainClock.advanceTimeBy(600)
    }
    private fun settings() {
        icon("Menü"); icon("Erweitertes Menü")
        // Home also offers Settings. Exercise the action in the open menu.
        ui.onNode(hasText("Einstellungen") and hasAnySibling(hasText("Tab schließen")))
            .performScrollTo().performClick()
        ui.mainClock.advanceTimeBy(600)
    }
    @Test fun conversationsStaySeparate() {
        ui.mainClock.autoAdvance=false
        icon("Menü"); icon("Chat")
        ui.onNode(hasSetTextAction()).performTextInput("Mein Entwurf")
        icon("Gespräche"); click("Neues Gespräch")
        ui.onNodeWithText("Mein Entwurf").assertDoesNotExist()
        icon("Gespräche"); click("Gespräch 1")
        icon("Fenster"); icon("Blase"); icon("Chat öffnen"); icon("Vollbild")
        ui.onNodeWithText("Mein Entwurf").assertExists()
        icon("Zur Website"); icon("Menü"); icon("Chat")
        ui.onNodeWithText("Mein Entwurf").assertExists()
        ui.onNodeWithContentDescription("An OpenAI senden").assertIsNotEnabled()
    }

    @Test fun scriptsOffAtStartupDisablesDemo() {
        ui.mainClock.autoAdvance=false
        ui.activity.getSharedPreferences("browser-options",0).edit().putBoolean("scripts",false).commit()
        ui.activityRule.scenario.recreate()
        ui.mainClock.advanceTimeBy(600)
        settings(); click("Übersetzung und Modelle")
        ui.onNodeWithText("Lokales Beispiel öffnen").assertIsNotEnabled()
        icon("Zurück");click("Datenschutz und JavaScript")
        ui.onNodeWithText("System-WebView · HTTPS · JavaScript im aktuellen Tab aus").assertExists()
    }
    @Test fun cancelCookieEraseReturnsToWebData() {
        ui.mainClock.autoAdvance=false
        settings();click("Cookies und Website-Daten")
        fun dialog(s:String) {ui.onNodeWithText(s).performClick(); ui.mainClock.advanceTimeBy(600)}
        ui.onNodeWithText("Nur Cookies löschen").performScrollTo().performClick()
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Nur Cookies löschen?").assertExists()
        ui.onNodeWithText("WebView-Daten").assertDoesNotExist()
        dialog("Abbrechen")
        ui.onNodeWithText("Jetzt löschen").assertDoesNotExist()
        ui.onNodeWithText("WebView-Daten").assertIsDisplayed()
        dialog("Fertig")
        ui.onNodeWithText("WebView-Daten").assertDoesNotExist()
        ui.onNodeWithText("Chat und API").assertExists()
    }
    @Test fun directChatDraftEntryFromSettings() {
        ui.mainClock.autoAdvance=false
        settings();click("Chat und API");click("Chat öffnen")
        icon("Gespräche");click("Entwurf speichern oder laden")
        ui.onNodeWithText("Chat-Entwurf").performScrollTo().assertIsDisplayed()
    }
    @Test fun internalChatHasOneCardAndResumesDraft() {
        ui.mainClock.autoAdvance=false
        icon("Menü");icon("Chat")
        val composer = hasSetTextAction() and hasContentDescription("Nachricht")
        val chatCard = hasText("Chat") and hasClickAction()
        ui.onNode(composer).performTextInput("Im Chat behalten")
        icon("Tabs")
        ui.onAllNodesWithContentDescription("Chat-Tab schließen").assertCountEquals(1)
        ui.onNode(chatCard).assertIsSelected()
        // The list opens at Chat. The only browser card may display WorkerGate's
        // refusal instead of a numbered title on a host without FEATURE_WEBVIEW.
        val switcher = hasScrollToIndexAction() and hasAnyDescendant(hasContentDescription("Chat-Tab schließen"))
        ui.onNode(switcher).performScrollToIndex(0)
        ui.mainClock.advanceTimeBy(600)
        val browser = hasText("Tab 1") or hasText("Offline · Worker-Schutz fehlt")
        ui.onNode(browser and hasClickAction()).assertIsNotSelected().performClick()
        ui.mainClock.advanceTimeBy(600)
        ui.onNode(composer).assertDoesNotExist()
        ui.onNodeWithContentDescription("Chat öffnen").assertExists()
        icon("Tabs")
        ui.onNode(chatCard).assertIsNotSelected().performClick()
        ui.mainClock.advanceTimeBy(600)
        ui.onNode(composer and hasText("Im Chat behalten")).assertExists()
        icon("Tabs");icon("Chat-Tab schließen")
        ui.onNode(composer).assertDoesNotExist()
        ui.onNodeWithContentDescription("Chat öffnen").assertDoesNotExist()
        icon("Tabs")
        ui.onNodeWithText("Offene Tabs").assertExists()
        ui.onNodeWithContentDescription("Chat-Tab schließen").assertDoesNotExist()
    }
    @Test fun windowOverviewLinksAndOptimizer() {
        ui.mainClock.autoAdvance=false
        icon("Neuer Tab");icon("Tabs")
        ui.onNodeWithText("Tabs verwalten").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Fensterübersicht").assertExists()
        ui.onNodeWithText("Optimizer").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Ressourcen verwalten").assertExists()
        ui.onNodeWithText("Keine inaktiven Tabs zum Ruhen verfügbar.").assertExists()
        ui.onNodeWithText("Tabs").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Favoriten").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Noch keine Favoriten").assertExists()
        icon("Zurück")
        ui.onNodeWithText("Verlauf").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Noch kein Verlauf").assertExists()
    }

    @Test fun sessionTabManager() {
        ui.mainClock.autoAdvance=false
        icon("Neuer Tab");icon("Tabs");ui.onNodeWithText("Tabs verwalten").performClick();ui.mainClock.advanceTimeBy(600)
        ui.onAllNodesWithContentDescription("Anheften")[0].performClick()
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithContentDescription("Lösen").assertExists()
        icon("Tab 2 schließen")
        ui.onNodeWithContentDescription("Tab 1 schließen").assertIsNotEnabled()
    }
    @Test fun settingsAreReachableAndIndependent() {
        ui.mainClock.autoAdvance = false
        fun click(label: String) {
            ui.onNode(hasAnyAncestor(isDialog()) and hasText(label)).performClick()
            ui.mainClock.advanceTimeBy(600)
        }
        settings(); this.click("Übersetzung und Modelle"); this.click("Beispielmodell")
        click("Eigenes Übersetzungsmodell")
        click("Modell · Klar")
        click("Speichern")
        val prefs = ui.activity.getSharedPreferences("translation-preview", 0)
        org.junit.Assert.assertEquals(Profile(Mode.OWN, literary = true), readProfile(prefs))
        readProfile(prefs).copy(cloud = true).save(prefs)
        ui.activityRule.scenario.recreate()
        ui.mainClock.advanceTimeBy(600)
        settings(); this.click("Übersetzung und Modelle"); this.click("Beispielmodell")
        ui.onNodeWithText("Modell · Feder").assertExists()
        ui.onNodeWithText("✓ Eigenes Übersetzungsmodell").assertExists()
        click("Abbrechen")
        org.junit.Assert.assertTrue(readProfile(prefs).cloud)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ResourceGateTest {
    @Test fun explicitRequestOnly() {
        val answer = Standalone.chat("synthetic","model","Hallo") { _,body ->
            val json = org.json.JSONObject(body)
            check(json.length()==4 && json.getString("input")=="Hallo" && !json.getBoolean("store"))
            """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hi"}]}]}"""
        }
        check(answer=="Hi")
        val translated=Standalone.translate("synthetic","translation-model","synthetic input",Target.Deutsch) { _,body ->
            val j=org.json.JSONObject(body)
            check(j.length()==5 && j.getString("instructions").contains("Deutsch"))
            check(j.getString("input")=="synthetic input" && j.getString("model")=="translation-model")
            """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Test"}]}]}"""
        }
        check(translated=="Test")
        check(runCatching { Standalone.chat("synthetic","model","Hi") { _,_ -> """{"status":"incomplete"}""" } }.isFailure)
    }

    @Test fun workerAndResourceCallbacksReturnLocalDenial() {
        val request = object : android.webkit.WebResourceRequest {
            override fun getUrl() = android.net.Uri.parse("https://sample.onion./")
            override fun isForMainFrame() = false
            override fun isRedirect() = true
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = mutableMapOf<String,String>()
        }
        org.junit.Assert.assertEquals(403, WorkerGate.shouldInterceptRequest(request)?.statusCode)
        org.junit.Assert.assertEquals(403, resourceGate(false, request.url.toString())?.statusCode)
        org.junit.Assert.assertNull(resourceGate(false, "https://safe.invalid/image"))
    }
}
