package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.TabLayout
import java.util.UUID

/** Main-thread state for logical slots. Never reuse a slot ID as an engine capability. */
internal class TabLedger {
    data class Id(val value: UUID = UUID.randomUUID())
    data class GroupId(val key: String)
    enum class Sort { MANUAL, RECENT, FREQUENT }
    enum class GroupBy { HOST, ORIGIN, TOPIC, NONE, WORK, CATEGORY }
    enum class State { LOADED, SLEEPING }
    enum class Preview { NEUTRAL }
    enum class Policy { SESSION_ONLY, ALLOW_LAYOUT }

    data class Row(
        val id: Id,
        val layout: DormantTab,
        val state: State,
        val policy: Policy,
        val visits: Long = 0,
        val lastSelected: Long = 0
    ) {
        val preview get() = Preview.NEUTRAL
    }

    /** Memory-only, single-use foreground request. Never use a logical ID as a wake ticket. */
    class Wake internal constructor(val id: Id, val origin: String)

    data class Group(val id: GroupId, val children: List<Row>, val representative: Row)
    data class Snapshot(
        val active: Id?,
        val groups: List<Group>,
        val recording: Boolean,
        val grouping: GroupBy,
        val sort: Sort,
        val waking: Id?
    )

    // Position in this list is the manual rank. Sorting and filtering never mutate it.
    private val rows = mutableListOf<Row>()
    // A manual checkpoint uses the confirmed presentation order without moving session rows.
    private var checkpointRank: Map<Id, Int> = emptyMap()
    private var active: Id? = null
    private var sequence = 0L
    private var recording = false
    private var pending: Wake? = null
    private var grouping = GroupBy.HOST
    private var sorting = Sort.MANUAL

    /** Persist only the explicit presentation choices, never a transient search or preview. */
    fun organize(by: GroupBy = grouping, sort: Sort = sorting) {
        grouping = by
        sorting = sort
    }

    /** Edit a user topic without waking a slot or changing its persistence grant. */
    fun setTopic(id: Id, topic: String): Boolean {
        val row = rows.find { it.id == id } ?: return false
        val layout = row.layout.copy(topic = topic)
        if (!valid(layout)) return false
        return change(id) { it.copy(layout = layout) }
    }

    /** Call after successful engine creation. Use an empty origin for unknown pages. */
    fun open(layout: DormantTab, policy: Policy = Policy.SESSION_ONLY, select: Boolean = true): Id {
        val id = Id()
        rows.add(Row(id, layout, State.LOADED, policy))
        if (select) activate(id)
        return id
    }

    /** Re-evaluate policy on every navigation, including redirects and errors. */
    fun update(id: Id, layout: DormantTab, policy: Policy = Policy.SESSION_ONLY): Boolean =
        rows.any { it.id == id && it.state == State.LOADED } && change(id) { row ->
            if (row.layout.origin == layout.origin) row.copy(layout = layout, policy = policy)
            else row.copy(layout = layout, policy = policy, visits = 0, lastSelected = 0)
        }

    fun pin(id: Id, pinned: Boolean) = change(id) { it.copy(layout = it.layout.copy(pinned = pinned)) }

