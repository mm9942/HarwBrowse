package dev.harwbrowse

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DirectModelCatalogTest {
    @Test fun exactIdsPreserveCatalogOrderAndNoCredentialValues() {
        val key = "sk-fixture-only"
        val payload = """{"object":"list","data":[{"id":"gpt-4.1-mini-2025-04-14"},{"id":"gpt-4.1"},{"id":"gpt-4.1"},{"id":"$key"},{"id":"bad model"}]}"""
        check(DirectModelCatalog.parse(payload, key) == listOf("gpt-4.1-mini-2025-04-14", "gpt-4.1"))
    }

    @Test fun rejectsMalformedTruncatedOrDuplicateObjects() {
        val key = "sk-fixture-only"
        for (invalid in listOf(
            """{"object":"list","data":[{"id":"a","id":"b"}]}""",
            """{"object":"list","data":[{"id":"a"}]}{}""",
            """{"object":"list","data":[{"id":123}]}""",
            """{"object":"error","data":[]}"""
        )) check(runCatching { DirectModelCatalog.parse(invalid, key) }.isFailure)
    }

    @Test fun noRequestUntilExplicitValidKeyAndStaleResultsCannotBeAccepted() {
        var calls = 0
        val transport: (String) -> String = {
            calls++
            """{"object":"list","data":[{"id":"model-1"}]}"""
        }
        check(runCatching { DirectModelCatalog.fetch("", transport) }.isFailure && calls == 0)
        val rows = DirectModelCatalog.fetch("sk-fixture-only", transport)
        check(rows == listOf("model-1") && calls == 1)
        check(!DirectModelCatalog.current("sk-fixture-only", "sk-new-key", true))
        check(!DirectModelCatalog.current("sk-fixture-only", "sk-fixture-only", false))
        check(DirectModelCatalog.current("sk-fixture-only", "sk-fixture-only", true))
    }
}
