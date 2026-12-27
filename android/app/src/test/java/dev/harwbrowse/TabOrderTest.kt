package dev.harwbrowse

import org.junit.Test

class TabOrderTest {
    private val a=TabRow("a","https://a.invalid","Alpha",0,8,2,false,"Arbeit")
    private val b=a.copy(id="b",origin="https://a.invalid:9443",title="Beta",created=1,selected=2,visits=7)
    private val c=a.copy(id="c",origin="Neuer Tab",created=2,category="")
    private val rows=listOf(a,b,c)
    @Test fun groupedOnlyForPresentation() {
        val groups=tabGroups(rows,true,true,"",TabSort.Newest,emptyList())
        check(groups.size==2 && groups.last().second==listOf(b,a))
        check(tabGroups(rows,true,false,"",TabSort.Newest,emptyList()).size==3)
        check(tabGroups(rows,true,true,"beta",TabSort.Newest,emptyList()).single().second==listOf(b))
    }
    @Test fun manualWinsAndSortingPreservesScope() {
        val manual=moveTab(listOf("b","a","c"),"a",-1)
        val sorted=tabGroups(listOf(a,b.copy(pinned=true),c),false,true,"arbeit",TabSort.Frequent,manual)
        check(sorted.map { it.second.single().id }==listOf("a","b"))
        check(tabGroups(rows,false,true,"arbeit",TabSort.Frequent,emptyList()).first().second.single()==b)
        check(tabGroups(rows,false,true,"arbeit",TabSort.Recent,emptyList()).first().second.single()==a)
        check(moveTab(manual,"a",-1)==manual)
    }
    @Test fun managerMovesStayInsidePinTierAndGroup() {
        val input=listOf(a,b,c,a.copy(id="p",pinned=true))
        val group=overviewGroups(input,OverviewGrouping.Category).first().second
        check(group.map {it.id}==listOf("p","a","b"))
        val peers=group.filterNot {it.pinned}.map {it.id}
        val ids=input.map {it.id}
        check(moveWithinTier(ids,peers,"a",-1)==ids)
        check(moveWithinTier(ids,peers,"b",-1)==listOf("b","a","c","p"))
        check(overviewGroups(input,OverviewGrouping.Site).size==3)
    }
    @Test fun groupingLabelsAreIndependentOfDomainAndEachOther() {
        val x=a.copy(topic="Lesen",workLabel="Band A")
        val y=b.copy(origin=a.origin,topic="Lesen",workLabel="Band B")
        val entries=listOf(x,y)
        check(overviewGroups(entries,OverviewGrouping.Site).size==1)
        check(overviewGroups(entries,OverviewGrouping.Work).size==2)
        check(overviewGroups(entries,OverviewGrouping.Topic).single().second==entries)
        check(tabGroups(entries,false,false,"band b",TabSort.Newest,emptyList()).single().second.single()==y)
        check(quickProjection(entries,true).single()==listOf(y,x))
    }
}
