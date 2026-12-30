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
class PrivacyTargetDialogTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun replacingAValidHostCannotLeaveItsPermissionResetArmed() {
        // The current dock has a direct settings action and one menu.
        // Leave the Compose test clock running for scroll-to and dialog animations.
        fun click(node: SemanticsNodeInteraction) {
            node.performClick()
            ui.waitForIdle()
        }
        click(ui.onNodeWithContentDescription("Einstellungen"))
        ui.onNode(hasSetTextAction()).performTextInput("Cookies")
        click(ui.onNodeWithText("Cookies und Website-Daten").performScrollTo())

        fun replace(text: String) {
            ui.onNode(hasSetTextAction())
                .performScrollTo().performTextReplacement(text)
            ui.waitForIdle()
        }
        val location = ui.onNodeWithText(Erase.Location.label)
        replace("first.invalid")
        location.assertIsEnabled()
        replace("x".repeat(260))
        location.assertIsNotEnabled()
        ui.onNodeWithText(Erase.Domain.label).assertIsNotEnabled()
        replace("second.invalid:8443")
        click(location.performScrollTo())
        ui.onNodeWithText("Nur für https://second.invalid:8443. Der Standort bleibt gesperrt.").assertExists()
        ui.onNodeWithText("WebView-Daten").assertDoesNotExist()
        click(ui.onNodeWithText("Abbrechen"))
        ui.onNode(hasSetTextAction()).assertTextContains("second.invalid:8443")
        location.assertIsEnabled()
        ui.onNodeWithText("Zurücksetzen").assertDoesNotExist()
        click(ui.onNodeWithText("Fertig"))
    }
}
