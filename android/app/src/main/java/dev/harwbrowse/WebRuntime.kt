package dev.harwbrowse

import android.webkit.WebSettings
import android.webkit.WebView

// Configure once on ordinary tabs. Never change the profile or reload during
// layout, keyboard insets, rotation, or a Compose recomposition.
internal fun WebSettings.configureReadingViewport() {
    useWideViewPort = true
    loadWithOverviewMode = false
    setSupportZoom(true)
    builtInZoomControls = true
    displayZoomControls = false
}

// UI thread, direct tabs only. A fresh command for each explicit user action.
// Native reload preserves the current history item and WebView's form handling.
internal class WebRuntime(
    private val view: WebView,
    private val scripts: Boolean,
    private val active: () -> Boolean,
    private val revoke: () -> Boolean,
    private val beforeLoad: (target: String?) -> Unit
) {
    enum class Action(val offset: Int) { BACK(-1), FORWARD(1), RELOAD(0) }

    private fun permitted(): Boolean = active() && !view.settings.blockNetworkLoads &&
        view.settings.javaScriptEnabled == scripts

    // Also check at the existing tryNavigate boundary, immediately before
    // loadUrl, so a profile change cannot silently enable scripts or networking.
    fun admits(url: String): Boolean = permitted() && allowsNavigation(false, url)

    private fun target(action: Action, expected: String): String? {
        if (!permitted() || view.url != expected) return null
        if (action == Action.RELOAD) return expected.takeIf { allowsNavigation(false, it) }
        val history = view.copyBackForwardList()
        if (history.currentIndex !in 0 until history.size) return null
        if (history.currentItem?.url != expected) return null
        val index = history.currentIndex + action.offset
        if (index !in 0 until history.size) return null
        return history.getItemAtIndex(index)?.url?.takeIf { allowsNavigation(false, it) }
    }

    fun run(action: Action, expectedAddress: String): Boolean = try {
        runGuarded(action,expectedAddress)
    } catch (_: RuntimeException) {
        false // Preparation and native command both fail closed; no replay.
    }

    private fun runGuarded(action:Action,expectedAddress:String):Boolean {
        val url = target(action, expectedAddress) ?: return false
        if (!revoke() || target(action, expectedAddress) != url) return false
        beforeLoad(if (action == Action.RELOAD) null else url)
        if (target(action, expectedAddress) != url) return false
        if (action == Action.RELOAD) view.reload() else view.goBackOrForward(action.offset)
        return true
    }
}
