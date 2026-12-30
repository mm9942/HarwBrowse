package dev.harwbrowse.account

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.harw.mobile.AndroidPlatformKeystore
import dev.harw.mobile.AppProviderRole
import dev.harwbrowse.HarwPageAnalysis
import dev.harwbrowse.HarwPageChoice
import kotlinx.coroutines.*
import uniffi.harw_mobile_ffi.*

private data class ApiRow(val route: ProviderRoute, val reported: List<String>?, val options: ApiRoleOptions)
private data class SettingsSnapshot(
    val apis: List<ApiRow>,
    val assignments: Map<AppProviderRole, AppModelAssignment>
)
private data class Update(
    val message: String? = null, val route: ProviderRoute? = null, val models: List<String>? = null
)

private fun ProviderValidation.update(route: ProviderRoute): Update {
    val accepted = saved && outcome == ValidationOutcome.VALID
    val message = when (outcome) {
        ValidationOutcome.VALID -> when {
            !saved -> "Anbieter wurde geändert. Lade die Liste erneut."
            models.isEmpty() -> "Der Anbieter hat keine Modelle gemeldet."
            modelCount.toInt() > models.size -> "Die Schnittstelle liefert ${models.size} von $modelCount Modellen."
            else -> "Modellliste aktualisiert."
        }
        ValidationOutcome.REJECTED -> "Der Anbieter hat den Schlüssel abgelehnt. Prüfe den API-Zugang."
        ValidationOutcome.UNREACHABLE -> "Anbieter nicht erreichbar. Lade die Modelle später erneut."
        ValidationOutcome.INVALID_ROUTE -> "Prüfe API-Adresse, Anbieter und Schlüssel."
        ValidationOutcome.DISCOVERY_UNSUPPORTED, ValidationOutcome.NOT_CHECKED ->
            "Keine bestätigte Modellliste. Die Zuordnung ist für diesen Anbieter gesperrt."
        ValidationOutcome.FAILED -> "Die Modellliste konnte nicht geladen werden. Versuche es erneut."
    }
    return Update(message, route, if (accepted) models.toList() else null)
}

private fun ProviderStore.readSettings(previous: SettingsSnapshot?, update: Update): SettingsSnapshot {
    val catalogue = appModelCatalog().associateBy { it.provider }
    val apis = routes().filter { it.kind != ProviderKind.LOCAL_GGUF }.map { route ->
        val stored = catalogue[route.id]
        // Discard old evidence even on a failed refresh. No saved default or
        // user-entered model ID constitutes a successful discovery.
        val refreshed = update.route
        val reported = when {
            refreshed == null || refreshed.id != route.id -> previous?.apis?.firstOrNull { it.route == route }?.reported
            refreshed.kind == route.kind && refreshed.baseUrl.trimEnd('/') == route.baseUrl.trimEnd('/') -> update.models
            else -> null
        }
        ApiRow(route, reported, ApiRoleOptions(route.id, stored?.enabled == true, route.hasSecret,
            stored?.models.orEmpty(), reported))
    }
    return SettingsSnapshot(apis, AppProviderRole.entries.associateWith {
        appModelAssignment(AppFunction.valueOf(it.name))
    })
}

private fun AppModelChoice.destination() = when (this) {
    is AppModelChoice.Exact -> HarwPageChoice(provider, model)
    is AppModelChoice.External -> HarwPageChoice(provider, model, account)
    else -> null
}

private fun HarwPageChoice?.assignment(): AppModelChoice {
    if (this == null) return AppModelChoice.Disabled
    val ref = accountRef
    return if (ref == null) AppModelChoice.Exact(provider, model)
        else AppModelChoice.External(provider, ref, model)
}

/** Browser-specific presentation over the single native store. Opening or
 * reloading the page only reads local state. No model request or role grant. */
