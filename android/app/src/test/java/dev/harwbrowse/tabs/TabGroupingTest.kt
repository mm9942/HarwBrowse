package dev.harwbrowse.tabs

import dev.harwbrowse.DormantTab
import dev.harwbrowse.tabs.TabLedger.GroupBy
import dev.harwbrowse.tabs.TabLedger.Policy.ALLOW_LAYOUT
import dev.harwbrowse.tabs.TabLedger.Sort
import org.junit.Test

class TabGroupingTest {
    private val page = DormantTab("https://library.invalid", false, "", "Café Notes", "First")
    private val other = page.copy(origin = "https://other.invalid", workLabel = "Second")

    @Test fun canonicalTopicCombinesHostsAndKeepsActiveChildWhenPinnedSiblingLeads() {
        val ledger = TabLedger()
        val a = ledger.open(page)
        val b = ledger.open(other.copy(topic = "  CAFE\u0301\u00a0  notes "))
        check(ledger.pin(b, true))
        check(ledger.activate(a))
        check(ledger.snapshot().groups.size == 2)
        ledger.organize(GroupBy.TOPIC)
        val group = ledger.snapshot(query = " café  NOTES ").groups.single()
        check(group.id.key == "topic/café notes")
        check(group.children.map { it.id } == listOf(b, a))
        check(group.representative.id == a)
        check(ledger.sleep(b))
        check(ledger.setTopic(b, "Elsewhere"))
        check(!ledger.setTopic(b, "invalid\ncaption"))
        check(ledger.snapshot().groups.size == 2)
        check(ledger.snapshot().active == a)
    }

    @Test fun emptyTopicsAndUnknownOriginsAreNotMerged() {
        val ledger = TabLedger()
        ledger.open(page.copy(topic = " "))
        ledger.open(page.copy(topic = ""))
        ledger.open(page.copy(origin = ""))
        ledger.open(page.copy(origin = ""))
        check(ledger.snapshot(GroupBy.TOPIC).groups.size == 4)
        check(ledger.snapshot(GroupBy.HOST).groups.size == 3)
        check(ledger.snapshot(GroupBy.ORIGIN).groups.size == 3)
    }

    @Test fun pinnedGroupsUseNewestChildAndFrequencyAggregatesAcrossHosts() {
        val ledger = TabLedger()
        ledger.recordSelections(true)
        val a = ledger.open(page.copy(pinned = true))
        val b = ledger.open(other.copy(pinned = true, topic = "Research"))
        val c = ledger.open(other)
        ledger.organize(GroupBy.TOPIC, Sort.RECENT)
        check(ledger.snapshot().groups.first().representative.id == c)
        check(ledger.activate(b))
        check(ledger.activate(a))
        check(ledger.activate(b))
        check(ledger.activate(c))
        ledger.organize(sort = Sort.FREQUENT)
        check(ledger.snapshot().groups.first().id.key == "topic/café notes")
        check(ledger.snapshot(query = "First").groups.single().children.single().id == a)
        check(ledger.snapshot().active == c)
    }

    @Test fun filteredSwapPreservesHiddenPeersAndRoundTripsPreferencesWithoutHistory() {
        val ledger = TabLedger()
        ledger.recordSelections(true)
        val a = ledger.open(page, ALLOW_LAYOUT)
        val hidden = ledger.open(page.copy(workLabel = "Hidden"), ALLOW_LAYOUT)
        val b = ledger.open(other, ALLOW_LAYOUT)
        ledger.organize(GroupBy.TOPIC, Sort.RECENT)
        check(!ledger.swapPeers(a, b, GroupBy.HOST))
        ledger.pin(b, true)
        check(!ledger.swapPeers(a, b))
        ledger.pin(b, false)
        check(ledger.swapPeers(a, b))
        check(ledger.snapshot().sort == Sort.MANUAL)
        val manual = ledger.save(true)
        ledger.organize(sort = Sort.FREQUENT)
        val fields = ledger.save(true)
        check(fields.take(3) == listOf("tab-ledger-2", "TOPIC", "FREQUENT"))
        val restored = checkNotNull(TabLedger.restore(fields, true) { true })
        val view = restored.snapshot()
        check(view.grouping == GroupBy.TOPIC && view.sort == Sort.FREQUENT)
        check(view.groups.single().children.map { it.id } == listOf(b, hidden, a))
        check(view.groups.single().children.all { it.visits == 0L && it.state == TabLedger.State.SLEEPING })
        check(!view.recording && view.active == null && view.waking == null)
        restored.organize(sort = Sort.MANUAL)
        check(restored.save(true) == manual)
        check(TabLedger.restore(listOf("tab-ledger-2", "INVALID", "RECENT") + fields.drop(3), true) { true } == null)
        check(TabLedger.restore(fields.take(3), true) { true } == null)
    }

    @Test fun adoptDoesNotWakeOrShareIdsOrPersistOtherTabs() {
        val live=TabLedger()
        val first=live.open(page)
        live.open(other,select=false)
        check(live.appendSleeping(other))
        val saved=TabLedger()
        check(saved.adopt(live,listOf(first),GroupBy.WORK,Sort.FREQUENT))
        val checkpoint=saved.save(true)
        val loaded=checkNotNull(TabLedger.restore(checkpoint,true){true})
        check(loaded.adopt(saved,null,GroupBy.NONE,Sort.MANUAL))
        val snapshot=loaded.snapshot(GroupBy.NONE)
        val rows=snapshot.groups.map {it.children.single()}
        check(rows.size==3 && rows.map {it.id}.distinct().size==3)
        check(rows.single {it.state==TabLedger.State.SLEEPING}.layout==page)
        check(snapshot.active==first && loaded.snapshot().grouping==GroupBy.WORK)
        check(loaded.save(true).size==11)
    }

    @Test fun forgettingOneOriginDoesNotResetOthers() {
        val session=TabLedger()
        session.recordSelections(true)
        val a=session.open(page)
        val b=session.open(other)
        session.forgetOrigin(page.origin)
        val rows=session.snapshot(GroupBy.NONE).groups.associate {it.representative.id to it.representative.visits}
        check(rows[a]==0L && rows[b]==1L && session.snapshot().recording)
    }
}
