package dev.harwbrowse.translation

import dev.harwbrowse.*
import dev.harwbrowse.Target
import org.junit.Test

class PageResolutionTest {
    private val origin="https://reader.example.org"
    private val route=TranslationRoute(Destination("paired","r1","m","revision"),Target.Deutsch,Usage(1,2048,0))
    private val rows=listOf(Literal("n0","Copper"),Literal("n1","Blue"))
    private val request=Request("operation","digest",route,rows)
    private val preview=Preview(route,"digest",0,1,rows)
    private val scope=ScopeStore.Key(ScopeStore.Binding(ScopeStore.Scope("normal",ScopeStore.Kind.Site,origin),"en","de"))
    private val original=Document(origin,Admission(EngineSlot("t",1,4),"top","lease","group",4,"capture",
        "revision","permit",emptyMap(),listOf(SourceSlot("n0",8,4,"a",8),SourceSlot("n1",9,4,"b",8))),
        scope,rows.map {Segment(it.text,Semantic.Prose)})
    private val digest=PageDigest(ByteArray(32){1})
    private val result=PageDigest(ByteArray(32){2})
    private val receipt=PageSettlement(3uL,digest)
    private val slots=listOf(OrderedTextSlot(8uL,"Kupfer"),OrderedTextSlot(9uL,"Blau"))
    private fun bind()=PageResolution(request,12uL,4uL,original,preview)
    private fun delivery(values:List<OrderedTextSlot> = slots)=ResolvedPage(12uL,4uL,3uL,digest,result,values)

    @Test fun applyOrderedValuesOnlyOnce() {
        val binding=bind()
        val reply=checkNotNull(binding.consume(receipt,delivery()))
        check(reply.rows.map {it.id}==listOf("n0","n1"))
        check(reply.rows.map {it.text}==listOf("Kupfer","Blau"))
        check(binding.consume(receipt,delivery())==null)
    }
    @Test fun rejectsWrongReceiptRevisionDocumentAndReorderedCoverage() {
        for(bad in listOf(delivery(slots.reversed()),delivery(slots.take(1)),delivery(slots+slots),
            delivery(listOf(slots[0],OrderedTextSlot(9uL,"<a>"))),
            ResolvedPage(12uL,5uL,3uL,digest,result,slots),
            ResolvedPage(11uL,4uL,3uL,digest,result,slots),
            ResolvedPage(12uL,4uL,4uL,digest,result,slots),
            ResolvedPage(12uL,4uL,3uL,result,result,slots))) {
            val binding=bind()
            check(binding.consume(receipt,bad)==null)
            check(binding.consume(receipt,delivery())==null)
        }
    }
}
