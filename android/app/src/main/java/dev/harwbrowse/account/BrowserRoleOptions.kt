package dev.harwbrowse.account

import dev.harw.mobile.AppProviderRole
import dev.harwbrowse.HarwPageChoice

/** Browser capabilities only. Host defaults, UIA and on-device GGUF have no
 * reviewed execution path in the current Browser SDK adapter. */
internal fun AppProviderRole.supported(analysis: Boolean): Boolean = when (this) {
    AppProviderRole.CHAT, AppProviderRole.TRANSLATION -> true
    AppProviderRole.TERMINOLOGY, AppProviderRole.CONTINUITY, AppProviderRole.VERIFICATION -> analysis
}

internal val AppProviderRole.title: String get() = when (this) {
    AppProviderRole.CHAT -> "Chat"
    AppProviderRole.TRANSLATION -> "Übersetzung"
    AppProviderRole.TERMINOLOGY -> "Begriffe und Namen"
    AppProviderRole.CONTINUITY -> "Beziehungen"
    AppProviderRole.VERIFICATION -> "Überprüfung"
}

internal const val PLAN_PROVIDER = "chatgpt-plan"

internal val HarwPageChoice.providerLabel: String get() =
    if (provider == PLAN_PROVIDER && accountRef != null) "ChatGPT" else provider

/** The account snapshot and the provider's live catalogue must agree. Call
 * on Main, including when the picker submits a choice from an older frame. */
internal fun TranslationAccountOwner.planChoices(snapshot: AccountStatus, now: Long): List<HarwPageChoice> {
    val route = TranslationProvider.ChatGPT
    val ref = snapshot.accountRef ?: return emptyList()
    val number = snapshot.accountNumber ?: return emptyList()
    if (accounts.value[route] !== snapshot || !snapshot.eligible(now) || snapshot.localPreviewOnly ||
        !ref.matches(Regex("[a-f0-9]{64}"))) return emptyList()
    return snapshot.catalog(now).mapNotNull { model ->
        val choice = TranslationChoice(route, snapshot.revision, model.slug, number)
        if (isLive(choice)) HarwPageChoice(PLAN_PROVIDER, model.slug, ref) else null
    }
}

internal fun String.safeRoleModel(): Boolean = length in 1..256 && !startsWith("sk-", true) &&
    none { it.isWhitespace() || it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

/** Discovery in the native SDK merges stored/manual IDs. Its role catalogue
 * alone cannot establish current membership. Keep only the intersection of
 * enabled, keyed API routes and the current verified discovery response. */
internal class ApiRoleOptions(
    val provider: String, private val enabled: Boolean, private val keyed: Boolean,
    stored: List<String>, discovered: List<String>?
) {
    private val checked = discovered != null
    val choices: List<HarwPageChoice> = if (!enabled || !keyed || provider == PLAN_PROVIDER) emptyList()
        else discovered.orEmpty().distinct().filter { id ->
            id in stored && id.safeRoleModel()
        }.map { HarwPageChoice(provider, it) }

    fun reason(choice: HarwPageChoice? = null): String? = when {
        provider == PLAN_PROVIDER -> "Dieser Anbietername ist für ChatGPT reserviert."
        !enabled -> "Der API-Anbieter ist deaktiviert."
        !keyed -> "Hinterlege zuerst einen API-Schlüssel."
        !checked -> "Lade die Modellliste, um die Auswahl zu prüfen."
        choices.isEmpty() -> "Keine passenden Modelle in der geladenen Liste."
        choice != null && choice !in choices -> "Das gespeicherte Modell fehlt in der geladenen Liste."
        else -> null
    }
}

internal fun savedModelProblem(
    choice: HarwPageChoice, account: AccountStatus, plan: List<HarwPageChoice>,
    apis: List<ApiRoleOptions>, now: Long
): String? {
    if (choice.accountRef == null) {
        val api = apis.firstOrNull { it.provider == choice.provider } ?: return "API-Anbieter fehlt oder wird nicht unterstützt."
        return api.reason(choice)
    }
    return when {
        choice.provider != PLAN_PROVIDER -> "Dieser externe Anbieter wird nicht unterstützt."
        account.expired(now) -> "Melde dich erneut bei ChatGPT an."
        account.welcomePending -> "Bestätige zuerst die ChatGPT-Verbindung."
        account.issue == AccountIssue.DiscoveryFailed -> "Lade die ChatGPT-Modellliste erneut."
        !account.eligible(now) || account.localPreviewOnly -> "Prüfe die ChatGPT-Verbindung und die Modellfreigabe."
        account.accountRef != choice.accountRef -> "Zuordnung für ein anderes ChatGPT-Konto."
        choice !in plan -> "Dieses Modell ist für das aktuelle Konto nicht bestätigt."
        else -> null
    }
}
