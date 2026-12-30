package dev.harwbrowse

import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OriginHistoryPersistenceTest{
    @Test fun automaticRecordingPauseAndClearSurviveReopen()=runBlocking{
        var stored:List<String>?=emptyList()
        var legacy:List<String>?=listOf("https://old.invalid")
        var now=100L
        fun history()=OriginHistory{now}
        fun owner(history:OriginHistory)=OriginHistoryPersistence(history,{stored},{legacy},
            {stored=it;true},{stored=emptyList();legacy=emptyList();true})
        val first=history();val firstOwner=owner(first);firstOwner.initialize()
        assertTrue(firstOwner.ready);assertFalse(first.enabled)
        assertEquals(listOf(OriginVisit("https://old.invalid",0,0)),first.snapshot().visits)
        first.enabled=true
        first.committed("https://reader.invalid");now=200L;first.committed("https://reader.invalid")
        first.committed("https://reader.invalid/chapter?token=private")
        firstOwner.persist(first.snapshot(),firstOwner.clearRequest)
        val reopened=history();val next=owner(reopened);next.initialize()
        assertTrue(reopened.enabled)
        assertEquals(OriginVisit("https://reader.invalid",2,200),reopened.snapshot().visits.first())
        reopened.enabled=false;reopened.committed("https://not-recorded.invalid")
        next.persist(reopened.snapshot(),next.clearRequest)
        val paused=history();val pausedOwner=owner(paused);pausedOwner.initialize()
        assertFalse(paused.enabled)
        assertTrue("https://reader.invalid" in paused.entries)
        assertFalse("https://not-recorded.invalid" in paused.entries)
        pausedOwner.requestClear();assertFalse(pausedOwner.ready)
        pausedOwner.persist(paused.snapshot(),pausedOwner.clearRequest)
        val cleared=history();owner(cleared).initialize()
        assertTrue(cleared.entries.isEmpty());assertFalse(cleared.enabled)
        assertNotNull(stored);assertFalse(stored!!.isEmpty())
    }

    @Test fun defaultRecordingOnlyAppliesToNewVaultAndFlushSurvivesProcessRestart()=runBlocking {
        var disk:List<String>?=emptyList()
        fun owner(history:OriginHistory)=OriginHistoryPersistence(history,{disk},{emptyList()},
            {disk=it;true},{disk=emptyList();true},defaultRecording=true)
        val first=OriginHistory {100L};val a=owner(first);a.initialize();assertTrue(first.enabled)
        first.committed("https://reader.example.com");a.persist(first.snapshot(),a.clearRequest)
        val reopened=OriginHistory();val b=owner(reopened);b.initialize();assertTrue(reopened.enabled)
        assertEquals(listOf("https://reader.example.com"),reopened.entries.toList())
        reopened.enabled=false;b.persist(reopened.snapshot(),b.clearRequest)
        val optedOut=OriginHistory();owner(optedOut).initialize();assertFalse(optedOut.enabled)
    }

    @Test fun failedReadIsNotOverwrittenAndClearIsExplicit()=runBlocking{
        var saves=0
        var deletes=0
        val history=OriginHistory()
        val owner=OriginHistoryPersistence(history,{null},{emptyList()},
            {saves++;true},{deletes++;true})
        owner.initialize();assertFalse(owner.ready)
        owner.persist(history.snapshot(),0);assertEquals(0,saves)
        owner.requestClear();owner.persist(history.snapshot(),owner.clearRequest)
        assertEquals(1,deletes);assertEquals(1,saves);assertTrue(owner.ready)
    }

    @Test fun lateHydrationCannotResurrectAnErasedListEvenIfEmpty(){
        val history=OriginHistory()
        val token=history.loadToken()
        history.clear()
        assertFalse(history.restoreSnapshot(token,OriginHistorySnapshot(true,listOf(OriginVisit("https://reader.invalid",1,100)))))
        assertTrue(history.entries.isEmpty())
        assertFalse(history.enabled)
    }

    @Test fun codecRejectsPathsSecretsAndInvalidCounters(){
        assertFalse(OriginHistoryCodec.valid(OriginHistorySnapshot(true,listOf(OriginVisit("https://reader.invalid/secret",1,100)))))
        assertFalse(OriginHistoryCodec.valid(OriginHistorySnapshot(true,listOf(OriginVisit("https://reader.invalid",1,0)))))
        val original=OriginHistorySnapshot(true,listOf(OriginVisit("https://reader.invalid",7,1234)))
        assertEquals(original,OriginHistoryCodec.decode(OriginHistoryCodec.encode(original)))
        assertNull(OriginHistoryCodec.decode(listOf("{\"schema\":2,\"recording\":true}","{\"origin\":\"https://reader.invalid\",\"count\":1.5,\"last\":10}")))
    }

    @Test fun interruptedClearSuppressesOldHistoryAndLegacyMigration()=runBlocking {
        for (failSave in listOf(false,true)) {
            var disk=OriginHistoryCodec.encode(OriginHistorySnapshot(true,
                listOf(OriginVisit("https://reader.invalid",1,100))))
            var pending=false
            fun owner(history:OriginHistory)=OriginHistoryPersistence(history,{disk},
                {listOf("https://legacy.invalid")},{if(failSave)false else {disk=it;true}},
                {disk=emptyList();true},defaultRecording=true,
                clearPending={pending},markClearPending={pending=it;true})
            val history=OriginHistory();val first=owner(history);first.initialize()
            first.requestClear()
            if(failSave)first.persist(history.snapshot(),first.clearRequest)
            val reopened=OriginHistory();val next=owner(reopened);next.initialize()
            assertTrue(pending);assertFalse(next.ready);assertFalse(reopened.enabled)
            assertTrue(reopened.entries.isEmpty())
        }
    }

    @Test fun failedDurableMarkerDoesNotEraseEitherStore()=runBlocking {
        var deletes=0
        val history=OriginHistory()
        val owner=OriginHistoryPersistence(history,{emptyList()},{emptyList()},
            {true},{deletes++;true},markClearPending={false})
        owner.initialize();owner.requestClear()
        owner.persist(history.snapshot(),owner.clearRequest)
        assertEquals(0,deletes);assertFalse(owner.ready);assertFalse(history.enabled)
    }

    @Test fun pauseSurvivesInterruptionAndFailedVaultWrite()=runBlocking {
        val visit=OriginVisit("https://reader.invalid",1,100)
        val disk=OriginHistoryCodec.encode(OriginHistorySnapshot(true,listOf(visit)))
        var paused=false
        fun owner(history:OriginHistory)=OriginHistoryPersistence(history,{disk},{emptyList()},
            {false},{false},recordingPaused={paused},writeRecordingPaused={paused=it;true})
        val first=OriginHistory()
        val store=owner(first)
        store.initialize()
        assertTrue(first.enabled)
        store.setRecording(false)
        assertTrue(paused)
        for (attemptSave in listOf(false,true)) {
            if(attemptSave)store.persist(first.snapshot(),store.clearRequest)
            val reopened=OriginHistory()
            owner(reopened).initialize()
            assertFalse(reopened.enabled)
            assertEquals(listOf(visit),reopened.snapshot().visits)
        }
    }
}
