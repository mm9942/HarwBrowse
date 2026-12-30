package dev.harwbrowse.account

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/** The SDK-free build has no assignment store or role execution capability. */
@Composable
internal fun BrowserRoleSettings(owner: TranslationAccountOwner, account: AccountStatus) {
    Text("Für die Modellzuordnung wird das Harwness-Anbieter-SDK benötigt.")
}
