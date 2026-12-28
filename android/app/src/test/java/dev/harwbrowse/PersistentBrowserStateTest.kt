package dev.harwbrowse

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PersistentBrowserStateTest {
    @Test fun favoritesPersistEachExplicitToggleAndNeverOverwriteUnreadableData()=runBlocking {
        var disk:List<String>?=listOf("https://harw.dev")
        val store=PersistentFavorites({disk},{disk=it;true})
        assertTrue(store.load());assertEquals(listOf("https://harw.dev"),store.entries)
        assertTrue(store.toggle("https://kakuyomu.jp"));assertEquals(store.entries,disk)
        assertTrue(store.toggle("https://harw.dev"));assertEquals(listOf("https://kakuyomu.jp"),disk)
        val reopened=PersistentFavorites({disk},{disk=it;true});assertTrue(reopened.load());assertEquals(store.entries,reopened.entries)
        disk=null;var writes=0
        val broken=PersistentFavorites({disk},{writes++;true});assertFalse(broken.toggle("https://harw.dev"));assertEquals(0,writes)
    }
    @Test fun favoriteGlyphIsFilledOnlyForSavedSite() {
        fun item(saved:Boolean)=quickMenuItems(false,true,saved,false,false,ChatView.Web,false).first{it.third=="star"}
        assertEquals("star",item(false).first);assertEquals("starFilled",item(true).first)
        assertEquals("Favorit entfernen",item(true).second)
    }
    @Test fun localChatHistoryRoundTripPreservesSelectedConversationAndNeverStoresCredentialsOrDraft() {
        val session=Session();session.token="private-fixture-key";session.model="model-fixture";session.current.draft="unsubmitted draft"
        session.current.lines.addAll(listOf("Du · Hallo","OpenAI · Antwort"))
        val another=Conversation();another.lines.addAll(listOf("Du · Zweites Gespräch","OpenAI · Zweite Antwort"));session.chats.add(another);session.current=another
        val encoded=ChatHistoryCodec.encode(session.historySnapshot())
        assertFalse(encoded.joinToString().contains("private-fixture-key"));assertFalse(encoded.joinToString().contains("unsubmitted draft"));assertFalse(encoded.joinToString().contains("model-fixture"))
        val restored=Session();assertTrue(restored.restoreHistory(checkNotNull(ChatHistoryCodec.decode(encoded))))
        assertEquals(2,restored.chats.size);assertEquals(another.id,restored.current.id);assertEquals(another.lines.toList(),restored.current.lines.toList());assertEquals("",restored.token);assertEquals("",restored.current.draft)
        restored.chats.remove(restored.current);restored.current=restored.chats.first();assertEquals(1,checkNotNull(ChatHistoryCodec.decode(ChatHistoryCodec.encode(restored.historySnapshot()))).chats.size)
    }
    @Test fun localHistoryRejectsBrokenPairAndLeavesLiveDraftIntact() {
        val older=Session();older.current.lines.addAll(listOf("Du · A","OpenAI · B"));val snapshot=older.historySnapshot()
        val live=Session();live.current.draft="editing";val current=live.current
        assertTrue(live.restoreHistory(snapshot));assertSame(current,live.current);assertEquals("editing",live.current.draft);assertEquals(2,live.chats.size)
        val encoded=ChatHistoryCodec.encode(snapshot).toMutableList();encoded[1]=encoded[1].replace("OpenAI · B","not an assistant answer")
        assertNull(ChatHistoryCodec.decode(encoded))
    }
    @Test fun sharedChatUsesOnlyTheReviewedRoleAndDraft()=runBlocking {
        val session=Session();val choice=HarwPageChoice("local-fixture","chat-model")
        session.assignSharedChat(choice);session.current.draft="Hello";var calls=0;var closed=0
        fun permit()=object:HarwChatPermit {
            override val review=HarwChatReview(choice,"https://example.invalid/v1",5)
            override suspend fun execute(freshPrompt:String):String {calls++;assertEquals("Hello",freshPrompt);return "Reply"}
            override fun cancel()=Unit
            override fun close(){closed++}
        }
        val old=ChatApproval(session);session.assignSharedChat(HarwPageChoice("other","chat-model"));session.assignSharedChat(choice)
        session.sendShared(session.current,old,permit());assertEquals(0,calls)
        val confirmed=ChatApproval(session);session.sendShared(session.current,confirmed,permit());assertEquals(1,calls);assertEquals(2,closed)
        assertEquals(listOf("Du · Hello","Harw · Reply"),session.current.lines.toList())
    }

    @Test fun oneClickSharedChatPinsDraftAndReportsTypedFailure()=runBlocking {
        val session=Session()
        val choice=HarwPageChoice("chatgpt-plan","gpt-6.1-terra","fixture")
        session.assignSharedChat(choice)
        val chat=session.current
        chat.draft="Hello"
        var attempts=0
        var closed=0
        val make:suspend (String,HarwPageChoice)->HarwChatPermit?={prompt,route->
            assertEquals("Hello",prompt);assertEquals(choice,route)
            object:HarwChatPermit {
                override val review=HarwChatReview(route,"ChatGPT · Responses",5)
                override suspend fun execute(freshPrompt:String):String {
                    attempts++
                    throw dev.harwbrowse.siwc.PlanResponseFailure(TranslationDispatchFault.PlanUsageLimit,429)
                }
                override fun cancel()=Unit
                override fun close(){closed++}
            }
        }
        session.sendSharedOnClick(chat,ChatApproval(session),choice,make)
        assertEquals(1,attempts);assertEquals(1,closed)
        assertTrue(chat.directNotice.contains("HTTP 429"))
        assertTrue(chat.directNotice.contains("Nutzungslimit"))
        assertEquals("Hello",chat.draft);assertFalse(chat.busy)
        assertTrue(chat.lines.isEmpty())
        val stale=ChatApproval(session)
        session.assignSharedChat(null);session.assignSharedChat(choice)
        session.sendSharedOnClick(chat,stale,choice,make)
        assertEquals(1,attempts)
    }

    @Test fun oneClickSharedChatNeverExecutesAfterPreparationChangedSelection()=runBlocking {
        val session=Session();val choice=HarwPageChoice("fixture","chat-model")
        session.assignSharedChat(choice);val chat=session.current;chat.draft="Hello"
        var calls=0;var closed=0
        session.sendSharedOnClick(chat,ChatApproval(session),choice){_,route->
            session.assignSharedChat(null);session.assignSharedChat(choice)
            object:HarwChatPermit {
                override val review=HarwChatReview(route,"https://example.invalid",5)
                override suspend fun execute(freshPrompt:String):String {calls++;return "No"}
                override fun cancel()=Unit
                override fun close(){closed++}
            }
        }
        assertEquals(0,calls);assertEquals(1,closed);assertFalse(chat.busy)
    }

}
