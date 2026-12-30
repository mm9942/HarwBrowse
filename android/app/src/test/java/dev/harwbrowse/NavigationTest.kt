package dev.harwbrowse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    @Test fun acceptsHttpsWithPathQueryAndFragment() {
        assertTrue(allowsNavigation(false, "https://example.invalid:8443/a?q=b#c"))
    }

    @Test fun rejectsUnsafeSchemesAndMalformedAddresses() {
        listOf("http://example.invalid", "javascript:void(0)", "file:///demo",
            "data:text/plain,hello", "intent://example.invalid", "https:///a",
            "https://host.invalid:65536", "https://bad host.invalid").forEach {
            assertFalse(it, allowsNavigation(false, it))
        }
    }

    @Test fun rejectsUserInfo() {
        assertFalse(allowsNavigation(false, "https://name@host.invalid/"))
    }

    @Test fun demoAllowsOnlyLocalFragments() {
        assertTrue(allowsNavigation(true, "https://fixture.invalid/#note"))
        listOf("https://fixture.invalid/path", "https://fixture.invalid.other.invalid/#note",
            "https://fixture.invalid@other.invalid/#note", "https://example.invalid/").forEach {
            assertFalse(it, allowsNavigation(true, it))
        }
    }
}

class DirectRouteTest {
    @Test fun onionNeverPassesAppOrResourcePolicy() {
        val authorities = listOf("onion", "X.ONiON", "a.b.onion.:8443", "a.onion..",
            "a。onion", "a．ＯＮＩＯＮ｡", "a.onion。", "xn--bcher-kva.onion",
            "a.\u200bonion", "x%2eonion", "x.%6Fnion", "x.onion%2e",
            "x.onion@safe.invalid", "safe.invalid@x.onion", "x.onion\\@safe.invalid")
        for (authority in authorities) {
            val url = "https://$authority/path"
            assertFalse(authority, allowsNavigation(false, url))
            assertFalse(authority, permitsResource(false, url))
        }
    }

    @Test fun redirectTargetsAreRecheckedWithoutFetching() {
        val base = java.net.URI("https://safe.invalid/")
        val target = base.resolve("//child.onion.:443/path").toString()
        assertFalse(allowsNavigation(false, target))
        assertFalse(permitsResource(false, target))
        assertTrue(permitsResource(false, "https://safe.invalid/.onion"))
        assertFalse(permitsResource(true, "https://safe.invalid/"))
    }

    @Test fun nativeOriginNeverIncludesPathOrCredentials() {
        org.junit.Assert.assertEquals("https://xn--bcher-kva.invalid:8443",
            directOrigin("https://XN--BCHER-KVA.invalid:8443/path?secret"))
        org.junit.Assert.assertNull(directOrigin("https://user@safe.invalid/"))
        assertTrue(allowsNavigation(false, "https://notonion.invalid/"))
    }
}
