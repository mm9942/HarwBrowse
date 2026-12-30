package dev.harwbrowse

// One ordinary top-level document per WebView, UI thread only. This is for
// browser UI and history. A URL match never grants credentials or page access.
internal class DocumentLifecycle {
    private var closed = false
    private var displayUrl: String? = null
    private var awaitingFinish: String? = null
    private var pendingFragment: String? = null
    private var pendingTraversal: String? = null
    // Contiguous history positions actually observed in this document.
    // Do not retain a second browsing history of paths, queries or fragments.
    private var positions: IntRange? = null
    private var position = -1
    private var visible = false
    private var finished = false

    val ready: Boolean get() = visible && finished
    val origin: String? get() = if (visible) displayUrl?.let(::directOrigin) else null

    fun invalidate() {
        displayUrl = null
        awaitingFinish = null
        pendingFragment = null
        pendingTraversal = null
        positions = null
        position = -1
        visible = false
        finished = false
    }

    // Only the native back/forward path sets traversal. Ordinary typed loads
    // and reloads cannot inherit a previous History API entry's readiness.
    fun prepare(target: String?, traversal: Boolean = false) {
        val previous = displayUrl
        if (!ready || previous == null || target == null ||
            directOrigin(target) != origin) {
            invalidate()
            return
        }
        val fragment = previous != target && previous.substringBefore('#') == target.substringBefore('#')
        if (!fragment && (!traversal || position < 0)) {
            invalidate()
            return
        }
        displayUrl = null
        visible = false
        finished = false
        if (fragment) pendingFragment = target else pendingTraversal = target
    }

    fun start(url: String): Boolean {
        invalidate()
        if (closed || !allowsNavigation(false, url)) return false
        displayUrl = url
        awaitingFinish = url
        return true
    }

    // A non-null result is the one history entry for this document.
    fun commit(url: String, liveUrl: String?): String? {
        if (closed || visible || url != displayUrl || liveUrl != url) return null
        val admitted = directOrigin(url) ?: return null
        visible = true
        return admitted
    }

    // After commit, pushState can change the live URL before the provider
    // finishes the original load. Only accept that load or its live display URL.
    fun finish(url: String, liveUrl: String?): Boolean {
        if (closed || finished || displayUrl == null || liveUrl != displayUrl) return false
        if (url != displayUrl && (!visible || url != awaitingFinish)) return false
        awaitingFinish = null
        finished = true
        return true
    }

    private fun observe(index: Int) {
        val range = positions
        positions = when {
            index < 0 -> null
            range == null -> index..index
            index in range -> range
            index == position + 1 -> range.first..index
            else -> index..index
        }
        position = index
    }

    // A History API entry can advance without changing location.href. This
    // check runs before observe() replaces the previous native position.
    // A missing position during an active lease is not evidence of continuity.
    fun displacesCapture(url:String,liveUrl:String?,index:Int,leased:Boolean):Boolean {
        if(closed || !visible || liveUrl!=url || displayUrl==null) return false
        if(displayUrl!=url) return true
        return if(position<0 || index<0) leased else position!=index
    }

    // A same-document URL can be displayed with its existing origin. It
    // still needs a fresh, explicitly opened document to authorize capture.
    fun offersSeparateVisit(url:String,liveUrl:String?,committed:String?):Boolean =
        !closed && ready && committed==null && displayUrl==url && liveUrl==url &&
            directOrigin(url)==origin && origin!=null

    // History events never create a commit or restore a document grant.
    fun history(url: String, liveUrl: String?, index: Int = -1): Boolean {
        if (closed || liveUrl != url) return false
        if (pendingFragment == url || pendingTraversal == url) {
            if (pendingTraversal != null &&
                (positions?.contains(index) != true || kotlin.math.abs(index - position) != 1)) {
                invalidate()
                return false
            }
            pendingFragment = null
            pendingTraversal = null
            displayUrl = url
            visible = true
            finished = true
        } else {
            if (displayUrl == null) return false
            if (displayUrl != url && (!visible || directOrigin(url) != origin)) return false
            displayUrl = url
        }
        observe(index)
        return true
    }

    // A top-level failure is terminal until another onPageStarted.
    fun error(url: String): Boolean {
        if (url != displayUrl && url != awaitingFinish &&
            url != pendingFragment && url != pendingTraversal) return false
        invalidate()
        return true
    }

    fun close() {
        closed = true
        invalidate()
    }
}
