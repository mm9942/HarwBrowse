package dev.harwbrowse

import android.webkit.WebView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativePageSearchTest {
    private class RecordingView : WebView(RuntimeEnvironment.getApplication()) {
        var callback: WebView.FindListener? = null
        val queries = mutableListOf<String>()
        val steps = mutableListOf<Boolean>()
        override fun setFindListener(listener: WebView.FindListener?) { callback = listener }
        override fun clearMatches() {}
        override fun findAllAsync(find: String) { queries.add(find) }
        override fun findNext(forward: Boolean) { steps.add(forward) }
    }

    @Test fun repeatedTextDoesNotReviveEarlierListenerOrClosedSession() {
        val view = RecordingView()
        view.settings.javaScriptEnabled = false
        var active = true
        var displayed = 0 to 0
        val search = NativePageSearch(view, { active }) { index, count -> displayed = index to count }
        search.search("word")
        val old = checkNotNull(view.callback)
        search.search("other")
        search.search("word")
        old.onFindResultReceived(1, 2, true)
        val latest = checkNotNull(view.callback)
        latest.onFindResultReceived(0, 1, false)
        assertEquals(0 to 0, displayed)
        latest.onFindResultReceived(1, 3, true)
        assertEquals(2 to 3, displayed)
        search.next(false)
        active = false
        latest.onFindResultReceived(2, 3, true)
        search.next(true)
        search.close()
        active = true
        latest.onFindResultReceived(0, 4, true)
        search.search("late")
        assertNull(view.callback)
        assertEquals(2 to 3, displayed)
        assertEquals(listOf(false), view.steps)
        assertEquals(listOf("word", "other", "word"), view.queries)
        assertFalse(view.settings.javaScriptEnabled)
    }

    @Test fun oldDisposalAndStaleOpenCannotDetachTheNewListener() {
        val view = RecordingView()
        val first = EngineSlot("one", 1, 1)
        var current = first
        val host = NativePageSearch.Host(view) { current }
        val old = checkNotNull(host.open(first) { _, _ -> })
        old.search("first")
        val oldCallback = checkNotNull(view.callback)
        current = first.copy(epoch = 2)
        var count = 0
        val next = checkNotNull(host.open(current) { _, n -> count = n })
        next.search("next")
        val latest = checkNotNull(view.callback)
        old.close()
        assertNull(host.open(first) { _, _ -> })
        assertSame(latest, view.callback)
        oldCallback.onFindResultReceived(1, 5, true)
        latest.onFindResultReceived(0, 3, true)
        assertEquals(3, count)
        host.dispose()
        assertNull(view.callback)
        assertNull(host.open(current) { _, _ -> })
        latest.onFindResultReceived(0, 1, true)
        next.next(true)
        next.close()
        assertEquals(3, count)
        assertTrue(view.steps.isEmpty())
    }
}
