package dev.harwbrowse

import kotlinx.coroutines.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TranslationConsentTest {
    @Test fun noSharedKeyOrImplicitConsent() {
        val chat=Session()
        chat.token="synthetic-chat"
        val draft=ManualTranslation()
        draft.enterSource("自作")
        draft.enterModel("test")
        draft.approve(true)
        check(!draft.approved && draft.token.isEmpty())
        draft.enterKey("synthetic-translation")
        check(chat.token!=draft.token && !draft.approved)
        draft.approve(true)
        draft.choose(Target.English)
        check(!draft.approved)
        draft.approve(true)
        draft.enterSource("新しい文")
        check(!draft.approved)
        draft.approve(true)
        draft.enterModel("another")
        check(!draft.approved)
        draft.approve(true)
        draft.enterKey("")
        check(!draft.approved && !draft.eligible)
    }

    @Test fun oneApprovalOneSubmission()=runBlocking {
        val draft=ManualTranslation()
        draft.enterSource("自作")
        draft.enterModel("synthetic")
        draft.enterKey("synthetic-translation")
        draft.approve(true)
        val calls=AtomicInteger()
        val send:(String,String,String,Target)->String={token,model,source,target->
            calls.incrementAndGet()
            check(token=="synthetic-translation" && source=="自作" && model=="synthetic" && target==Target.Deutsch)
            "Eigener Text"
        }
        coroutineScope {
            draft.submit(this,send)
            draft.submit(this,send)
        }
        check(calls.get()==1 && !draft.approved && !draft.busy && draft.output=="Eigener Text")
    }
}
