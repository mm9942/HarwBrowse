package dev.harw.mobile

import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

enum class AppProviderRole { CHAT,TRANSLATION,TERMINOLOGY,CONTINUITY,VERIFICATION }
data class AppExternalProvider(val provider:String,val accountRef:String,val label:String,val models:List<String>,
    val executableRoles:Set<AppProviderRole> = emptySet())
@Composable
fun HarwAppProviderSettings(modifier: Modifier = Modifier,externalProviders:List<AppExternalProvider> = emptyList(),
    externalContent:@Composable ColumnScope.()->Unit = {}) {
    Column(modifier) {
        externalContent()
        Text("Gemeinsames Harwness-Anbieter-SDK ist in diesem Build nicht enthalten.")
    }
}
