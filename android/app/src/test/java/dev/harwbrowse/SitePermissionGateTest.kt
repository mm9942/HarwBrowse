package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class SitePermissionGateTest {
    @Test fun acceptsOnlyDnsHostAndOptionalValidPort() {
        assertEquals("https://shop.example", PrivacySite.parse("Shop.Example:443")?.origin)
        assertEquals("shop.example", PrivacySite.parse("shop.example:8443")?.host)
        for (bad in listOf("", "localhost", "example.com.", "auth@shop.example",
            "https://shop.example", "shop.example/#token", "shop.example?secret",
            "shop.example:0", "shop.example:65536", "127.0.0.1", "hidden.onion",
            "shop.example\n", "shop.example:80:90", ".example", "foo..example",
            "a".repeat(64) + ".example")) assertNull(bad, PrivacySite.parse(bad))
    }

    @Test fun revokesOnlyExactOriginAndRequiresNegativeReadback() {
        val site = PrivacySite.parse("shop.example:8443")!!
        for (allowed in listOf(false, true, null)) {
            val calls = mutableListOf<String>()
            val gate = SitePermissionGate(
                clear = { calls.add("clear $it") },
                read = { origin, finish -> calls.add("read $origin"); finish(allowed) }
            )
            var confirmed: Boolean? = null
            gate.revokeLocation(site) { confirmed = it }
            assertEquals(allowed == false, confirmed)
            assertEquals(listOf("clear https://shop.example:8443", "read https://shop.example:8443"), calls)
        }
    }
}
