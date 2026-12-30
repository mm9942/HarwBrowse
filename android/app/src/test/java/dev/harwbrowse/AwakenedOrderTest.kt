package dev.harwbrowse

import org.junit.Test

class AwakenedOrderTest {
    @Test fun homeFollowsManualOrderThenOptedInUsageAndSkipsInternalRows() {
        fun tab(id:String,n:Int,count:Long,category:String="")=TabRow(id,"https://$id.example.org","",n,0,count,false,category)
        val rows=listOf(tab("book",1,8,"Serie"),tab("next",2,1," serie "),
            tab("new",3,0),tab("active",4,10),tab("blank",5,0,"Hidden").copy(origin="Neuer Tab"))
        fun order(manual:List<String>,usage:Boolean)=homeGroups(rows,"active",manual,usage)
            .flatMap {it.second.map {row -> row.id}}
        check(order(emptyList(),true)==listOf("book","next","new"))
        check(order(emptyList(),false)==listOf("new","next","book"))
        check(order(listOf("new","book"),true)==listOf("new","book","next"))
    }

    @Test fun openingInReverseOrderDoesNotChangeSavedRank() {
        val approved=listOf(17,12,4)
        val active=linkedMapOf("other" to 8,"C" to 4,"A" to 17)
        check(awakenedOrder(approved,active)==listOf("A","C"))
        active["B"]=12
        check(awakenedOrder(approved,active)==listOf("A","B","C"))
        active.remove("A")
        check(awakenedOrder(approved,active)==listOf("B","C"))
        check(awakenedOrder(emptyList(),active).isEmpty())
    }
}
