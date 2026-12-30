package dev.harwbrowse

import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.translation.RenderIrSlot
import dev.harwbrowse.translation.Semantic
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ReviewedDocumentDispatchTest {
    private val frame=RenderIr("fixture-surface","fixture-visit",1,2,
        listOf(RenderIrSlot(1,1,Semantic.Heading,"第一章"),RenderIrSlot(2,2,Semantic.Prose,"朝です。")))
    @Test fun exactReviewedFrameDispatchesOnceAndAppliesOnlyCurrentControlledResult()=runBlocking {
        var current=true
        var checks=0
        var requests=0
        var patches=0
        val stages=mutableListOf<DocumentRunStage>()
        dispatchReviewedDocument(frame,{current},{
            checks++; true
        },{fresh,verify->
            check(fresh===frame);check(verify());requests++;listOf("Erstes Kapitel","Es ist Morgen.")
        },{fresh,values->
            check(fresh===frame);check(values==listOf("Erstes Kapitel","Es ist Morgen."));patches++;true
        },{stages.add(it)})
        check(requests==1&&patches==1&&checks==4)
        check(stages==listOf(DocumentRunStage.Dispatch,DocumentRunStage.Validate,DocumentRunStage.Apply))
        current=false
        check(runCatching{dispatchReviewedDocument(frame,{current},{true},{_,_->error("stale dispatch")},{_,_->error("stale apply")},{})}.isFailure)
    }

    @Test fun changesWhileProviderRunsOrInvalidResultNeverApply()=runBlocking {
        for(mode in listOf("changed","wrong-count","dom-changed")) {
            var current=true
            var checks=0
            var requests=0
            var patches=0
            val result=runCatching {
                dispatchReviewedDocument(frame,{current},{
                    checks++; mode!="dom-changed" || checks<4
                },{fresh,verify->
                    check(fresh===frame);check(verify());requests++
                    if(mode=="changed")current=false
                    if(mode=="wrong-count")listOf("one") else listOf("eins","zwei")
                },{_,_->patches++;true},{})
            }
            check(result.isFailure&&requests==1&&patches==0)
        }
    }
}
