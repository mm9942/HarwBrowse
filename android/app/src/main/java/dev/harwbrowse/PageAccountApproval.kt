package dev.harwbrowse

import dev.harwbrowse.account.AccountStatus
import dev.harwbrowse.account.LinkPhase

internal enum class PageRoleBlock(val notice: String) {
    Unsupported("Wähle ein API-Modell oder ChatGPT."),
    LocalUnavailable("Prüfe den API-Anbieter und die Modellzuordnung."),
    NotConnected("Verbinde ChatGPT und lade die Modelle."),
    Welcome("Bestätige zuerst die ChatGPT-Verbindung."),
    Preview("ChatGPT ist verbunden. Lade die Modellliste und prüfe die Freigabe."),
    Approval("Prüfe die Kontofreigabe in den Modelleinstellungen."),
    Expired("Die Anmeldung ist abgelaufen. Melde dich erneut an."),
    Account("Das gewählte Modell gehört zu einem anderen ChatGPT-Konto."),
    Catalogue("Das Modell fehlt in der aktuellen ChatGPT-Modellliste."),
    Changed("Konto oder Modellliste hat sich geändert. Öffne die Seitenprüfung erneut.")
}

/** The account owner can withdraw approval even while the transport still
 * has a valid catalogue. Pin both generations at page opening. The supplied
 * reader must access the live account StateFlow on every check, including IO. */
internal class PageAccountApproval(
    private val transport: () -> ChatGptStatus?,
    private val read: () -> AccountStatus?,
    private val clock: () -> Long,
    private val ownerKey: Any = read
) {
    val providerRevision = transport()?.revision
    private val revision = read()?.revision

    fun current(choice: HarwPageChoice) = block(choice, transport()) == null

    fun sameSession(other: PageAccountApproval?) = other != null && ownerKey === other.ownerKey && revision != null &&
        providerRevision != null && revision == other.revision && providerRevision == other.providerRevision

    private fun ownerBlock(choice: HarwPageChoice): PageRoleBlock? {
        if (choice.accountRef == null) return null
        val status = read() ?: return PageRoleBlock.NotConnected
        val now = clock()
        return when {
            status.revision != revision -> PageRoleBlock.Changed
            status.expired(now) -> PageRoleBlock.Expired
            status.phase != LinkPhase.Linked -> PageRoleBlock.NotConnected
            status.welcomePending -> PageRoleBlock.Welcome
            status.localPreviewOnly -> PageRoleBlock.Preview
            !status.eligible(now) -> PageRoleBlock.Approval
            status.accountRef != choice.accountRef -> PageRoleBlock.Account
            status.catalog(now).none { it.slug == choice.model } -> PageRoleBlock.Catalogue
            else -> null
        }
    }

    fun block(choice: HarwPageChoice, provider: ChatGptStatus?): PageRoleBlock? {
        if (choice.accountRef == null) return null
        ownerBlock(choice)?.let { return it }
        return when {
            provider == null -> PageRoleBlock.NotConnected
            provider.revision != providerRevision -> PageRoleBlock.Changed
            !provider.canTranslate -> PageRoleBlock.Approval
            provider.accountRef != choice.accountRef -> PageRoleBlock.Account
            !liveAnalysisAccount(listOf(choice), providerRevision, provider) -> PageRoleBlock.Catalogue
            else -> null
        }
    }

    fun accepts(routes: Collection<HarwPageChoice>, provider: ChatGptStatus?) =
        routes.all { block(it, provider) == null }
}

internal data class PageRoleOption(val choice: HarwPageChoice?, val blocked: PageRoleBlock?) {
    init { require(choice != null || blocked != null) }

    val label: String? get() = choice?.let {
        val provider = if (it.accountRef != null && it.provider == "chatgpt-plan") "ChatGPT" else it.provider
        "$provider · ${it.model}"
    }
}

/** An unavailable assignment stays selected until explicitly excluded for
 * this page. A missing entry means the role is disabled in the SDK. */
internal class PageRoleConfiguration(private val options: Map<PageAnalysisRole, PageRoleOption>) {
    val configured = options.keys.toSet()
    val executable = options.filterValues { it.blocked == null }.keys.toSet()
    operator fun get(role: PageAnalysisRole) = options[role]
    fun canPrepare(roles: Set<PageAnalysisRole>) = roles.all { it in executable }
    fun withinProjection(roles: Set<PageAnalysisRole>, visibleOnly:Boolean) =
        roles.all { role -> options[role]?.choice?.let { choice ->
            visibleOnly || (choice.accountRef==null && choice.provider!="chatgpt-plan")
        } == true }
    fun permitsExistingAutoRule() = configured.isEmpty()

    fun matches(roles: Set<PageAnalysisRole>, calls: List<AnalysisCall>) =
        canPrepare(roles) && calls.map { it.range.role }.toSet() == roles &&
            calls.all { options[it.range.role]?.choice == it.choice }

    fun recheck(approval: PageAccountApproval, provider: ChatGptStatus?): PageRoleConfiguration =
        PageRoleConfiguration(options.mapValues { (_, option) ->
            val choice = option.choice
            if (choice?.accountRef == null || option.blocked != null) option
            else option.copy(blocked = approval.block(choice, provider))
        })
}
