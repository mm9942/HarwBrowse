package dev.harwbrowse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w390dp-h820dp")
class CredentialSettingsUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun searchableCredentialSettingsExposeTheRealPlatformRoute() {
        ui.onNodeWithContentDescription("Einstellungen").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Passkeys")
        ui.onNodeWithText("Passkeys und Autofill").performScrollTo().performClick()
        ui.onNodeWithText("Android-Passwortmanager öffnen").performScrollTo().assertIsEnabled().assertHasClickAction()
        ui.onNodeWithText("Passkeys und Autofill-Auswahl").assertDoesNotExist()
        ui.onNodeWithText("Kompatibilität entscheidet der Passwortmanager.",substring=true).performScrollTo().assertExists()
    }
}
