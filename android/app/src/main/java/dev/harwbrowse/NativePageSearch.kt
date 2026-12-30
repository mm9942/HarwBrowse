package dev.harwbrowse

import android.webkit.WebView

// Scope to one WebView and EngineSlot. All operations run on its UI thread.
// The caller owns debounce and input state. This object retains no search text.
internal class NativePageSearch(
    private val view: WebView,
    private val current: () -> Boolean,
    private val result: (position: Int, count: Int) -> Unit
) {
    // The WebView has exactly one listener. Scope the host to the Tab, not
    // to the search bar, so delayed disposal cannot clear a newer listener.
    class Host(private val view: WebView, private val activeSlot: () -> EngineSlot?) {
        private var session: NativePageSearch? = null
        private var disposed = false

        fun open(slot: EngineSlot, report: (Int, Int) -> Unit): NativePageSearch? {
            if (disposed || activeSlot() != slot) return null
            reset()
            return NativePageSearch(view, { !disposed && activeSlot() == slot }, report).also { next ->
                next.detach = { if (session === next) session = null }
                session = next
            }
        }

        fun reset() { session?.close() }

        fun dispose() {
            disposed = true
            reset()
        }
        fun rendererGone() {
            disposed=true
            session?.abandon()
            session=null
        }
    }

    private var detach: (() -> Unit)? = null
    private var request: Any? = null
    private var closed = false
    private var hasMatches = false

    fun clear() {
        if (closed) return
        request = null
        hasMatches = false
        runCatching {view.setFindListener(null)}
        runCatching {view.clearMatches()}
    }

    fun search(term: String) {
        if (closed || !current()) return
        clear()
        result(0, 0)
        if (term.isBlank() || term.length > 160 || closed || !current()) return
        val ticket = Any()
        request = ticket
        try{
            view.setFindListener { index, count, done ->
                if(done&&request===ticket&&!closed&&current()){
                    hasMatches=count>0&&index in 0 until count
                    if(hasMatches)result(index+1,count)else result(0,0)
                }
            }
            // Successive findAllAsync calls cancel pending searches in WebView.
            view.findAllAsync(term)
        }catch(_:RuntimeException){request=null;hasMatches=false;result(0,0)}
    }

    fun next(forward: Boolean) {
        if (!closed && hasMatches && current()) runCatching {view.findNext(forward)}
    }

    private fun abandon() {closed=true;request=null;hasMatches=false;detach=null}

    // Close before WebView.destroy(); subsequent Compose disposal is harmless.
    fun close() {
        if (closed) return
        clear()
        closed = true
        detach?.invoke()
        detach = null
    }
}
