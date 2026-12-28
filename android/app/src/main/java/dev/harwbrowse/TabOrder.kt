package dev.harwbrowse

import dev.harwbrowse.tabs.normalizedLabel

// Presentation metadata with explicit local backup. Never used for origin permissions or export.
internal enum class TabSort(val label:String) {
    Newest("Neueste"), Recent("Zuletzt genutzt"), Frequent("Häufig"), Title("Titel")
}
internal data class TabRow(val id:String,val origin:String,val title:String,
    val created:Int,val selected:Long,val visits:Long,val pinned:Boolean,val category:String,
    val topic:String="", val workLabel:String="",val privateScope:Boolean=false)

internal fun tabGroups(input:List<TabRow>,quick:Boolean,grouped:Boolean,query:String,
                       sort:TabSort,manual:List<String>):List<Pair<String,List<TabRow>>> {
    val fallback:Comparator<TabRow> = when(sort) {
        TabSort.Newest -> compareByDescending<TabRow> { it.created }
        TabSort.Recent -> compareByDescending<TabRow> { it.selected }
        TabSort.Frequent -> compareByDescending<TabRow> { it.visits }
        TabSort.Title -> compareBy<TabRow> { it.title.lowercase() }
    }
    val order=compareBy<TabRow> {
        manual.indexOf(it.id).takeIf { i -> i>=0 } ?: Int.MAX_VALUE
    }.thenByDescending { it.pinned }.then(fallback).thenByDescending { it.created }.thenBy { it.id }
    val raw = query.trim()
    val needle = if (raw.isEmpty()) "" else normalizedLabel(raw)
    fun matches(field: String) = field.contains(raw, ignoreCase = true) ||
        normalizedLabel(field).contains(needle)
    val rows = input.filter {
        raw.isEmpty() || matches(it.title) || matches(it.origin) || matches(it.category) ||
            matches(it.topic) || matches(it.workLabel)
    }.sortedWith(order)
    if (!quick) return rows.map { "tab/"+it.id to listOf(it) }
    return rows.groupBy { row ->
        // A hostname is only a visual shortcut. Each card displays its own committed origin.
        val host=if(grouped && !row.privateScope && directOrigin(row.origin)==row.origin) java.net.URI(row.origin).host else null
        if(host!=null) "host/$host" else "tab/"+row.id
    }.toList()
}
internal fun moveTab(ids:List<String>,id:String,delta:Int):List<String> {
    val index=ids.indexOf(id)
    if(index<0 || delta !in listOf(-1,1) || index+delta !in ids.indices) return ids
    return ids.toMutableList().apply { add(index+delta,removeAt(index)) }
}


internal enum class OverviewGrouping(val label:String) {
    Flat("Ohne Gruppierung"), Site("Website"), Topic("Thema"), Work("Werk"), Category("Eigene Gruppe")
}

// Grouping here affects the manager only. No implicit work identity or memory scope.
internal fun overviewGroups(rows:List<TabRow>,grouping:OverviewGrouping):List<Pair<String,List<TabRow>>> {
    fun label(row: TabRow): String = when (grouping) {
        OverviewGrouping.Flat -> ""
        OverviewGrouping.Site -> if (directOrigin(row.origin) == row.origin) row.origin else "Intern"
        OverviewGrouping.Topic -> row.topic.trim()
        OverviewGrouping.Work -> row.workLabel.trim()
        OverviewGrouping.Category -> row.category.trim()
    }
    // Fallback text is presentation only. A user can enter the same words as a real label.
    return rows.groupBy { row ->
        val value = label(row)
        if(row.privateScope) "private/"+row.id else when (grouping) {
            OverviewGrouping.Flat, OverviewGrouping.Site -> value
            else -> normalizedLabel(value)
        }
    }.values.map { items ->
        val heading = if(items.first().privateScope)"Privat" else label(items.first()).ifEmpty {
            when (grouping) {
                OverviewGrouping.Topic -> "Ohne Thema"
                OverviewGrouping.Work -> "Ohne Werk"
                OverviewGrouping.Category -> "Ohne Gruppe"
                else -> ""
            }
        }
        heading to items.sortedByDescending { it.pinned }
    }
}

internal fun moveWithinTier(all:List<String>,peers:List<String>,id:String,delta:Int):List<String> {
    val index=peers.indexOf(id)
    if(index<0 || delta !in listOf(-1,1) || index+delta !in peers.indices) return all
    val from=all.indexOf(id)
    val to=all.indexOf(peers[index+delta])
    if(from<0 || to<0) return all
    return all.toMutableList().apply { this[from]=all[to]; this[to]=id }
}

// A user may wake B before A. The saved rank belongs to the stable slot,
// never the first engine to load or a URL shared by multiple tabs.
internal fun <T:Any> awakenedOrder(order:List<T>, engines:Map<String,T>):List<String> {
    val byId=engines.entries.associate {it.value to it.key}
    return order.mapNotNull {byId[it]}
}

// A group takes the rank of its first eligible member. Only explicit session
// recording can contribute usage. The manager's manual order takes precedence.
internal fun homeGroups(rows:List<TabRow>,current:String,manual:List<String>,
                        usage:Boolean):List<Pair<String,List<TabRow>>> {
    val ranks=manual.withIndex().associate { it.value to it.index }
    val sorted=rows.filter {!it.privateScope && it.id!=current && it.origin==directOrigin(it.origin)}
        .sortedWith(compareBy<TabRow> {ranks[it.id] ?: Int.MAX_VALUE}
            .thenByDescending {it.pinned}
            .thenByDescending {if(usage) it.visits else 0L}
            .thenByDescending {if(usage) it.selected else 0L}
            .thenByDescending {it.created})
    return sorted.groupBy {
        if(it.category.isBlank()) "origin/"+it.origin else "category/"+normalizedLabel(it.category)
    }.values.map { group ->
        val first=group.first()
        first.category.trim().ifEmpty {first.origin} to group
    }
}


// Blank overview is an explicit tab switcher. A typed query never searches
// across normal and private profiles; private labels stay session-only.
internal fun overviewSearchRows(rows:List<TabRow>,privateMode:Boolean,query:String):List<TabRow> =
    if(query.isBlank())rows else rows.filter {it.privateScope==privateMode}
