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
        ui.waitForIdle()
    }
    private fun click(s:String) {
        ui.onNodeWithText(s).performScrollTo().performClick()
        ui.waitForIdle()
    }
    private fun settings() {
        // Current address dock has one direct settings action; no nested menu.
        icon("Einstellungen")
    }
    private fun newTab() {
        icon("Menü")
        ui.onNode(hasText("Neuer Tab") and hasClickAction()).performScrollTo().performClick()
        ui.waitForIdle()
    }
    private fun openChatFromMenu() {
        icon("Menü")
        click("Chat")
    }
    @Test fun directPageApiRouteSurvivesClosingSettings() {
        val models = hasText("Übersetzung und Modelle") and hasClickAction()
        val direct = hasText("OpenAI API direkt") and hasClickAction()
        val keyLabel = "API-Schlüssel für diese Sitzung"
        fun openModels() {
            settings()
            ui.onNode(models).performScrollTo().performClick()
            ui.waitForIdle()
        }
        fun checkDirect() {
            ui.onNode(direct).performScrollTo().assertIsSelected()
            ui.onAllNodesWithText(keyLabel).assertCountEquals(1)
            ui.onNodeWithText(keyLabel).performScrollTo().assertIsDisplayed()
        }
        openModels()
        ui.onNode(direct).performScrollTo().assertIsNotSelected().performClick()
        ui.waitForIdle()
        checkDirect()
        icon("Zurück")
        icon("Zurück")
        openModels()
        checkDirect()
        ui.onNode(hasText("Harwness · Modell für Übersetzung") and hasClickAction())
            .performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText(keyLabel).assertDoesNotExist()
    }

    @Test fun conversationsStaySeparate() {
        openChatFromMenu()
        ui.onNode(hasSetTextAction()).performTextInput("Mein Entwurf")
        icon("Gespräche"); click("Neues Gespräch")
        ui.onNodeWithText("Mein Entwurf").assertDoesNotExist()
        icon("Gespräche")
        ui.onNodeWithText("Gespräch 1 ·",substring=true).performScrollTo().performClick()
        ui.waitForIdle()
        icon("Fenster"); icon("Blase"); icon("Chat öffnen"); icon("Vollbild")
        ui.onNodeWithText("Mein Entwurf").assertExists()
        icon("Zur Website"); openChatFromMenu()
        ui.onNodeWithText("Mein Entwurf").assertExists()
        ui.onNodeWithContentDescription("An Harw senden").assertIsNotEnabled()
    }

    @Test fun scriptsOffAtStartupDisablesDemo() {
        ui.activity.getSharedPreferences("browser-options",0).edit().putBoolean("scripts",false).commit()
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
        settings(); click("Übersetzung und Modelle")
        if(BuildConfig.DEBUG) ui.onNodeWithText("Lokales Beispiel öffnen").assertIsNotEnabled()
        else ui.onNodeWithText("Lokales Beispiel öffnen").assertDoesNotExist()
        icon("Zurück");click("Datenschutz und JavaScript")
        ui.onNodeWithText("System-WebView · HTTPS · JavaScript im aktuellen Tab aus").assertExists()
    }
    @Test fun cancelCookieEraseReturnsToWebData() {
        settings();click("Cookies und Website-Daten")
        fun dialog(s:String) {ui.onNodeWithText(s).performScrollTo().performClick(); ui.waitForIdle()}
        ui.onNodeWithText("Nur Cookies löschen").performScrollTo().performClick()
        ui.waitForIdle()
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
        settings();click("Chat und API");click("Chat öffnen")
        icon("Gespräche");click("Entwurf speichern oder laden")
        ui.onNodeWithText("Chat-Entwurf").performScrollTo().assertIsDisplayed()
    }
    @Test fun internalChatHasOneCardAndResumesDraft() {
        openChatFromMenu()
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
        ui.waitForIdle()
        val browser = hasText("Tab 1") or hasText("Offline · Worker-Schutz fehlt")
        ui.onNode(browser and hasClickAction()).assertIsNotSelected().performClick()
        ui.waitForIdle()
        ui.onNode(composer).assertDoesNotExist()
        ui.onNodeWithContentDescription("Chat öffnen").assertExists()
        icon("Tabs")
        ui.onNode(chatCard).assertIsNotSelected().performClick()
        ui.waitForIdle()
        ui.onNode(composer and hasText("Im Chat behalten")).assertExists()
        icon("Tabs");icon("Chat-Tab schließen")
        ui.onNode(composer).assertDoesNotExist()
        ui.onNodeWithContentDescription("Chat öffnen").assertDoesNotExist()
        icon("Tabs")
        ui.onNodeWithText("Offene Tabs").assertExists()
        ui.onNodeWithContentDescription("Chat-Tab schließen").assertDoesNotExist()
    }
    @Test fun windowOverviewLinksAndOptimizer() {
        newTab();icon("Tabs")
        ui.onNodeWithText("Tabs verwalten").performClick();ui.waitForIdle()
        ui.onNodeWithText("Fensterübersicht").assertExists()
        ui.onNodeWithText("Optimizer").performClick();ui.waitForIdle()
        ui.onNodeWithText("Ressourcen verwalten").assertExists()
        ui.onNodeWithText("Keine inaktiven Tabs zum Ruhen verfügbar.").assertExists()
        ui.onNodeWithText("Tabs").performClick();ui.waitForIdle()
        ui.onNodeWithText("Favoriten").performClick();ui.waitForIdle()
        ui.onNodeWithText("Noch keine Favoriten").assertExists()
        icon("Zurück")
        ui.onNodeWithText("Verlauf").performClick();ui.waitForIdle()
        ui.onNodeWithText("Noch kein Verlauf").assertExists()
    }

    @Test fun sessionTabManager() {
        newTab();icon("Tabs");ui.onNodeWithText("Tabs verwalten").performClick();ui.waitForIdle()
        ui.onAllNodesWithContentDescription("Anheften")[0].performClick()
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Lösen").assertExists()
        icon("Tab 2 schließen")
        ui.onNodeWithContentDescription("Tab 1 schließen").assertIsNotEnabled()
    }
    @Test fun settingsAreReachableAndIndependent() {
        fun click(label: String) {
            ui.onNode(hasAnyAncestor(isDialog()) and hasText(label)).performClick()
            ui.waitForIdle()
        }
        if(!BuildConfig.DEBUG) {
            // Release contains the real target preference/account surface, never
            // the synthetic debug example controls. Exercise that real setting.
            settings(); this.click("Übersetzung und Modelle")
            ui.onNodeWithText("Beispielmodell").assertDoesNotExist()
            ui.onNodeWithText("Lokales Beispiel öffnen").assertDoesNotExist()
            ui.onNodeWithText("Zielsprache").performScrollTo().assertIsDisplayed()
            this.click("Deutsch")
            ui.onNode(hasText("English") and hasClickAction()).performClick()
            ui.waitForIdle()
            val prefs=ui.activity.getSharedPreferences("browser-options",0)
            org.junit.Assert.assertEquals(Target.English,TargetPreference.read(prefs))
            ui.activityRule.scenario.recreate()
            ui.waitForIdle()
            settings();this.click("Übersetzung und Modelle")
            ui.onNodeWithText("English").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Beispielmodell").assertDoesNotExist()
            return
        }
        settings(); this.click("Übersetzung und Modelle"); this.click("Beispielmodell")
        click("Eigenes Übersetzungsmodell")
        click("Modell · Klar")
        click("Speichern")
        val prefs = ui.activity.getSharedPreferences("translation-preview", 0)
        org.junit.Assert.assertEquals(Profile(Mode.OWN, literary = true), readProfile(prefs))
        readProfile(prefs).copy(cloud = true).save(prefs)
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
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
