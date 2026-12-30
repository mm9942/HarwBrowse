package dev.harwbrowse

import dev.harwbrowse.siwc.CompletedPlanText
import dev.harwbrowse.siwc.PlanResponseFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Sequential, one-shot external document dispatch. Only the native compiler
 * hands out a batch and validates its answer; never retry or partially apply
 * the page. A changed DOM or provider scope prevents another model request. */
internal suspend fun <Batch> dispatchExternalDocumentBatches(
    requests:Int,
    verify:suspend ()->Boolean,
    ownerCurrent:()->Boolean,
    take:suspend (Int)->Batch,
    request:suspend (Batch)->CompletedPlanText,
    accept:suspend (Int,CompletedPlanText)->Unit,
) {
    require(requests in 1..32)
    for(index in 0 until requests){
        fun fault(fault:TranslationDispatchFault)=TranslationDispatchException(fault,index+1,requests)
        suspend fun current(){
            currentCoroutineContext().ensureActive()
            val verified=verify()
            currentCoroutineContext().ensureActive()
            if(!verified)throw fault(TranslationDispatchFault.SourceChanged)
            if(!ownerCurrent())throw fault(TranslationDispatchFault.RouteUnavailable)
        }
        try {
            current()
            val batch=take(index)
            // Native preparation can suspend. Check the same live DOM and
            // grant again before releasing this batch to the account owner.
            current()
            val answer=request(batch)
            current()
            accept(index,answer)
            currentCoroutineContext().ensureActive()
        }catch(e:CancellationException){throw e}
        catch(e:TranslationDispatchException){throw TranslationDispatchException(e.fault,index+1,requests,e.httpStatus,e.requestId,e.reportedTokens,e.approvedTokens,e.reasoningTokens)}
        catch(e:PlanResponseFailure){throw TranslationDispatchException(e.fault,index+1,requests,e.httpStatus,e.requestId,e.reportedTokens,e.approvedTokens,e.reasoningTokens)}
        catch(_:IllegalStateException){throw fault(TranslationDispatchFault.RouteUnavailable)}
    }
}
