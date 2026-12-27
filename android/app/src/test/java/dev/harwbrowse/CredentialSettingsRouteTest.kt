package dev.harwbrowse

import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test

class CredentialSettingsRouteTest {
    @Test fun systemAccountSettingsFirstWithoutProviderEnrollment() {
        val visited=mutableListOf<String>()
        assertTrue(openCredentialSettings { visited.add(it);true })
        assertEquals(listOf(Settings.ACTION_SYNC_SETTINGS),visited)
    }

    @Test fun unavailableAccountSettingsFallsBackToGeneralSettingsOnly() {
        val visited=mutableListOf<String>()
        assertTrue(openCredentialSettings { visited.add(it);it==Settings.ACTION_SETTINGS })
        assertEquals(listOf(Settings.ACTION_SYNC_SETTINGS,Settings.ACTION_SETTINGS),visited)
        assertFalse(openCredentialSettings { false })
    }
}
