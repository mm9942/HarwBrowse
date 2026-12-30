package dev.harwbrowse.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import uniffi.harw_mobile_ffi.ProviderKind
import uniffi.harw_mobile_ffi.ProviderRoute
import uniffi.harw_mobile_ffi.providerDefaults

internal val ProviderKind.browserLabel: String get() = when (this) {
    ProviderKind.OPEN_AI -> "OpenAI"
    ProviderKind.ANTHROPIC -> "Anthropic"
    ProviderKind.OPEN_AI_COMPATIBLE -> "OpenAI-kompatibel"
    ProviderKind.OPEN_ROUTER -> "OpenRouter"
    ProviderKind.DASH_SCOPE -> "DashScope"
    ProviderKind.LOCAL_GGUF -> "Lokales GGUF"
}

/** Retain the native save/discover and destination-bound keystore flow.
 * The editor never reads a stored key or saves input in instance state. */
@Composable
internal fun BrowserRouteEditor(
    original: ProviderRoute?, dismiss: () -> Unit, save: (ProviderRoute, ByteArray) -> Unit
) {
    var kind by remember { mutableStateOf(original?.kind ?: ProviderKind.OPEN_AI) }
    var id by remember { mutableStateOf(original?.id.orEmpty()) }
    var url by remember { mutableStateOf(original?.baseUrl ?: providerDefaults(kind).baseUrl) }
    var model by remember { mutableStateOf(original?.defaultModel.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    fun close() { key = ""; dismiss() }
    val existingKey = original?.hasSecret == true && original.baseUrl.trimEnd('/') == url.trim().trimEnd('/')
    val validName = id.matches(Regex("[a-z0-9][a-z0-9-]{0,31}")) && id != PLAN_PROVIDER

    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = ::close,
        title = { Text(if (original == null) "API-Anbieter hinzufügen" else "API-Anbieter bearbeiten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box {
                    FilledTonalButton({ menu = true }, enabled = original == null) {
                        Text(kind.browserLabel + if (original == null) " ▾" else "")
                    }
                    DropdownMenu(menu, { menu = false }) {
                        ProviderKind.entries.filter { it != ProviderKind.LOCAL_GGUF }.forEach { next ->
                            DropdownMenuItem(text = { Text(next.browserLabel) }, onClick = {
                                if (kind != next) {
                                    kind = next
                                    key = ""
                                    url = providerDefaults(next).baseUrl
                                    model = providerDefaults(next).suggestedModel
                                }
                                menu = false
                            })
                        }
                    }
                }
                OutlinedTextField(id, { id = it }, enabled = original == null, singleLine = true,
                    label = { Text("Anbietername") }, isError = id.isNotEmpty() && !validName)
                if (id.isNotEmpty() && !validName) Text(if (id == PLAN_PROVIDER)
                    "Dieser Name ist für ChatGPT reserviert." else "Nutze bis zu 32 Kleinbuchstaben, Ziffern und Bindestriche.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(url, { if (url != it) key = ""; url = it }, singleLine = true,
                    label = { Text("API-Adresse") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
                OutlinedTextField(model, { model = it }, singleLine = true,
                    label = { Text("Standardmodell · optional") },
                    isError = model.isNotBlank() && !model.trim().safeRoleModel())
                OutlinedTextField(key, { key = it }, singleLine = true,
                    label = { Text(if (existingKey) "Neuer Schlüssel · optional" else "API-Schlüssel") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    visualTransformation = PasswordVisualTransformation())
                Text("Speichern fragt die Modellliste an dieser API-Adresse ab. Für die Ausführung ist ein Schlüssel erforderlich.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = validName && url.isNotBlank() && (existingKey || key.isNotBlank()) &&
                (model.isBlank() || model.trim().safeRoleModel()), onClick = {
                val route = ProviderRoute(id, kind, url.trim(), model.trim(), original?.hasSecret == true, false)
                val bytes = key.encodeToByteArray()
                key = ""
                save(route, bytes)
            }) { Text("Speichern und laden") }
        },
        dismissButton = { TextButton(::close) { Text("Abbrechen") } }
    )
}
