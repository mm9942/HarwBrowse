package dev.harwbrowse

import dev.harwbrowse.siwc.CompletedPlanText
import dev.harwbrowse.siwc.PlanResponseFailure
import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.RenderIrSlot
import dev.harwbrowse.translation.Semantic
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExternalDocumentBatchesTest {
    @Test fun tenBatchesInOrderNeverRetriedThenWholeDocumentCanFinish()=runBlocking {
        val taken=mutableListOf<Int>();val sent=mutableListOf<Int>();val accepted=mutableListOf<Int>();var checks=0
        dispatchExternalDocumentBatches(10,{checks++;true},{true},
            take={taken+=it;it},request={sent+=it;CompletedPlanText("{}",1)},accept={i,_->accepted+=i})
        assertEquals((0..9).toList(),taken);assertEquals(taken,sent);assertEquals(taken,accepted);assertEquals(30,checks)
    }
    @Test fun replacingDocumentOrWebsiteGrantDuringTakeCannotSendOrPatch()=runBlocking {
        val frame=RenderIr("tab","visit",1,2,listOf(
            RenderIrSlot(1,1,Semantic.Heading,"第一章"),RenderIrSlot(2,2,Semantic.Prose,"朝です。")))
        val origin="https://fixture.invalid"
        val review=HarwDocumentReview(HarwPageChoice("api","model-a"),origin,2,2,1000,2048,1)
        for(mode in listOf("manual","automatic","owner")) {
            val policy=SiteAutoTranslation()
            val grant=if(mode=="automatic") {
                check(policy.enable(origin,Target.Deutsch,review))
                checkNotNull(policy.grant(origin))
            } else null
            var live=frame
            var owner=true
            val sent=mutableListOf<Int>()
            val accepted=mutableListOf<Int>()
            var patches=0
            val failure=runCatching {
                dispatchReviewedDocument(frame,{grant?.live()!=false},{live===frame},
                    execute={fresh,verify->
                        check(fresh===frame)
                        if(grant!=null)check(policy.reserve(origin,Target.Deutsch,EngineSlot("tab",1,2),review,grant))
                        dispatchExternalDocumentBatches(2,verify,{owner},take={index->
                            if(index==1)when(mode) {
                                "manual"->live=frame.copy() // identical text on a different capture
                                "automatic"->check(policy.enable(origin,Target.Deutsch,review))
                                "owner"->owner=false
                            }
                            index
                        },request={sent+=it;CompletedPlanText("{}",1)},accept={i,_->accepted+=i})
                        listOf("Erstes Kapitel","Es ist Morgen.")
                    },apply={_,_->patches++;true},stage={})
            }.exceptionOrNull() as TranslationDispatchException
            assertEquals(if(mode=="owner") TranslationDispatchFault.RouteUnavailable
                else TranslationDispatchFault.SourceChanged,failure.fault)
            assertEquals(2,failure.batch)
            assertEquals(listOf(0),sent)
            assertEquals(listOf(0),accepted)
            assertEquals(0,patches)
            if(grant!=null) {
                assertFalse(grant.live())
                assertTrue(policy.wants(origin,Target.Deutsch))
                assertFalse(policy.reserve(origin,Target.Deutsch,EngineSlot("tab",1,2),review))
            }
        }
    }

    @Test fun cancelledTakeCannotReleaseEvenWithNonSuspendingCallbacks()=runBlocking {
        var taken=false
        var sent=false
        var accepted=false
        val job=launch {
            dispatchExternalDocumentBatches(1,{true},{true},take={
                taken=true
                currentCoroutineContext().cancel()
                it
            },request={sent=true;CompletedPlanText("{}",1)},accept={_,_->accepted=true})
        }
        job.join()
        assertTrue(taken && job.isCancelled)
        assertFalse(sent || accepted)
    }

    @Test fun sourceChangesAndProviderFailureStopBeforeAnyLaterBatch()=runBlocking {
        var live=true;val sent=mutableListOf<Int>();val accepted=mutableListOf<Int>()
        val failure=runCatching{dispatchExternalDocumentBatches(10,{live},{true},take={it},request={i->sent+=i;if(i==2)live=false;CompletedPlanText("{}",1)},accept={i,_->accepted+=i})}.exceptionOrNull() as TranslationDispatchException
        assertEquals(TranslationDispatchFault.SourceChanged,failure.fault);assertEquals(3,failure.batch);assertEquals(listOf(0,1,2),sent);assertEquals(listOf(0,1),accepted)
        sent.clear();accepted.clear()
        val quota=runCatching{dispatchExternalDocumentBatches(10,{true},{true},take={it},request={i->sent+=i;if(i==1)throw PlanResponseFailure(TranslationDispatchFault.PlanUsageLimit,429);CompletedPlanText("{}",1)},accept={i,_->accepted+=i})}.exceptionOrNull() as TranslationDispatchException
        assertEquals(TranslationDispatchFault.PlanUsageLimit,quota.fault);assertEquals(429,quota.httpStatus);assertEquals(2,quota.batch);assertEquals(listOf(0,1),sent);assertEquals(listOf(0),accepted)
    }
}
