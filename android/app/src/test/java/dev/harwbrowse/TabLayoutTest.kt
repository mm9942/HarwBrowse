package dev.harwbrowse

import org.junit.Test

class TabLayoutTest {
    private val sample=TabRow("private-id","https://library.invalid","excluded title",0,6L,77L,false,"Bücher","Reise","海")

    @Test fun explicitProjectionExcludesUntrustedFieldsAndKeepsDuplicateOrigins() {
        val rows=listOf(sample,sample.copy(id="b",pinned=true,workLabel="B"),
            sample.copy(id="c",workLabel="C"),sample.copy(origin="https://library.invalid/path?q=excluded"),
            sample.copy(origin="Neuer Tab"),sample.copy(origin="https://blocked.onion"))
        val saved=TabLayout.snapshot(rows,TabSort.Recent,listOf("c","private-id","b"))
        check(saved.map { it.workLabel }==listOf("B","C","海"))
        val fields=TabLayout.encode(saved)
        check(fields.none { it.contains("private-id") || it.contains("excluded") || it=="77" })
        check(TabLayout.decode(fields)==saved)
    }

    @Test fun malformedRecordRejectsEntireLayout() {
        val record=DormantTab(sample.origin,false,"A","B","C")
        val good=TabLayout.encode(listOf(record,record))
        check(TabLayout.decode(good.dropLast(1))==null)
        check(TabLayout.decode(good+"extra")==null)
        check(TabLayout.decode(TabLayout.encode(List(9){record}))==null)
        for((index,value) in listOf(0 to "v9",1 to "1",7 to "https://blocked.onion.",
            7 to "https://host.invalid/path",7 to "https://user@host.invalid",
            7 to "http://host.invalid",8 to "yes",9 to "line\nbreak",10 to "x".repeat(61),
            11 to "\u202ehidden",11 to "\ud800")) {
            check(TabLayout.decode(good.toMutableList().apply {set(index,value)})==null)
        }
    }
}