    private fun change(id: Id, transform: (Row) -> Row): Boolean {
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) return false
        rows[index] = transform(rows[index])
        return true
    }

    fun move(id: Id, to: Int): Boolean {
        val from = rows.indexOfFirst { it.id == id }
        if (from < 0 || to !in rows.indices) return false
        rows.add(to, rows.removeAt(from))
        checkpointRank = emptyMap()
        sorting = Sort.MANUAL
        return true
    }

    /** Swap two visible manual peers by identity, leaving hidden and pinned neighbors in place. */
    fun swapPeers(id: Id, peer: Id, by: GroupBy = grouping): Boolean {
        val from = rows.indexOfFirst { it.id == id }
        val to = rows.indexOfFirst { it.id == peer }
        if (from < 0 || to < 0 || from == to) return false
        if (rows[from].layout.pinned != rows[to].layout.pinned ||
            (by != GroupBy.NONE && groupKey(rows[from], by) != groupKey(rows[to], by))) return false
        java.util.Collections.swap(rows, from, to)
        checkpointRank = emptyMap()
        sorting = Sort.MANUAL
        return true
    }

    fun activate(id: Id): Boolean {
        if (rows.none { it.id == id && it.state == State.LOADED }) return false
        pending = null
        if (active == id) return true
        active = id
        if (recording) change(id) { it.copy(visits = it.visits + 1, lastSelected = ++sequence) }
        return true
    }

    /** Caller owns engine disposal. Only sleep a slot with a validated restart origin. */
    fun sleep(id: Id): Boolean {
        val row = rows.find { it.id == id } ?: return false
        if (row.state != State.LOADED || !valid(row.layout) || sleeperLimitReached()) return false
        change(id) { it.copy(state = State.SLEEPING) }
        fallback(id)
        return true
    }

    /** Main must check current navigation permissions before loading the returned origin. */
    fun beginWake(id: Id): Wake? {
        val row = rows.find { it.id == id && it.state == State.SLEEPING } ?: return null
        if (!valid(row.layout)) return null
        return Wake(id, row.layout.origin).also { pending = it }
    }

    /** Invalidate in-flight loads on profile changes, permission changes or teardown. */
    fun cancelWake() { pending = null }

    /** Dispose the provisional engine on false. Only the latest foreground request can win. */
    fun finishWake(ticket: Wake, loaded: Boolean): Boolean {
        if (ticket !== pending) return false
        pending = null
        if (!loaded || !change(ticket.id) { it.copy(state = State.LOADED) }) return false
        return activate(ticket.id)
    }

    /** Synchronous compatibility path. Async engines must retain the original Wake object. */
    fun woke(id: Id): Boolean {
        if (pending != null) return false
        val ticket = beginWake(id) ?: return false
        return finishWake(ticket, true)
    }

    fun close(id: Id): Boolean {
        if (pending?.id == id) pending = null
        if (!rows.removeAll { it.id == id }) return false
        checkpointRank = checkpointRank - id
        fallback(id)
        return true
    }

    private fun fallback(id: Id) {
        if (active == id) {
            active = rows.filter { it.state == State.LOADED }.maxByOrNull { it.lastSelected }?.id
        }
    }

    fun recordSelections(enabled: Boolean) { recording = enabled }

    /** Forget selection statistics for this origin across both loaded and sleeping slots. */
    fun forgetOrigin(origin:String) {
        for(i in rows.indices) if(rows[i].layout.origin==origin)
            rows[i]=rows[i].copy(visits=0,lastSelected=0)
    }

    private fun sleeperLimitReached() = rows.count { it.state == State.SLEEPING } >= MAX_SLEEPERS

    fun appendSleeping(layout: DormantTab):Boolean {
        if(!valid(layout) || sleeperLimitReached()) return false
        rows.add(Row(Id(),layout,State.SLEEPING,Policy.SESSION_ONLY))
        return true
    }

    /** Transfer live slots to the new owner. Only a confirmed load replaces existing sleepers. */
    fun adopt(previous: TabLedger, approved: List<Id>?, by: GroupBy, sort: Sort): Boolean {
        if (this === previous || rows.any { it.state != State.SLEEPING }) return false
        val live = previous.rows.filter { it.state == State.LOADED }
        if (approved != null) {
            val selected = approved.toSet()
            if (selected.isEmpty() || selected.size != approved.size ||
                selected.any { id -> live.none { it.id == id && valid(it.layout) } }) return false
            rows.clear()
            rows.addAll(previous.rows.map { row ->
                row.copy(policy = if (row.id in selected) Policy.ALLOW_LAYOUT else Policy.SESSION_ONLY)
            })
            organize(by, sort)
        } else {
            if (rows.size !in 1..MAX_SLEEPERS) return false
            // The user requested a copy. A saved slot may still be open with a different origin.
            // Keep the live ID bound to its engine and give only the conflicting copy a fresh ID.
            for (i in rows.indices) if (live.any { it.id == rows[i].id }) rows[i] = rows[i].copy(id = Id())
            rows.addAll(live.map { it.copy(policy = Policy.SESSION_ONLY) })
        }
        checkpointRank = approved.orEmpty().withIndex().associate { it.value to it.index }
        cancelWake()
        previous.cancelWake()
        sequence = previous.sequence
        active = previous.active
        recording = previous.recording
        return true
    }

    /** Pair with OriginHistory.clear(). User-saved layouts are independent of history. */
    fun clearHistory() {
        recording = false
        sequence = 0
        for (i in rows.indices) rows[i] = rows[i].copy(visits = 0, lastSelected = 0)
    }

    fun snapshot(
        by: GroupBy = grouping,
        sort: Sort = sorting,
        query: String = ""
    ): Snapshot {
        val needle = normalizedLabel(query)
        val visible = rows.filter {
            needle.isEmpty() || it.layout.origin.contains(needle, ignoreCase = true) ||
                normalizedLabel(it.layout.caption).contains(needle)
        }
        val pins = compareByDescending<Row> { it.layout.pinned }
        val order = when (sort) {
            Sort.MANUAL -> pins
            Sort.RECENT -> pins.thenByDescending { it.lastSelected }
            Sort.FREQUENT -> pins.thenByDescending { it.visits }.thenByDescending { it.lastSelected }
        }
        val groups = visible.sortedWith(order).groupBy { groupKey(it, by) }.map { (key, children) ->
            Group(key, children, children.find { it.id == active } ?: children.first())
        }
        // A pinned child promotes its whole group. All visible children contribute to ranking.
        val pinned = compareByDescending<Group> { it.children.first().layout.pinned }
        val ranked = when (sort) {
            Sort.MANUAL -> groups
            Sort.RECENT -> groups.sortedWith(pinned.thenByDescending { g -> g.children.maxOf { it.lastSelected } })
            Sort.FREQUENT -> groups.sortedWith(
                pinned.thenByDescending { g -> g.children.sumOf { it.visits } }
                    .thenByDescending { g -> g.children.maxOf { it.lastSelected } }
            )
        }
        return Snapshot(active, ranked, recording, by, sort, pending?.id)
    }

    // One existing validated layout record per logical slot, independent of the live engine.
    private fun valid(layout: DormantTab) = TabLayout.decode(TabLayout.encode(listOf(layout))) != null

    /** Replace the entire private value on each save. Empty means delete the previous value. */
    fun save(optIn: Boolean): List<String> {
        if (!optIn) return emptyList()
        val allowed = rows.filter { it.policy == Policy.ALLOW_LAYOUT && valid(it.layout) }
            .sortedBy { checkpointRank[it.id] ?: Int.MAX_VALUE }
        if (allowed.isEmpty()) return emptyList()
        val header = if (grouping == GroupBy.HOST && sorting == Sort.MANUAL) listOf(FORMAT)
            else listOf(VIEW_FORMAT, grouping.name, sorting.name)
        return header + allowed.flatMap { listOf(it.id.value.toString()) + TabLayout.encode(listOf(it.layout)) }
    }

    companion object {
        private const val MAX_SLEEPERS = 32
        private const val FORMAT = "tab-ledger-1"
        private const val VIEW_FORMAT = "tab-ledger-2"
        private const val WIDTH = 8 // slot UUID plus seven TabLayout fields

        /** Atomic decode into a fresh ledger. No engine creation, selection or history replay. */
        fun restore(fields: List<String>, optIn: Boolean, allowed: (DormantTab) -> Boolean): TabLedger? {
            val result = TabLedger()
            if (!optIn || fields.isEmpty()) return result
            val start = when (fields.first()) {
                FORMAT -> 1
                VIEW_FORMAT -> {
                    result.grouping = GroupBy.entries.find { it.name == fields.getOrNull(1) } ?: return null
                    result.sorting = Sort.entries.find { it.name == fields.getOrNull(2) } ?: return null
                    3
                }
                else -> return null
            }
            if (fields.size <= start || (fields.size - start) % WIDTH != 0) return null
            val seen = mutableSetOf<Id>()
            for (record in fields.drop(start).chunked(WIDTH)) {
                val uuid = runCatching { UUID.fromString(record.first()) }.getOrNull() ?: return null
                val id = Id(uuid)
                if (uuid.toString() != record.first() || !seen.add(id)) return null
                val layout = TabLayout.decode(record.drop(1))?.singleOrNull() ?: return null
                if (allowed(layout)) result.rows.add(Row(id, layout, State.SLEEPING, Policy.ALLOW_LAYOUT))
            }
            return result
        }
    }
}
