package dev.harwbrowse

internal sealed interface NavigationResult {
    // The engine accepted the call. Only WebView callbacks can confirm a page commit.
    object Dispatched : NavigationResult

    enum class Refused(val message: String) : NavigationResult {
        STALE("Tab oder Seite hat sich geändert."),
        POLICY("Ziel blockiert. Nur zulässige HTTPS-Adressen können geöffnet werden."),
        WORKER_UNAVAILABLE("Offline · Worker-Schutz fehlt"),
        BUSY("Der Tab ist beschäftigt."),
        TAB_LIMIT("Acht Tabs sind bereits geöffnet."),
        ENGINE("Der Browser konnte den Ladevorgang nicht starten.")
    }
}

// One dispatcher per browser on the UI thread. Keep only the latest ticket,
// never the address. Invalidate on tab switches, disposal and history actions.
internal class NavigationDispatch {
    class Ticket internal constructor(internal val source: EngineSlot)

    private var pending: Ticket? = null

    fun begin(source: EngineSlot): Ticket = Ticket(source).also { pending = it }

    fun invalidate() { pending = null }

    // current must come from the live selected tab, or null if it was removed.
    // start synchronously opens a normal tab if requested and acknowledges loadUrl.
    fun submit(
        ticket: Ticket,
        current: EngineSlot?,
        value: String,
        networkReady: Boolean,
        busy: Boolean,
        needsNewTab: Boolean,
        tabCount: Int,
        start: (url: String, newTab: Boolean) -> Boolean
    ): NavigationResult {
        if (ticket !== pending) return NavigationResult.Refused.STALE
        pending = null
        if (ticket.source != current) return NavigationResult.Refused.STALE

        val url = if ("://" in value) value else "https://$value"
        if (!allowsNavigation(false, url)) return NavigationResult.Refused.POLICY
        if (!networkReady) return NavigationResult.Refused.WORKER_UNAVAILABLE
        if (busy) return NavigationResult.Refused.BUSY
        if (needsNewTab && tabCount >= 8) return NavigationResult.Refused.TAB_LIMIT

        return if (start(url, needsNewTab)) NavigationResult.Dispatched
        else NavigationResult.Refused.ENGINE
    }
}
