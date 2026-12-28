package dev.harwbrowse

import dev.harwbrowse.siwc.CompletedPlanText
import dev.harwbrowse.siwc.PlanResponseFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExternalDocumentBatchesTest {
    @Test fun tenBatchesInOrderNeverRetriedThenWholeDocumentCanFinish()=runBlocking {
        val taken=mutableListOf<Int>();val sent=mutableListOf<Int>();val accepted=mutableListOf<Int>();var checks=0
        dispatchExternalDocumentBatches(10,{checks++;true},{true},
            take={taken+=it;it},request={sent+=it;CompletedPlanText("{}",1)},accept={i,_->accepted+=i})
        assertEquals((0..9).toList(),taken);assertEquals(taken,sent);assertEquals(taken,accepted);assertEquals(20,checks)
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
