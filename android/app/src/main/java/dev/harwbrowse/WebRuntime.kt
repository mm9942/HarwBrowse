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
    private val beforeLoad: (target: String?) -> Unit,
    private val onPreparationFailed:()->Unit={}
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

    private var dispatching=false
    private var pendingReload:Any?=null

    /** Abandon queued work before selecting a different document or view. */
    fun cancelPendingReload() { pendingReload=null }

    /** A reload is two UI turns, not native hook mutation during a reload.
     * retire() releases local authority and posts old hook removal first;
     * the queued dispatch installs a new generation only after that removal.
     * One exact current history entry, one native reload, no implicit retry. */
    fun enqueueReload(expectedAddress:String, retire:()->Unit, install:()->Unit,
                      enqueue:(()->Unit)->Boolean):Boolean {
        if(dispatching || pendingReload!=null)return false
        dispatching=true
        val ticket=Any()
        var retired=false
        var queued=false
        try {
            val url=target(Action.RELOAD,expectedAddress)?:return false
            if(!revoke() || target(Action.RELOAD,expectedAddress)!=url)return false
            pendingReload=ticket
            retired=true
            retire()
            if(pendingReload!==ticket)return false
            queued=enqueue run@{
                if(pendingReload!==ticket)return@run
                dispatching=true
                var sent=false
                try {
                    if(target(Action.RELOAD,expectedAddress)!=url)return@run
                    install()
                    if(pendingReload!==ticket || target(Action.RELOAD,expectedAddress)!=url)return@run
                    view.reload()
                    sent=true
                }catch(_:RuntimeException){
                    // No second command after a failed/ambiguous native dispatch.
                }finally{
                    if(pendingReload===ticket) {
                        pendingReload=null
                        if(!sent)runCatching(onPreparationFailed)
                    }
                    dispatching=false
                }
            }
            return queued
        }catch(_:RuntimeException){
            return false
        }finally{
            if(!queued && pendingReload===ticket){
                pendingReload=null
                if(retired)runCatching(onPreparationFailed)
            }
            dispatching=false
        }
    }

    fun run(action:Action,expectedAddress:String):Boolean {
        // A pre-load callback can synchronously re-enter the UI. Do not let a
        // nested native command mutate the same WebView transaction.
        if(dispatching || pendingReload!=null)return false
        dispatching=true
        var prepared=false
        var sent=false
        try {
            val url=target(action,expectedAddress)?:return false
            if(!revoke()||target(action,expectedAddress)!=url)return false
            prepared=true
            beforeLoad(if(action==Action.RELOAD)null else url)
            if(target(action,expectedAddress)!=url)return false
            if(action==Action.RELOAD)view.reload()else view.goBackOrForward(action.offset)
            sent=true
            return true
        }catch(_:RuntimeException){
            return false
        }finally{
            // If preparation retired the old document but the new command
            // could not be issued, report failure; never automatically replay.
            if(prepared&&!sent)runCatching(onPreparationFailed)
            dispatching=false
        }
    }
}
