package dev.harwbrowse

import dev.harwbrowse.CredentialStatus.*
import dev.harwbrowse.SiteCredential.*
import org.junit.Assert.*
import org.junit.Test

class SiteCredentialBrokerTest {
    private val site = "https://shop.example"
    private val page = "$site/login?ignored=yes"
    private var live: String? = site
    private var probeFailure = false
    private var canReset = true
    private var throwsOnReset = false

    private val platform = object : CredentialPlatform {
        override fun liveOrigin() = if (probeFailure) throw SecurityException() else live
        override fun disable(): Boolean {
            if (throwsOnReset) throw SecurityException()
            return canReset
        }
    }
    private val broker = SiteCredentialBroker(platform)

    @Test fun nativeProviderRouteRequiresExplicitCurrentDocumentAndRevokes() {
        var enabled:SiteCredential?=null
        val native=SiteCredentialBroker(object:CredentialPlatform {
            override fun liveOrigin()=live
            override fun disable():Boolean {enabled=null;return true}
            override fun enable(kind:SiteCredential):CredentialStatus {
                enabled=kind
                return if(kind==AUTOFILL) AUTOFILL_ENABLED else PASSKEY_ENABLED
            }
        })
        assertNull(native.prompt(AUTOFILL))
        assertNull(native.commit(page))
        val first=native.prompt(AUTOFILL)!!
        assertEquals(AUTOFILL_ENABLED,native.respond(first,true))
        assertEquals(AUTOFILL,native.active)
        assertEquals(AUTOFILL,enabled)
        assertEquals(EXPIRED,native.respond(first,true))
        native.invalidate()
        assertNull(native.active)
        assertNull(enabled)
        native.commit(page)
        val second=native.prompt(PASSKEY)!!
        live="https://other.example"
        assertEquals(BLOCKED,native.respond(second,true))
        assertNull(enabled)
        live=site
        native.commit(page)
        assertEquals(PASSKEY_ENABLED,native.respond(native.prompt(PASSKEY)!!,true))
        native.commit(page)
        assertNull(native.active)
        assertNull(enabled)
    }

    @Test fun lostRendererRetiresCredentialAuthorityWithoutCallingDeadPlatform() {
        broker.commit(page)
        val pending=broker.prompt(PASSKEY)!!
        throwsOnReset=true
        broker.rendererGone()
        assertNull(broker.active)
        assertEquals(EXPIRED,broker.respond(pending,true))
        assertNull(broker.close())
    }

    @Test fun originUsesAuthorityOnly() {
        assertEquals(site, credentialOrigin("HTTPS://SHOP.EXAMPLE:443/a?secret#fragment"))
        assertEquals("$site:8443", credentialOrigin("$site:8443/path"))
        listOf(null, "http://shop.example", "file:///secret", "about:blank",
            "https://shop.example@evil.example", "https://shop.example%2f.evil.example",
            "$site:0", "$site:65536", "$site:", "$site.", "https://127.0.0.1",
            "https://localhost", "https://hidden.onion").forEach { assertNull(it, credentialOrigin(it)) }
    }

    @Test fun refusalAndReplayNeverReachProvider() {
        assertNull(broker.prompt(AUTOFILL))
        assertNull(broker.commit(page))
        val request = broker.prompt(AUTOFILL)!!
        assertEquals(site, request.origin)
        assertEquals(DENIED, broker.respond(request, false))
        assertEquals(EXPIRED, broker.respond(request, true))
    }

    @Test fun promptsDoNotTransferAcrossTabsKindsOrReloads() {
        broker.commit(page)
        val old = broker.prompt(AUTOFILL)!!
        val current = broker.prompt(PASSKEY)!!
        val other = SiteCredentialBroker(platform)
        other.commit(page)
        assertEquals(EXPIRED, other.respond(current, true))
        assertEquals(EXPIRED, broker.respond(old, true))
        assertEquals(EXPIRED, broker.respond(CredentialPrompt(site, PASSKEY), true))
        broker.commit(page)
        assertEquals(EXPIRED, broker.respond(current, true))
    }

    @Test fun originAndForegroundRecheckedAtConfirmation() {
        for (replacement in listOf(null, "$site:8443", "https://sub.shop.example")) {
            live = site
            broker.commit(page)
            val request = broker.prompt(AUTOFILL)!!
            live = replacement
            assertEquals(BLOCKED, broker.respond(request, true))
            assertEquals(BLOCKED, broker.commit(page))
            assertNull(broker.prompt(PASSKEY))
        }
    }

