package dev.harwbrowse

// Visual bucket only. Never grants origin privileges.
internal fun quickKey(row:TabRow,group:Boolean):String =
    if(group && !row.privateScope && directOrigin(row.origin)==row.origin)
        "domain/"+java.net.URI(row.origin).host.lowercase(java.util.Locale.ROOT)
    else "tab/"+row.id

internal fun quickProjection(rows:List<TabRow>,group:Boolean):List<List<TabRow>> =
    rows.sortedByDescending { it.created }.groupBy {quickKey(it,group)}.values.toList()
