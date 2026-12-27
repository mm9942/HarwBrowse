package dev.harwbrowse

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal data class OmniPreferences(
    val engine: OmniEngine = OmniEngine.DuckDuckGo,
    val remote: Boolean = false
) {
    companion object {
        const val ENGINE = "omnibox.engine.v1"
        const val REMOTE = "omnibox.ddg.manual.v1"

        fun read(options: SharedPreferences): OmniPreferences {
            val name = options.getString(ENGINE, null)
            val engine = OmniEngine.entries.find { it.name == name } ?: OmniEngine.DuckDuckGo
            return OmniPreferences(engine, name == OmniEngine.DuckDuckGo.name &&
                options.getBoolean(REMOTE, false))
        }
    }

    fun save(options: SharedPreferences) {
        options.edit().putString(ENGINE, engine.name)
            .putBoolean(REMOTE, remote && engine == OmniEngine.DuckDuckGo).apply()
    }
}

@Composable
internal fun OmniboxSettings(options: SharedPreferences) {
    var prefs by remember(options) { mutableStateOf(OmniPreferences.read(options)) }
    fun update(next: OmniPreferences) {
        prefs = next
        next.save(options)
    }
    HorizontalDivider()
    Text("Adressleiste und Suche", style = MaterialTheme.typography.titleMedium)
    Text("Suchmaschine", style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        OmniEngine.entries.forEach { engine ->
            val selected = prefs.engine == engine
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected, role = Role.RadioButton, onClick = {
                    if (!selected) update(OmniPreferences(engine))
                }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected, onClick = null)
                Text(engine.label, Modifier.padding(start = 12.dp))
            }
        }
    }
    Text("Suchen öffnet die gewählte Suchmaschine. Beim Tippen bleiben Vorschläge lokal. " +
        "Der Verlauf erscheint nur bei aktiver Aufnahme.", style = MaterialTheme.typography.bodyMedium)
    if (prefs.engine == OmniEngine.DuckDuckGo) {
        PreferenceSwitch("Online-Vorschläge auf Anfrage", prefs.remote) {
            update(prefs.copy(remote = it))
        }
        Text("Nur auf „Vorschläge abrufen“ erhält DuckDuckGo den sichtbaren Suchtext und deine IP-Adresse. " +
            "Sende keine vertraulichen Begriffe. Ein Wechsel der Suchmaschine deaktiviert diese Option.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
