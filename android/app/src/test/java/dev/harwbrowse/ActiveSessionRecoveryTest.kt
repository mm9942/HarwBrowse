package dev.harwbrowse

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ActiveSessionRecoveryTest {
    @Test fun preserveSafeChapterWithoutQueryCredentialsOrPrivateTab() {
        val raw=listOf(RecoverySource("https://ncode.syosetu.com/n1234ab/17/",false,false,true),
            RecoverySource("https://example.com/account?token=hidden",false,false,false),
            RecoverySource("https://private.example.com/secret",true,false,true),
            RecoverySource("https://fixture.invalid/",false,true,true))
        val snap=ActiveSessionCodec.capture(true,raw,0)
        assertEquals(listOf("https://ncode.syosetu.com/n1234ab/17/","https://example.com"),snap.tabs.map{it.url})
        assertEquals(listOf(true,false),snap.tabs.map{it.scripts})
        assertEquals(0,snap.selected)
        assertEquals(snap,ActiveSessionCodec.decode(ActiveSessionCodec.encode(snap)))
        val encoded=ActiveSessionCodec.encode(snap).joinToString()
        assertFalse(encoded.contains("hidden"));assertFalse(encoded.contains("private.example"));assertFalse(encoded.contains("fixture"))
        assertEquals(0,ActiveSessionCodec.capture(true,raw,2).selected)
    }
    @Test fun restoredTabIsVisibleAsPendingButDoesNotLoadUntilSelected() {
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val tab=Tab(context,false,true,false,OriginHistory())
        val view=org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowWebView>(tab.view)
        val row=RecoveryTab("https://ncode.syosetu.com/n1234ab/17/",false,true,"Novels","Japan","Series")
        assertTrue(tab.prepareRecovered(row));assertEquals(row.url,tab.address)
        assertTrue(tab.restoredPending);assertNull(view.lastLoadedUrl)
        assertTrue(tab.pinned);assertEquals("Series",tab.workLabel)
        assertTrue(tab.resumeRecovered());assertFalse(tab.restoredPending)
        assertEquals(row.url,view.lastLoadedUrl)
        tab.dispose()
    }

    @Test fun encryptedStoreOwnerReopensBeforeAnyNewWriteAndRetainsLastCheckpoint()=runBlocking {
        var disk:List<String>?=emptyList()
        fun owner()=ActiveSessionPersistence({disk},{disk=it;true})
        val first=owner()
        val snap=ActiveSessionCodec.capture(true,listOf(RecoverySource("https://reader.example.com/chapter",false,false,true)),0)
        assertFalse(first.save(snap));assertEquals(emptyList<String>(),disk)
        assertNotNull(first.load());assertTrue(first.save(snap))
        val afterCrash=owner();assertEquals(snap,afterCrash.load())
        val off=ActiveSessionCodec.capture(false,emptyList(),0)
        assertTrue(afterCrash.save(off));assertEquals(off,owner().load())
        disk=null
        val unreadable=owner();assertNull(unreadable.load());assertFalse(unreadable.save(snap));assertNull(disk)
    }
}
