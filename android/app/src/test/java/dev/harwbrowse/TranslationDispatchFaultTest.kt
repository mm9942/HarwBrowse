package dev.harwbrowse

import org.junit.Test
import org.junit.Assert.*

class TranslationDispatchFaultTest {
    @Test fun exactNativeFailureCodesOnly() {
        assertEquals(TranslationDispatchFault.Timeout,TranslationDispatchFault.fromNativeDetail("Local app-model request timed out; no automatic retry"))
        assertEquals(TranslationDispatchFault.RequestFailed,TranslationDispatchFault.fromNativeDetail("Local app-model request failed; no automatic retry"))
        assertEquals(TranslationDispatchFault.InvalidJson,TranslationDispatchFault.fromNativeDetail("Invalid document translation response"))
        assertEquals(TranslationDispatchFault.RouteUnavailable,TranslationDispatchFault.fromNativeDetail("The selected local app-model route is unavailable or changed"))
        assertEquals(TranslationDispatchFault.Incomplete,TranslationDispatchFault.fromNativeDetail("Local app-model response incomplete"))
        assertEquals(TranslationDispatchFault.UsageMissing,TranslationDispatchFault.fromNativeDetail("Local app-model usage missing"))
        assertEquals(TranslationDispatchFault.OutputBudget,TranslationDispatchFault.fromNativeDetail("Local app-model output budget exceeded"))
        assertEquals(TranslationDispatchFault.Unknown,TranslationDispatchFault.fromNativeDetail("private:Token=123"))
        assertEquals(TranslationDispatchFault.Unknown,TranslationDispatchFault.fromNativeDetail("Invalid document translation response: private page data"))
        assertFalse(TranslationDispatchFault.Unknown.message.contains("private"))
    }
}
