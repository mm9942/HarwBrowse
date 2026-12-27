package dev.harwbrowse.tabs

import dev.harwbrowse.TabLayout
import dev.harwbrowse.directOrigin
import java.net.URI
import java.text.Normalizer
import java.util.Locale

private val spaces = Regex("[\\s\\p{Z}]+")

internal fun normalizedLabel(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFC).trim().replace(spaces, " ").lowercase(Locale.ROOT)

// Presentation identities only. A common host or user topic never grants origin privileges.
internal fun groupKey(row: TabLedger.Row, by: TabLedger.GroupBy): TabLedger.GroupId {
    val single = TabLedger.GroupId("tab/" + row.id.value)
    val origin = row.layout.origin
    if (by == TabLedger.GroupBy.NONE || directOrigin(origin) != origin) return single
    return when (by) {
        TabLedger.GroupBy.NONE -> single
        TabLedger.GroupBy.ORIGIN -> TabLedger.GroupId("origin/$origin")
        TabLedger.GroupBy.HOST -> {
            val host = URI(origin).host?.lowercase(Locale.ROOT) ?: return single
            TabLedger.GroupId("domain/$host")
        }
        TabLedger.GroupBy.TOPIC, TabLedger.GroupBy.WORK, TabLedger.GroupBy.CATEGORY -> {
            val topic = when(by) {
                TabLedger.GroupBy.WORK->row.layout.workLabel
                TabLedger.GroupBy.CATEGORY->row.layout.category
                else->row.layout.topic
            }
            if (topic.isBlank() || TabLayout.decode(TabLayout.encode(listOf(row.layout))) == null) single
            else TabLedger.GroupId(by.name.lowercase(Locale.ROOT)+"/"+normalizedLabel(topic))
        }
    }
}
