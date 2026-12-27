package dev.harwbrowse

// No URL path, engine title, live tab identifier, document epoch or capability travels here.
internal data class DormantTab(
    val origin:String, val pinned:Boolean, val category:String, val topic:String, val workLabel:String
) {
    val caption get()=listOf(if(pinned)"Angeheftet" else "",category,topic,workLabel)
        .filter(String::isNotBlank).joinToString(" · ")
}

internal object TabLayout {
    private const val FORMAT="normal-tab-layout-1"
    private fun label(value:String,limit:Int)=value.length<=limit &&
        value.toByteArray().toString(Charsets.UTF_8)==value &&
        value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

    fun snapshot(rows:List<TabRow>,sort:TabSort,manual:List<String>):List<DormantTab> =
        tabGroups(rows,false,false,"",sort,manual).map {it.second.single()}
            .filter {!it.privateScope && it.origin.length<=512 && it.origin==directOrigin(it.origin)}
            .sortedByDescending {it.pinned}
            .map {DormantTab(it.origin,it.pinned,it.category,it.topic,it.workLabel)}

    fun encode(tabs:List<DormantTab>):List<String> = listOf(FORMAT,tabs.size.toString()) +
        tabs.flatMap {listOf(it.origin,if(it.pinned)"1" else "0",it.category,it.topic,it.workLabel)}

    fun decode(fields:List<String>):List<DormantTab>? {
        if(fields.size !in 7..42 || fields[0]!=FORMAT) return null
        val count=fields[1].toIntOrNull() ?: return null
        if(count !in 1..8 || count.toString()!=fields[1] || fields.size!=2+count*5) return null
        return fields.drop(2).chunked(5).map { parts ->
            val (origin,pin,category,topic,work)=parts
            if(origin.length>512 || directOrigin(origin)!=origin || !allowsNavigation(false,origin) ||
                pin !in listOf("0","1") || !label(category,40) || !label(topic,60) || !label(work,100)) return null
            DormantTab(origin,pin=="1",category,topic,work)
        }
    }
}
