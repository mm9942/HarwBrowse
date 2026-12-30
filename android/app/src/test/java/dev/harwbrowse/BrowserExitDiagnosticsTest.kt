package dev.harwbrowse

import android.app.ApplicationExitInfo
import org.junit.Test
import org.junit.Assert.*

class BrowserExitDiagnosticsTest {
    @Test fun exitReportDistinguishesNativeCrashFromRendererAndMemory() {
        assertEquals("Java/Kotlin-Absturz",BrowserExitDiagnostics.reason(ApplicationExitInfo.REASON_CRASH))
        assertEquals("Nativer Absturz",BrowserExitDiagnostics.reason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("Speicherdruck",BrowserExitDiagnostics.reason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("ANR",BrowserExitDiagnostics.reason(ApplicationExitInfo.REASON_ANR))
        assertTrue(BrowserExitDiagnostics.reason(-999).contains("-999"))
    }
}
