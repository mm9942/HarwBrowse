package dev.harwbrowse

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal enum class Mode(val label: String) {
    ASK("Bitte wählen"), UIA("Standard-UIA verwenden"), OWN("Eigenes Übersetzungsmodell"),
    REMOTE("Gekoppelte Harw-Einstellung"), SIGNIN("ChatGPT Sign-In"), API("API-Key / Endpoint")
}

internal data class Profile(
    val mode: Mode = Mode.ASK, val cloud: Boolean = false,
    val literary: Boolean = false, val onion: Boolean = false, val high: Boolean = false,
    val revision: Long = 0, val remoteLiterary: Boolean = false
) {
    fun resolve(override: Mode? = null): Decision {
        val choice = override ?: mode
        val blocked = when (choice) {
            Mode.ASK -> "Bitte ein Profil wählen"
            Mode.SIGNIN -> "Nicht verfügbar · Android-Anmeldung nicht bestätigt"
            Mode.API -> "Nicht verfügbar · kein autorisierter API-Adapter"
            Mode.REMOTE -> if (revision == 0L) "Keine gekoppelte Einstellung" else null
            else -> null
        }
        if (blocked != null) return Decision.Blocked(blocked)
        val style = when (choice) {
            Mode.UIA -> cloud
            Mode.REMOTE -> remoteLiterary
            else -> literary
        }
        val origin = when (choice) {
            Mode.UIA -> if (cloud) "Cloud-UIA" else "Lokale UIA"
            Mode.REMOTE -> "Harw Onion · r$revision"
            else -> "Harw " + (if (onion) "Onion" else "direkt") + (if (high) " · hoch" else " · normal")
        }
        return Decision.Mock(style, origin + if (style) " · Feder" else " · Klar")
    }

    fun sync(expected: Long, approved: Boolean): Profile? =
        if (approved && revision == expected) copy(revision = revision + 1, remoteLiterary = literary) else null

    fun save(p: SharedPreferences) {
        p.edit().putString("mode", mode.name).putBoolean("cloud", cloud)
            .putBoolean("literary", literary).putBoolean("onion", onion)
            .putBoolean("high", high).putLong("revision", revision)
            .putBoolean("remoteLiterary", remoteLiterary).apply()
    }
}

internal fun readProfile(p: SharedPreferences) = Profile(
    Mode.entries.find { it.name == p.getString("mode", "") } ?: Mode.ASK,
    p.getBoolean("cloud", false), p.getBoolean("literary", false),
    p.getBoolean("onion", false), p.getBoolean("high", false),
    p.getLong("revision", 0), p.getBoolean("remoteLiterary", false)
)

internal sealed class Decision(val label: String) {
    class Mock(val literary: Boolean, name: String) : Decision("Demo · $name")
    class Blocked(reason: String) : Decision(reason)
}

@Composable
internal fun ModelDialog(saved: Profile, once: Boolean, submit: (Profile) -> Unit, close: () -> Unit) {
    var draft by remember { mutableStateOf(saved) }
    var peer by remember { mutableStateOf(saved) }
    var conflict by remember { mutableStateOf(false) }
    val choice = draft.resolve()
    AlertDialog(onDismissRequest = close,
        title = { Text(if (once) "Nur für diese Demo" else "Übersetzungsmodell") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Simulation · Deutsch · Nur lokale Beispieldaten. Kein Versand, keine Kosten.")
                Mode.entries.filter { it != Mode.ASK }.forEach { m ->
                    TextButton({ draft = draft.copy(mode = m) }) {
                        Text((if (draft.mode == m) "✓ " else "") + m.label)
                    }
                }
                if (draft.mode == Mode.OWN || draft.mode == Mode.REMOTE && !once) {
                    TextButton({ draft = draft.copy(literary = !draft.literary) }) {
                        Text(if (draft.literary) "Modell · Feder" else "Modell · Klar")
                    }
                }
                if (draft.mode == Mode.OWN) {
                    TextButton({ draft = draft.copy(onion = !draft.onion) }) {
                        Text(if (draft.onion) "Harw · Onion" else "Harw · direkt")
                    }
                    TextButton({ draft = draft.copy(high = !draft.high) }) {
                        Text(if (draft.high) "Aufwand · hoch" else "Aufwand · normal")
                    }
                }
                if (draft.mode == Mode.REMOTE && !once) {
                    Text("Lokale Kopplungssimulation · r${peer.revision}")
                    TextButton({ peer = peer.copy(revision = peer.revision + 1, remoteLiterary = !peer.remoteLiterary)
                        conflict = true }) { Text("Gegenänderung simulieren") }
                    if (conflict) {
                        Text("Konflikt · erst aktuelle Version laden")
                        TextButton({
                            draft = draft.copy(revision = peer.revision, remoteLiterary = peer.remoteLiterary,
                                literary = peer.remoteLiterary)
                            conflict = false
                        }) { Text("aktuelle Version laden") }
                    }
                    TextButton({
                        val result = peer.copy(literary = draft.literary).sync(draft.revision, true)
                        if (result == null) conflict = true else {
                            peer = result
                            draft = draft.copy(revision = result.revision, remoteLiterary = result.remoteLiterary)
                        }
                    }, enabled = !conflict) { Text("Änderung ausdrücklich erlauben") }
                }
                Text(choice.label)
                Text("Live-Anbieter und Freigaben fehlen. Chat und Memory bleiben unverändert.")
            }
        },
        confirmButton = {
            TextButton({ submit(draft) }, enabled = !conflict && choice is Decision.Mock) {
                Text(if (once) "Demo starten" else "Speichern")
            }
        },
        dismissButton = { TextButton(close) { Text("Abbrechen") } })
}
