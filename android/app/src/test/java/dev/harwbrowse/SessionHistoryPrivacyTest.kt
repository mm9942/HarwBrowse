package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class SessionHistoryPrivacyTest {
    private val first = "https://a.invalid"
    private val second = "https://b.invalid"

    @Test fun forgettingOriginDropsItsCountAndInvalidatesOutstandingReads() {
        val history = OriginHistory()
        history.enabled = true
        repeat(2) { history.committed(first); history.committed(second) }
        val old = history.entries.generation
        history.entries.forget(first)
        assertEquals(listOf(second), history.frequent())
        assertFalse(history.entries.restore(old, listOf(first)))
        assertEquals(listOf(second), history.entries.toList())
        history.committed(first)
        assertEquals(listOf(second), history.frequent())
        assertTrue(history.enabled)
    }

    @Test fun clearStopsRecordingAndRejectsLateRestoreEvenIfListWasEmpty() {
        val history = OriginHistory()
        history.enabled = true
        val old = history.entries.generation
        history.clear()
        assertFalse(history.entries.restore(old, listOf(first)))
        history.committed(first)
        assertTrue(history.entries.isEmpty())
        val fresh = history.entries.generation
        assertFalse(history.entries.restore(fresh, listOf("$first/private")))
        assertTrue(history.entries.restore(fresh, listOf(first, second)))
        assertTrue(history.entries.restore(fresh, listOf(second)))
        assertEquals(listOf(first, second), history.entries.toList())
        assertTrue(history.frequent().isEmpty())
    }

    @Test fun delayedFavoriteLoadCannotUndoUserRemoval() {
        val favorites = mutableListOf(first, second)
        val before = favorites.toList()
        favorites.remove(first)
        assertFalse(restoreFavorites(favorites, before, listOf(first)))
        assertEquals(listOf(second), favorites)
        val fresh = favorites.toList()
        assertFalse(restoreFavorites(favorites, fresh, listOf("$first/private")))
        assertTrue(restoreFavorites(favorites, fresh, listOf(first, second)))
        assertEquals(listOf(second, first), favorites)
    }
}
