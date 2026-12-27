package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class ContractTest {
    @Test fun correctionsAreScopedAndFenced() {
        val store = ScopeStore()
        val scope = ScopeStore.Scope("p",ScopeStore.Kind.NovelWork,"s","w")
        val b = ScopeStore.Binding(scope,"ja","de")
        val p = ScopeStore.Position("e","o","r",1,0)
        val a = ScopeStore.Key(b,p)
        val z = a.copy(through=p.copy(paragraph=1))
        assertEquals(1L,store.correct(a,0,"x","A"))
        assertNull(store.correct(z,0,"x","stale"))
        assertEquals(2L,store.correct(z,1,"x","Z"))
        assertEquals("A",store.read(a,"x").value)
        assertEquals("Z",store.read(z,"x").value)
        for (other in listOf(b.copy(scope=scope.copy(profile="q")),b.copy(scope=scope.copy(work="v")),b.copy(target="en")))
            assertNull(store.read(a.copy(binding=other),"x").value)
        assertEquals(3L,store.correct(z,2,"x",null))
        assertNull(store.read(z,"x").value)
        assertEquals("A",store.read(a,"x").value)
    }

    @Test fun atomicAndSingleUse() {
        val fence = PresentationFence()
        val s = SurfaceCompiler("tab")
        val a = Admission(s.observe(true),"main","lease","g",3,"a","r","p",
            mapOf("memory" to 4L),listOf(SourceSlot("x",5,6,"hash",7),SourceSlot("y",6,6,"hash2",7)))
        val values = listOf("x" to "Hallo","y" to "Welt")
        val old = fence.begin(a)
        val ticket = fence.begin(a)
        assertNull(fence.resume(old,a,true,values))
        assertEquals(listOf("Hallo","Welt"),fence.resume(ticket,a,true,values))
        assertNull(fence.resume(ticket,a,true,values))
        for (live in listOf(a.copy(surface=s.observe(true)),a.copy(permit="other"),a.copy(dependencies=emptyMap())))
            assertNull(fence.resume(fence.begin(a),live,true,values))
        assertNull(fence.resume(fence.begin(a),a,false,values))
        for (bad in listOf(values.reversed(),values.take(1),values.take(1)+("y" to "<img>")))
            assertNull(fence.resume(fence.begin(a),a,true,bad))
    }
}
