package dev.harwbrowse.account

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import dev.harwbrowse.siwc.SiwcStage

private object UnavailableOwner : TranslationAccountOwner {
    override val accounts = MutableStateFlow(emptyMap<TranslationProvider, AccountStatus>())
    override fun onForeground() = Unit
    override fun request(provider: TranslationProvider, revision: Long, action: AccountAction) = Unit
}

// Remember once above Settings and the article sheet. No persistence of grants or choices.
@Composable
internal fun rememberTranslationAccount(
    lifecycle: Lifecycle, owner: TranslationAccountOwner = UnavailableOwner
): TranslationAccount {
    val account = remember(owner, lifecycle) { TranslationAccount(owner) }
    DisposableEffect(account) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) owner.onForeground()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            account.detach()
        }
    }
    return account
}

@Composable
private fun TranslationAccount.currentStatus(route:TranslationProvider=provider): AccountStatus {
    val accounts by owner.accounts.collectAsState()
    val current = accounts[route] ?: AccountStatus()
    // Repaint even when the owner has emitted nothing since the last successful check.
    var expired by remember(route, current) { mutableStateOf(current.expired(SystemClock.elapsedRealtime())) }
    LaunchedEffect(route, current) {
        if (current.phase == LinkPhase.Linked && current.translationApproved && !expired) {
            delay((current.validUntilElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            expired = true
        }
    }
    return if (expired) current.copy(phase = LinkPhase.Expired) else current
}

@Composable
internal fun TranslationAccountSettings(account: TranslationAccount,commonCatalogue:Boolean=false) {
    val provider = if(commonCatalogue) TranslationProvider.ChatGPT else account.provider
    val status = account.currentStatus(provider)
    val now = SystemClock.elapsedRealtime()
    fun allowed(action: AccountAction) = status.allows(provider, action, now)
    fun act(action: AccountAction) = account.request(provider, status.revision, action)
    var confirm by remember(provider, status.revision) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if(!commonCatalogue) {
            Text("Seitenübersetzung", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            ProviderList(account, status.canChangeProvider)
            HorizontalDivider()
        }
        Text(provider.label, style = MaterialTheme.typography.titleSmall)
        if(provider==TranslationProvider.OpenAiApi) {
            Text("Eigener Zugang für die direkte Seitenübersetzung. Die Abrechnung erfolgt über das gewählte API-Projekt.")
            return@Column
        }
        Text(status.description(provider, now))
        status.signInStage?.let { stage ->
            val label = when (stage) {
                SiwcStage.Starting -> "Anmeldedienst wird gestartet"
                SiwcStage.ListenerReady -> "Lokaler Rückruf-Port ist bereit"
                SiwcStage.BrowserOpened -> "Browser geöffnet · warte auf Freigabe und Rückruf"
                SiwcStage.CallbackReceived -> "Rückruf empfangen · tausche Code aus"
                SiwcStage.CodeExchanged -> "Token empfangen · prüfe Typ, Laufzeit und Rechte"
                SiwcStage.TokenEnvelopeVerified -> "Tokenformat und Rechte bestätigt · lade Signaturschlüssel"
                SiwcStage.SigningKeysLoaded -> "Signaturschlüssel geladen · prüfe Zugriffstoken"
                SiwcStage.AccessTokenVerified -> "Zugriffstoken bestätigt · prüfe Identität"
                SiwcStage.IdentityVerified -> "Identität und Rechte geprüft · speichere verschlüsselt"
                SiwcStage.Stored -> "Anmeldung verschlüsselt gespeichert"
            }
            Text("OAuth · $label", style = MaterialTheme.typography.bodySmall)
            if (status.rejectedCallbacks > 0) Text("Nicht akzeptierte Rückrufe: ${status.rejectedCallbacks}",
                style = MaterialTheme.typography.bodySmall)
        }
        if (provider == TranslationProvider.ChatGPT) {
            Text("Chat und freigegebene Übersetzungen nutzen deinen ChatGPT-Tarif oder dein Guthaben.",
                style = MaterialTheme.typography.bodySmall)
        }
        if ((status.phase == LinkPhase.Checking && status.issue == null) || status.phase == LinkPhase.Verifying ||
            status.phase == LinkPhase.Disconnecting) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.phase == LinkPhase.Unavailable || status.phase == LinkPhase.SignedOut ||
            status.phase == LinkPhase.Revoked ||
            status.expired(now) || (status.phase == LinkPhase.Linked && !status.translationApproved && !status.localPreviewOnly)) {
            Button({ act(AccountAction.Connect) }, Modifier.fillMaxWidth(), enabled = allowed(AccountAction.Connect)) {
                Text(when {
                    status.expired(now) -> "Erneut anmelden"
                    provider == TranslationProvider.ChatGPT -> "Mit ChatGPT verbinden"
                    provider == TranslationProvider.HarwUia || provider == TranslationProvider.HarwHost -> "Mit Harw verbinden"
                    else -> "API-Zugang einrichten"
                })
            }
        }
        if (allowed(AccountAction.Cancel)) TextButton({ act(AccountAction.Cancel) }) { Text("Anmeldung abbrechen") }
        if (allowed(AccountAction.Check)) OutlinedButton({ act(AccountAction.Check) }) { Text("Verbindung prüfen") }
        if (allowed(AccountAction.ManageUsage)) {
            if (status.issue == AccountIssue.LimitReached) {
                Button({ act(AccountAction.ManageUsage) }) { Text("Nutzung verwalten") }
            } else {
                TextButton({ act(AccountAction.ManageUsage) }) { Text("Nutzung verwalten") }
            }
        }
        if (allowed(AccountAction.Discover)) {
            OutlinedButton({ act(AccountAction.Discover) }) {
                Text(when {
                    status.issue == AccountIssue.DiscoveryFailed -> "Modellliste erneut laden"
                    status.models.isEmpty() -> "Modelle laden"
                    else -> "Modelle aktualisieren"
                })
            }
            if(!commonCatalogue)ModelList(account, status)
        }
        if (allowed(AccountAction.SwitchAccount)) TextButton({ act(AccountAction.SwitchAccount) }) {
            Text("Anderes Konto wählen")
        }
        if (allowed(AccountAction.Disconnect)) TextButton({ confirm = true }) { Text("Verbindung trennen") }
    }
    if (confirm && allowed(AccountAction.Disconnect)) {
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Verbindung zu ${provider.label} trennen?") },
            text = { Text(if(commonCatalogue)"Die Verbindung wird lokal entfernt. Gespeicherte Modellreferenzen sind ohne das verifizierte Konto nicht ausführbar."
                else "Die Modellauswahl für dieses Konto wird aufgehoben.") },
            confirmButton = { TextButton({ confirm = false; act(AccountAction.Disconnect) }) { Text("Trennen") } },
            dismissButton = { TextButton({ confirm = false }) { Text("Abbrechen") } })
    } else if (allowed(AccountAction.DismissWelcome)) {
        AlertDialog(onDismissRequest = { act(AccountAction.DismissWelcome) },
            title = { Text("ChatGPT verbunden") },
            text = { Text(if (status.localPreviewOnly) "Die Modellliste ist noch nicht bestätigt. Der Seitenversand ist gesperrt."
                else "Freigegebene Anfragen nutzen deinen ChatGPT-Tarif. In den ChatGPT-Einstellungen kannst du deine Nutzung verwalten.") },
            confirmButton = { TextButton({ act(AccountAction.DismissWelcome) }) { Text("Weiter") } })
    }
}