    @Test fun sameTopLevelSiteCannotProveCrossFrameFieldOwnerOrRp() {
        assertNull(broker.commit(page))
        // A child frame can change without any change in the only trusted input.
        assertEquals(FRAME_UNVERIFIED, broker.status(AUTOFILL))
        assertEquals(RP_UNVERIFIED, broker.status(PASSKEY))
        val form = broker.prompt(AUTOFILL)!!
        assertEquals(FRAME_UNVERIFIED, broker.respond(form, true))
        assertEquals(EXPIRED, broker.respond(form, true))
        assertEquals(RP_UNVERIFIED, broker.respond(broker.prompt(PASSKEY)!!, true))
    }

    @Test fun lateConfirmationAfterRevocationOrDisposalExpires() {
        broker.commit(page)
        val waiting = broker.prompt(AUTOFILL)!!
        broker.invalidate()
        assertEquals(BLOCKED, broker.status(AUTOFILL))
        broker.commit(page)
        assertEquals(EXPIRED, broker.respond(waiting, true))
        val closing = broker.prompt(PASSKEY)!!
        broker.close()
        assertEquals(EXPIRED, broker.respond(closing, true))
        assertEquals(BLOCKED, broker.commit(page))
        assertNull(broker.prompt(PASSKEY))
    }

    @Test fun returningToTabCannotRevivePromptAfterFocusLoss() {
        broker.commit(page)
        val waiting = broker.prompt(PASSKEY)!!
        live = null
        assertEquals(BLOCKED, broker.status(PASSKEY))
        live = site
        assertEquals(EXPIRED, broker.respond(waiting, true))
        assertNull(broker.prompt(PASSKEY))
    }

    @Test fun failedResetPermanentlyQuarantinesView() {
        broker.commit(page)
        val waiting = broker.prompt(PASSKEY)!!
        canReset = false
        assertEquals(DISCARD_VIEW, broker.invalidate())
        canReset = true
        assertEquals(DISCARD_VIEW, broker.respond(waiting, true))
        assertEquals(DISCARD_VIEW, broker.commit(page))
        assertNull(broker.prompt(PASSKEY))
    }

    @Test fun platformExceptionDuringConfirmationFailsClosed() {
        broker.commit(page)
        val waiting = broker.prompt(AUTOFILL)!!
        throwsOnReset = true
        assertEquals(DISCARD_VIEW, broker.respond(waiting, true))
        assertEquals(DISCARD_VIEW, broker.status(AUTOFILL))
        assertNull(broker.prompt(AUTOFILL))
    }

    @Test fun failingOriginProbeInvalidatesPendingConsent() {
        probeFailure = true
        assertEquals(BLOCKED, broker.commit(page))
        probeFailure = false
        assertNull(broker.commit(page))
        val old = broker.prompt(AUTOFILL)!!
        probeFailure = true
        assertEquals(BLOCKED, broker.respond(old, true))
        probeFailure = false
        assertEquals(EXPIRED, broker.respond(old, true))
        assertNull(broker.prompt(PASSKEY))
    }
    @Test fun automaticDefaultsEnableBothAndNeverRearmAfterNavigationWithoutCommit() {
        val enabled=mutableSetOf<SiteCredential>()
        var resets=0
        val native=SiteCredentialBroker(object:CredentialPlatform {
            override fun liveOrigin()=live
            override fun disable():Boolean {enabled.clear();resets++;return true}
            override fun enable(kind:SiteCredential):CredentialStatus {
                enabled.add(kind)
                return if(kind==AUTOFILL)AUTOFILL_ENABLED else PASSKEY_ENABLED
            }
        })
        assertEquals(BLOCKED,native.applyDefaults(page,CredentialPreferences(),false))
        assertTrue(enabled.isEmpty())
        assertNull(native.applyDefaults(page,CredentialPreferences(),true))
        assertEquals(setOf(AUTOFILL,PASSKEY),enabled)
        val before=resets
        assertNull(native.applyDefaults(page,CredentialPreferences(),true))
        assertEquals(before,resets)
        assertNull(native.applyDefaults(page,CredentialPreferences(autofill=false),true))
        assertEquals(setOf(PASSKEY),enabled)
        native.invalidate()
        assertTrue(enabled.isEmpty())
        live="https://other.example"
        assertEquals(BLOCKED,native.applyDefaults(page,CredentialPreferences(),true))
    }

    @Test fun defaultUnsupportedRoleDoesNotDisableOtherRoleOrLeavePartialUnsafeState() {
        val enabled=mutableSetOf<SiteCredential>()
        val native=SiteCredentialBroker(object:CredentialPlatform {
            override fun liveOrigin()=live
            override fun disable():Boolean {enabled.clear();return true}
            override fun enable(kind:SiteCredential):CredentialStatus {
                if(kind==PASSKEY)return PROVIDER_UNAVAILABLE
                enabled.add(kind);return AUTOFILL_ENABLED
            }
        })
        assertNull(native.applyDefaults(page,CredentialPreferences(),true))
        assertEquals(setOf(AUTOFILL),enabled)
        assertNull(native.invalidate())
        assertTrue(enabled.isEmpty())
    }

}
