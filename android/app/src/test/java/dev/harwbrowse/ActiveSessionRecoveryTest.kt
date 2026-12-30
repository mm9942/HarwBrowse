package dev.harwbrowse

import dev.harwbrowse.translation.HARW_LOCAL_ROUTE
import dev.harwbrowse.translation.WorldPolicy
import dev.harwbrowse.translation.WorldState
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
    @Test fun manualLayoutSurvivesFreshIdsAndFilteredTabsWithoutReorderingCreationSlots()=runBlocking {
        val first=RecoverySource("https://reader.example.com/book/5/",false,false,true,
            workLabel="Band A",liveId="live-a")
        val sources=listOf(
            first,first.copy(privateMode=true,workLabel="Privat",liveId="live-private"),
            first.copy(demo=true,liveId="live-demo"),
            first.copy(url="invalid",liveId="live-invalid"),
            first.copy(workLabel="Band B",liveId="live-b"),
            first.copy(url="",liveId="live-new"))
        val order=listOf("live-b","live-private","live-demo","live-invalid","live-a","closed")
        val captured=ActiveSessionCodec.capture(true,sources,4,order,TabSort.Recent,OverviewGrouping.Work)
        var disk=emptyList<String>()
        fun store()=ActiveSessionPersistence({disk},{disk=it;true})
        val owner=store()
        assertNotNull(owner.load())
        assertTrue(owner.save(captured))
        assertFalse(disk.joinToString().contains("live-"))
        assertFalse(disk.joinToString().contains("Privat"))
        val restored=requireNotNull(store().load())
        assertEquals(listOf("Band A","Band B","Band A"),restored.tabs.map {it.workLabel})
        assertEquals(restored.tabs[0].url,restored.tabs[1].url)
        assertEquals(1,restored.selected)
        assertEquals(TabSort.Recent,restored.sort)
        assertEquals(OverviewGrouping.Work,restored.grouping)
        assertEquals(listOf("new-b","new-a"),restored.restoredOrder(listOf("new-a","new-b","new-unranked")))
        assertEquals(ActiveSessionSnapshot(false,0,emptyList()),
            ActiveSessionCodec.capture(false,sources,4,order,TabSort.Recent,OverviewGrouping.Work))
    }

    @Test fun versionOneKeepsSelectionAndDefaultsToNewestWithoutInventingManualRanks() {
        val fields=ActiveSessionCodec.encode(ActiveSessionSnapshot(true,1,
            listOf(RecoveryTab("",false),RecoveryTab("",true))))
        val legacy=listOf("""{"format":1,"enabled":true,"selected":1}""")+fields.drop(1)
        val restored=requireNotNull(ActiveSessionCodec.decode(legacy))
        assertEquals(1,restored.selected)
        assertEquals(TabSort.Newest,restored.sort)
        assertEquals(OverviewGrouping.Flat,restored.grouping)
        assertTrue(restored.restoredOrder(listOf("a","b")).isEmpty())
        assertEquals(restored,ActiveSessionCodec.decode(ActiveSessionCodec.encode(restored)))
    }

    @Test fun automaticSortAndGroupingSurviveWithoutManualOrder() {
        val sources=listOf(RecoverySource("",false,false,true,liveId="a"))
        for(sort in TabSort.entries) for(group in OverviewGrouping.entries) {
            val snapshot=ActiveSessionCodec.capture(true,sources,0,emptyList(),sort,group)
            val restored=requireNotNull(ActiveSessionCodec.decode(ActiveSessionCodec.encode(snapshot)))
            assertEquals(sort,restored.sort)
            assertEquals(group,restored.grouping)
            assertTrue(restored.manual.isEmpty())
        }
    }

    @Test fun invalidLayoutCannotReplaceTheStoredSession()=runBlocking {
        val fields=ActiveSessionCodec.encode(ActiveSessionSnapshot(true,0,
            listOf(RecoveryTab("",false),RecoveryTab("",true))))
        fun changed(key:String,value:Any)=listOf(JSONObject(fields.first()).put(key,value).toString())+fields.drop(1)
        for(raw in listOf("[0,0]","[-1]","[2]","[1.5]","[\"1\"]","[0,1,2]"))
            assertNull(ActiveSessionCodec.decode(changed("manual",JSONArray(raw))))
        assertNull(ActiveSessionCodec.decode(changed("sort","Unknown")))
        assertNull(ActiveSessionCodec.decode(changed("format",3)))
        var writes=0
        val owner=ActiveSessionPersistence({changed("grouping","Unknown")},{writes++;true})
        assertNull(owner.load())
        assertFalse(owner.save(ActiveSessionSnapshot(true,0,emptyList())))
        assertEquals(0,writes)
    }

    @Test fun restoredLayoutCannotTransferUndoToANewTabAtTheSameAddress() {
        val origin="https://reader.example.org"
        val url="$origin/story"
        val slot=EngineSlot("live-normal",1,4)
        val base=requireNotNull(ArticleApproval.issue(slot,url,origin,ArticleApproval.BATCH_MODEL,
            Target.Deutsch,true,true,true,true)).initial
        val applied=base.copy(loadedDocument=true,
            route=base.route.copy(destination=base.route.destination.copy(route=HARW_LOCAL_ROUTE)))
        var active:EngineSlot?=slot
        val undo=DocumentUndo(applied) { active===it.surface }
        assertTrue(undo.retain(slot,url,url,WorldState.Applied,true))
        assertTrue(WorldPolicy.matches(applied,undo.current(),true))
        assertFalse(WorldPolicy.matches(applied,undo.current(),false))

        // The selected private tab has the same URL and ranks first in the overview.
        active=null
        assertNull(undo.current())
        val normal=RecoverySource(url,false,false,true,liveId=slot.surfaceRef)
        val snapshot=ActiveSessionCodec.capture(true,
            listOf(normal,normal.copy(privateMode=true,liveId="live-private")),1,
            listOf("live-private",slot.surfaceRef),TabSort.Recent,OverviewGrouping.Site)
        val encoded=ActiveSessionCodec.encode(snapshot)
        for(pin in listOf("live-private",slot.surfaceRef,applied.navigation,applied.permit))
            assertFalse(encoded.any { pin in it })
        val restored=requireNotNull(ActiveSessionCodec.decode(encoded))
        val tab=Tab(org.robolectric.RuntimeEnvironment.getApplication(),false,true,true,OriginHistory())
        try {
            assertTrue(tab.prepareRecovered(restored.tabs.single()))
            assertEquals(listOf(tab.id),restored.restoredOrder(listOf(tab.id)))
            assertEquals(url,tab.address)
            assertTrue(tab.restoredPending)
            assertNull(tab.article)
            assertFalse(tab.pagePrepared)
            active=tab.slot
            assertNull(undo.current())
            assertFalse(undo.retain(tab.slot,url,url,WorldState.Applied,true))
        } finally { tab.dispose() }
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
        // A read alone must not discard the pending session. Exercise the same
        // prepare/install transition as the Activity before changing the option.
        assertFalse(afterCrash.save(off))
        assertEquals(snap, ActiveSessionCodec.decode(checkNotNull(disk)))
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        var installed:Tab?=null
        try {
            val result=afterCrash.retryRestoration(1,
                create={ row -> Tab(context,false,true,row.scripts,OriginHistory()) },
                prepare={ tab,row -> tab.prepareRecovered(row) },
                dispose={ it.dispose() },
                install={ checkpoint,tabs ->
                    assertEquals(snap,checkpoint)
                    val tab=tabs.single()
                    assertTrue(tab.restoredPending)
                    assertEquals(snap.tabs.single().url,tab.address)
                    assertNull(tab.article)
                    installed=tab
                    true
                })
            assertEquals(ActiveSessionPersistence.RestoreResult.Ready,result)
            assertNotNull(installed)
            assertTrue(afterCrash.save(off));assertEquals(off,owner().load())
        } finally { installed?.dispose() }
        disk=null
        val unreadable=owner();assertNull(unreadable.load());assertFalse(unreadable.save(snap));assertNull(disk)
    }
}