/** A page route is a session preference, not an account action. Displaying
 * a settings screen never starts sign-in, selects a model, or sends text. */
@Composable
internal fun PageRoutePicker(defaults:dev.harwbrowse.DirectDefaults, account:TranslationAccount,
                             onChange:()->Unit) {
    val state=account.currentStatus(TranslationProvider.ChatGPT)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        dev.harwbrowse.PageProviderRoute.entries.forEach { route ->
            ChoiceRow(route.label,defaults.route==route,state.canChangeProvider) {
                if(defaults.route!=route) {
                    if(route==dev.harwbrowse.PageProviderRoute.Account)account.select(TranslationProvider.ChatGPT)
                    if(route!=dev.harwbrowse.PageProviderRoute.Account || account.provider==TranslationProvider.ChatGPT) {
                        account.owner.invalidateReview()
                        onChange()
                        defaults.select(route)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccountPageSettings(account:TranslationAccount) {
    TranslationAccountSettings(account,commonCatalogue=true)
    val status=account.currentStatus(TranslationProvider.ChatGPT)
    if(account.provider==TranslationProvider.ChatGPT) ModelList(account,status)
}

/** One common role catalogue. The owner supplies only verified model IDs and
 * the device-local opaque account alias; no external credentials cross the SDK. */
@Composable
internal fun BrowserProviderSettings(account:TranslationAccount) {
    val state=account.currentStatus(TranslationProvider.ChatGPT)
    var runtime by remember {mutableStateOf<Boolean?>(null)}
    LaunchedEffect(Unit){runtime=dev.harwbrowse.HarwPageProvider.runtimeAvailable()}
    @Composable fun accountContent() {
        Card(Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                TranslationAccountSettings(account,commonCatalogue=true)
            }
        }
    }
    when(runtime) {
        true -> {
            accountContent()
            BrowserRoleSettings(account.owner, state)
        }
        null -> Text("Harwness-Schnittstelle wird geprüft …")
        false -> {
            Text("Harwness ist auf diesem Gerät nicht verfügbar. Über diese Verbindung kann nichts gesendet werden.",
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            accountContent()
        }
    }
}

// Observe grant changes in the caller's review/submit button too. Always recheck
// isCurrent(reviewed) and the native authorization at dispatch and before apply.
@Composable
internal fun currentTranslationChoice(account: TranslationAccount): TranslationChoice? {
    val status = account.currentStatus()
    return account.choiceOrNull()?.takeIf { it.revision == status.revision && !status.expired(SystemClock.elapsedRealtime()) }
}

// Render before page review. No Dialog or Popup here: losing window focus revokes
// the article permit. The caller must revoke and close the sheet before Settings.
@Composable
internal fun CompactTranslationRoute(
    account: TranslationAccount, enabled: Boolean, openSettings: () -> Unit
) {
    val status = account.currentStatus()
    val choice = account.previewChoiceOrNull()?.takeIf { it.revision == status.revision }
    val modelName = status.catalog(SystemClock.elapsedRealtime()).firstOrNull { it.slug == choice?.model }?.displayName
    var expanded by remember(account, enabled) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        OutlinedButton({ expanded = !expanded }, Modifier.fillMaxWidth(), enabled = enabled) {
            Text("${account.provider.label} · ${modelName ?: "Modell wählen"} ${if (expanded) "▴" else "▾"}")
        }
        if (expanded) {
            ProviderList(account, status.canChangeProvider)
            ModelList(account, status) { expanded = false }
        }
        if (choice == null) Text(status.description(account.provider, SystemClock.elapsedRealtime()),
            style = MaterialTheme.typography.bodySmall)
        if (choice != null) {
            val usage = when {
                status.localPreviewOnly -> " · Modellliste noch nicht bestätigt"
                choice.provider == TranslationProvider.ChatGPT -> " · Nutzt deinen ChatGPT-Tarif"
                else -> ""
            }
            Text("Konto ${choice.accountNumber}$usage", style = MaterialTheme.typography.bodySmall)
        }
        if (choice == null || expanded || choice.provider == TranslationProvider.ChatGPT) {
            TextButton(openSettings, enabled = enabled) {
                Text(if (account.provider == TranslationProvider.ChatGPT) "Konto und Nutzung" else "Zugang verwalten")
            }
        }
    }
}

@Composable
private fun ProviderList(account: TranslationAccount, enabled: Boolean) {
    Column(Modifier.selectableGroup()) {
        TranslationProvider.entries.forEach { route ->
            ChoiceRow(route.label, route == account.provider, enabled) { account.select(route) }
        }
    }
}

@Composable
private fun ModelList(account: TranslationAccount, status: AccountStatus, chosen: () -> Unit = {}) {
    val provider = account.provider
    val models = status.catalog(SystemClock.elapsedRealtime())
    if (models.isEmpty()) return
    var query by remember(provider, status.revision) { mutableStateOf("") }
    var limit by remember(provider, status.revision, query) { mutableIntStateOf(6) }
    if (models.size > 6) {
        OutlinedTextField(query, { query = it.take(128) }, Modifier.fillMaxWidth(),
            label = { Text("Modell suchen") }, singleLine = true)
    }
    val picked = account.previewChoiceOrNull()?.model
    val matches = models.filter {
        it.displayName.contains(query.trim(), ignoreCase = true) || it.slug.contains(query.trim(), ignoreCase = true)
    }
    if (matches.isEmpty()) Text("Kein passendes Modell")
    Column(Modifier.selectableGroup()) {
        matches.take(limit).forEach { model ->
            val label = if (model.displayName == model.slug) model.slug else "${model.displayName} · ${model.slug}"
            ChoiceRow(label, picked == model.slug) {
                if (account.selectModel(provider, status.revision, model.slug)) chosen()
            }
        }
    }
    if (matches.size > limit) TextButton({ limit += 6 }) { Text("Weitere Modelle") }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, enabled: Boolean = true, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = select),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

private fun AccountStatus.description(provider: TranslationProvider, now: Long): String {
    if (issue == null && expired(now)) return "Sitzung abgelaufen. Bitte erneut anmelden."
    return when (issue) {
        AccountIssue.Cancelled -> "Anmeldung abgebrochen."
        AccountIssue.SignInPending -> "Eine frühere Anmeldung läuft noch. Prüfe danach die Verbindung."
        AccountIssue.Denied -> "Zugriff nicht freigegeben."
        AccountIssue.NoBrowser -> "Kein unterstützter Browser für die Anmeldung verfügbar."
        AccountIssue.ListenerFailed -> "Der lokale Anmeldedienst oder Rückruf-Port konnte nicht starten."
        AccountIssue.Timeout -> "Keine Rückmeldung vom Anmeldebrowser innerhalb von 5 Minuten. Bitte neue Anmeldung starten."
        AccountIssue.WrongAccount -> "Das gewählte Konto stimmt nicht mit der Verbindung überein."
        AccountIssue.InvalidResponse -> "Die Anmeldung konnte nicht bestätigt werden."
        AccountIssue.Offline -> "Verbindung nicht erreichbar."
        AccountIssue.DiscoveryFailed -> "Keine freigegebenen Modelle erhalten. Du kannst die Liste erneut laden."
        AccountIssue.LocalSignOut -> "Lokal abgemeldet. Widerruf bei ChatGPT nicht bestätigt."
        AccountIssue.DisconnectFailed -> "Trennung nicht bestätigt. Bitte Verbindung prüfen."
        AccountIssue.LimitReached -> "Nutzungslimit erreicht."
        null -> when (phase) {
            LinkPhase.Unavailable -> "Für diese App ist der Zugang zu ${provider.label} noch nicht eingerichtet."
            LinkPhase.Checking -> "Verbindung wird geprüft …"
            LinkPhase.SignedOut -> if (canConnect) "Nicht verbunden." else "Anmeldung für diese App nicht freigegeben."
            LinkPhase.Revoked -> "Zugriff widerrufen. Bitte erneut anmelden."
            LinkPhase.InBrowser -> "Anmeldung im Browser abschließen."
            LinkPhase.Verifying -> "Anmeldung wird geprüft …"
            LinkPhase.Expired -> "Sitzung abgelaufen."
            LinkPhase.Disconnecting -> "Verbindung wird getrennt …"
            LinkPhase.Linked -> when {
                welcomePending -> "Verbindung in den Einstellungen bestätigen."
                localPreviewOnly -> "Konto $accountNumber · Modellliste noch nicht bestätigt"
                !eligible(now) -> "Verbunden. Keine Freigabe für Seitenübersetzungen."
                catalog(now).isEmpty() -> "Konto ${accountNumber} · Noch kein freigegebenes Modell geladen."
                else -> "Konto ${accountNumber} · Verbunden"
            }
        }
    }
}
