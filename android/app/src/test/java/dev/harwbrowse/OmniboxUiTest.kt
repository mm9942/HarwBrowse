package dev.harwbrowse

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h820dp")
class OmniboxUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun open(input: String): SemanticsNodeInteraction {
        OmniPreferences().save(ui.activity.getSharedPreferences("browser-options", 0))
        ui.onNodeWithContentDescription("Adresse").performClick()
        val field = ui.onNodeWithContentDescription("Vollständige Adresse").assertIsFocused()
        field.performTextInput(input)
        return field
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun keyboardSelectsRealChoicesAboveTheInputAndEscapeCancels() {
        val field = open("syos")
        val search = ui.onNodeWithText("Suchen mit DuckDuckGo").assertIsDisplayed().assertIsSelected()
        val address = ui.onNodeWithText("Adresse öffnen").assertIsDisplayed()
        assertTrue(search.fetchSemanticsNode().boundsInRoot.bottom <= field.fetchSemanticsNode().boundsInRoot.top)
        ui.onNodeWithText("Vorschläge abrufen · DuckDuckGo").assertDoesNotExist()
        field.performKeyInput { pressKey(Key.DirectionUp) }
        address.assertIsSelected()
        field.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        search.assertIsSelected()
        field.performKeyInput { pressKey(Key.Escape) }
        ui.onNodeWithContentDescription("Vollständige Adresse").assertDoesNotExist()
        ui.onNodeWithContentDescription("Adresse").assertIsDisplayed()
    }

    @Test fun providerDialogPreservesInputAndResetsConsentOnChange() {
        val field = open("syos")
        ui.onNodeWithContentDescription("Suchmaschine und Vorschläge").performClick()
        ui.onNodeWithText("Online-Vorschläge auf Anfrage").performScrollTo().performClick()
        val options = ui.activity.getSharedPreferences("browser-options", 0)
        ui.runOnIdle { assertTrue(OmniPreferences.read(options).remote) }
        ui.onNodeWithText("Ecosia").performScrollTo().performClick()
        ui.onNodeWithText("Fertig").performClick()
        ui.onNodeWithText("Suchen mit Ecosia").assertIsDisplayed()
        field.assertIsFocused().assertTextEquals("syos")
        ui.runOnIdle { assertEquals(OmniPreferences(OmniEngine.Ecosia), OmniPreferences.read(options)) }
    }

    @Test fun refusedImeGoKeepsEditorFocusedWithoutSearchFallback() {
        val field = open("http://sample.onion")
        field.performImeAction()
        ui.onNodeWithText("HTTPS-Ziel nicht verfügbar").assertIsDisplayed()
        ui.onNodeWithText("Suchen mit DuckDuckGo").assertDoesNotExist()
        field.assertIsFocused().assertTextEquals("http://sample.onion")
    }

    @Test fun providerResponsesRemainTextOnlyAndBoundToTheRequest() {
        val data = """["garten",["garten blumen","Garten Blumen","https://example.org","fremd","garten/privat",2]]"""
        assertEquals(OmniRemoteResult.Suggestions(listOf("garten blumen")), OmniboxRemote.decode(data, "garten"))
        assertEquals(OmniRemoteResult.TemporaryFailure, OmniboxRemote.decode(data, "anderer"))
        assertEquals(OmniRemoteResult.TemporaryFailure, OmniboxRemote.decode(" ".repeat(17000), "garten"))
    }

    @Test fun emptyDeniedAndTemporaryFailureHaveDistinctRetryRules() {
        val empty = OmniboxRemote.decode("""["garten",[]]""", "garten")
        assertEquals(OmniRemoteResult.Empty, empty)
        assertEquals(OmniRemoteResult.TemporaryFailure, OmniboxRemote.decode("{", "garten"))
        assertEquals(OmniRemoteResult.Denied, OmniboxRemote.httpFailure(403))
        assertEquals(OmniRemoteResult.Denied, OmniboxRemote.httpFailure(302))
        assertEquals(OmniRemoteResult.TemporaryFailure, OmniboxRemote.httpFailure(429))
        assertEquals(OmniRemoteResult.TemporaryFailure, OmniboxRemote.httpFailure(503))
        assertTrue(OmniRemoteResult.canStart(true, false, OmniRemoteResult.TemporaryFailure))
        assertFalse(OmniRemoteResult.canStart(false, false, OmniRemoteResult.TemporaryFailure))
        assertFalse(OmniRemoteResult.canStart(true, true, null))
        assertFalse(OmniRemoteResult.canStart(true, false, empty))
        assertFalse(OmniRemoteResult.canStart(true, false, OmniRemoteResult.Denied))
    }
}