@Composable
internal fun BrowserRoleSettings(owner: TranslationAccountOwner, account: AccountStatus) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<SettingsSnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var picker by remember(owner, account.revision, account.phase) { mutableStateOf<AppProviderRole?>(null) }
    var editing by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<ProviderRoute?>(null) }
    var deleting by remember { mutableStateOf<ProviderRoute?>(null) }
    val analysis = HarwPageAnalysis.available

    fun perform(secret: ByteArray? = null, operation: suspend (ProviderStore) -> Update) {
        if (busy) { secret?.fill(0); return }
        val previous = state
        busy = true
        message = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = withContext(Dispatchers.IO) {
                    ProviderStore(app.filesDir.absolutePath, AndroidPlatformKeystore(app)).use { store ->
                        val update = operation(store)
                        update.message to store.readSettings(previous, update)
                    }
                }
                state = result.second
                message = result.first
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A native write can commit before reporting a durability error.
                // Read actual state on retry. Never repeat the mutation.
                state = null
                message = "Der gespeicherte Stand ist unklar. Lade die Zuordnungen erneut."
            } catch (_: LinkageError) {
                state = null
                message = "Die Harwness-Schnittstelle ist in diesem Build nicht verfügbar."
            } finally {
                secret?.fill(0)
                busy = false
            }
        }
    }

    LaunchedEffect(app) { perform { Update() } }
    val snapshot = state
    val now = SystemClock.elapsedRealtime()
    val plan = owner.planChoices(account, now)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Modell je Funktion", style = MaterialTheme.typography.titleLarge)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (snapshot == null) {
            if (!busy) OutlinedButton({ perform { Update() } }) { Text("Zuordnungen neu laden") }
            return@Column
        }
        val options = snapshot.apis.map { it.options }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column {
                AppProviderRole.entries.forEachIndexed { i, role ->
                    val saved = snapshot.assignments.getValue(role)
                    val choice = saved.selection.destination()
                    val enabled = role.supported(analysis)
                    val problem = when {
                        !enabled -> "Diese Funktion ist in diesem Build nicht verfügbar."
                        saved.selection == AppModelChoice.Disabled -> null
                        choice == null -> "Hoststandard und UIA sind im Browser nicht verbunden. Wähle ein anderes Modell."
                        choice.accountRef == null && (saved.unavailable || saved.provider != choice.provider ||
                            saved.model != choice.model) -> "API-Modell nicht mehr zugeordnet. Prüfe den Anbieter."
                        else -> savedModelProblem(choice, account, plan, options, now)
                    }
                    if (i > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy && enabled) { picker = role }
                        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(role.title, style = MaterialTheme.typography.titleSmall)
                            val label = when (saved.selection) {
                                AppModelChoice.Disabled -> "Aus"
                                AppModelChoice.HostDefault -> "Harwness-Standard"
                                AppModelChoice.Uia -> "UIA"
                                else -> choice?.let {
                                    if (it.model.safeRoleModel()) "${it.providerLabel} · ${it.model}"
                                    else "Ungültige Modell-ID"
                                }.orEmpty()
                            }
                            Text(if (problem != null && choice != null) "Gespeichert · $label" else label)
                            if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (enabled) Text("›", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        Text("Eine Zuordnung gibt keine Inhalte frei. Die Seite wird vor dem Versand separat geprüft.",
            style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("API-Anbieter", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ original = null; editing = true }, enabled = !busy) { Text("+ Hinzufügen") }
        }
        if (snapshot.apis.isNotEmpty()) Text(
            "Die Auswahl bleibt gespeichert. Lade die Liste zum Prüfen der API-Modelle bei jedem Öffnen erneut.",
            style = MaterialTheme.typography.bodySmall)
        snapshot.apis.forEach { api ->
            val route = api.route
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${route.id} · ${route.kind.browserLabel}", style = MaterialTheme.typography.titleMedium)
                    Text(api.options.reason() ?: "${api.options.choices.size} Modelle in der aktuellen Liste")
                    if (route.hasSecret) OutlinedButton(enabled = !busy, onClick = {
                        perform { store ->
                            check(store.routes().any { it == route })
                            store.refreshRouteCatalog(route.id).update(route)
                        }
                    }) { Text(if (api.reported == null) "Modelle laden" else "Modellliste aktualisieren") }
                    Row {
                        TextButton({ original = route; editing = true }, enabled = !busy) { Text("Ändern") }
                        TextButton({ deleting = route }, enabled = !busy) { Text("Entfernen") }
                    }
                }
            }
        }
    }

    if (editing) BrowserRouteEditor(original, { editing = false }) { route, secret ->
        val expected = original
        editing = false
        perform(secret) { store ->
            try {
                if (store.routes().firstOrNull { it.id == route.id } != expected) {
                    return@perform Update(if (expected == null) "Dieser Anbietername ist bereits vergeben."
                        else "Der Anbieter hat sich geändert. Öffne ihn erneut.")
                }
                store.saveRoute(route, secret).update(route)
            } finally { secret.fill(0) }
        }
    }
    deleting?.let { route ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("Anbieter entfernen?") },
            text = { Text("${route.id} und der Schlüssel werden entfernt. Gespeicherte Zuordnungen erhalten keinen Ersatz.") },
            confirmButton = { TextButton({
                deleting = null
                perform { store ->
                    check(store.routes().any { it == route })
                    store.deleteRoute(route.id)
                    Update("Anbieter entfernt.", route)
                }
            }) { Text("Entfernen") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Abbrechen") } })
    }

    val role = picker
    if (role != null && snapshot != null && role.supported(analysis)) {
        val saved = snapshot.assignments.getValue(role).selection
        val offered = plan + snapshot.apis.flatMap { it.options.choices }
        RolePicker(role, saved, offered, dismiss = { picker = null }) { choice ->
            picker = null
            val selected = choice.assignment()
            perform { store ->
                val function = AppFunction.valueOf(role.name)
                val current = store.readSettings(snapshot, Update())
                val sameAssignment = current.assignments.getValue(role).selection == saved
                val allowed = when {
                    choice == null -> true
                    choice !in offered -> false
                    choice.accountRef == null -> current.apis.any { choice in it.options.choices }
                    else -> withContext(Dispatchers.Main.immediate) {
                        choice in owner.planChoices(account, SystemClock.elapsedRealtime())
                    }
                }
                if (!sameAssignment || !allowed || (choice?.accountRef != null &&
                        owner.accounts.value[TranslationProvider.ChatGPT] !== account)) {
                    Update("Konto, Modellliste oder Zuordnung hat sich geändert. Bitte wähle erneut.")
                } else {
                    currentCoroutineContext().ensureActive()
                    try {
                        val result = store.setAppModelAssignment(function, selected)
                        check(result.selection == selected)
                    } finally {
                        if (role != AppProviderRole.CHAT) withContext(NonCancellable + Dispatchers.Main.immediate) {
                            owner.pageAssignmentChanged(account.revision)
                        }
                    }
                    Update("Zuordnung für ${role.title} gespeichert.")
                }
            }
        }
    }
}

@Composable
private fun RolePicker(
    role: AppProviderRole, saved: AppModelChoice, offered: List<HarwPageChoice>,
    dismiss: () -> Unit, choose: (HarwPageChoice?) -> Unit
) {
    var query by remember(role) { mutableStateOf("") }
    var selected by remember(role, saved) { mutableStateOf(saved.destination()) }
    var picked by remember(role, saved) { mutableStateOf(false) }
    val matches = offered.filter {
        it.model.contains(query.trim(), ignoreCase = true) || it.providerLabel.contains(query.trim(), ignoreCase = true)
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(role.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (offered.isNotEmpty()) {
                    OutlinedTextField(query, { query = it.take(128) }, singleLine = true,
                        label = { Text("Anbieter oder Modell suchen") })
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).selectableGroup()) {
                    item {
                        ModelRow("Aus", selected == null && (picked || saved == AppModelChoice.Disabled)) {
                            selected = null
                            picked = true
                        }
                    }
                    items(matches) { choice ->
                        ModelRow("${choice.providerLabel} · ${choice.model}", choice == selected) {
                            selected = choice
                            picked = true
                        }
                    }
                    if (matches.isEmpty()) item {
                        Text(if (offered.isEmpty()) "Verbinde ChatGPT oder lade die Modelle beim API-Anbieter."
                            else "Keine passenden Modelle.")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked && (selected == null || offered.any { it == selected }) && selected.assignment() != saved,
                onClick = { choose(selected) }) { Text("Speichern") }
        },
        dismissButton = { TextButton(dismiss) { Text("Abbrechen") } })
}

@Composable
private fun ModelRow(label: String, checked: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(checked, role = Role.RadioButton, onClick = pick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(checked, onClick = null)
        Text(label, Modifier.padding(start = 10.dp))
    }
}
