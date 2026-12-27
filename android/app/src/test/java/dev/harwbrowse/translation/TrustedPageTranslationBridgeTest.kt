package dev.harwbrowse.translation

import dev.harwbrowse.EngineSlot
import dev.harwbrowse.LocalGroup
import org.junit.Test

class TrustedPageTranslationBridgeTest {
    private class Port : FixturePort {
        var now = FixtureState(EngineSlot("demo", 1, 2), true, true, false, "Original")
        var writes = 0
        var values = emptyList<String>()
        var finish: ((Boolean) -> Unit)? = null
        override fun state() = now
        override fun reviewed(group: LocalGroup, values: List<String>): Boolean {
            check(group.valid(values))
            writes++
            this.values = values
            now = now.copy(busy = true)
            return true
        }
        override fun restore(surface: EngineSlot, done: (Boolean) -> Unit) {
            check(now.surface == surface && now.status == "Deutsch")
            now = now.copy(busy = true)
            finish = done
        }
    }

    private val path = PagePath.ReviewedFixture
    private val group = LocalGroup.Prose
    private val edits = group.sample.mapIndexed { i, s -> Literal("n$i", s) }

    @Test fun supportedGroupsUseExactOrderedSourcesAndOnlyOneWrite() {
        for (g in LocalGroup.entries) {
            val port = Port()
            val bridge = TrustedPageTranslationBridge(port)
            val rows = g.sample.mapIndexed { i, s -> Literal("n$i", s) }.toMutableList()
            check(bridge.review(path, g, rows) == BridgeState.Review)
            rows.clear()
            val preview = checkNotNull(bridge.preview())
            check(preview.source.rows.map { it.text } == g.source)
            check(preview.source.route.destination.route == "fixture")
            check(bridge.approve(preview) == BridgeState.Applying)
            bridge.approve(preview)
            check(port.writes == 1 && port.values == g.sample)
            port.now = port.now.copy(busy = false, status = "Deutsch")
            check(bridge.observe() == BridgeState.Applied)
            check(bridge.restore() == BridgeState.Restoring)
            port.now = port.now.copy(busy = false, status = "Original")
            checkNotNull(port.finish).invoke(true)
            check(bridge.state == BridgeState.Restored && port.writes == 1)
        }
    }

    @Test fun rejectedAtBoundaryBeforeAnyWrite() {
        val port = Port()
        val bridge = TrustedPageTranslationBridge(port)
        for (rows in listOf(edits.reversed(), edits.drop(1), listOf(edits[0], edits[0], edits[2]),
            edits.dropLast(1) + Literal("n2", "x".repeat(129)),
            edits.dropLast(1) + Literal("n2", "<b>"))) {
            check(bridge.review(path, group, rows) == BridgeState.Invalid)
        }
        check(bridge.review(PagePath.External, group, edits) == BridgeState.Unsupported)
        port.now = port.now.copy(enabled = false)
        check(bridge.review(path, group, edits) == BridgeState.Blocked)
        port.now = port.now.copy(demo = false, enabled = true)
        check(bridge.review(path, group, edits) == BridgeState.Unsupported)
        check(port.writes == 0)
    }

    @Test fun editRevocationAndNavigationInvalidateReview() {
        val port = Port()
        val bridge = TrustedPageTranslationBridge(port)
        fun show(): FixtureReview {
            bridge.review(path, group, edits)
            return checkNotNull(bridge.preview())
        }
        val old = show()
        val next = show()
        bridge.approve(old)
        bridge.revoke()
        bridge.approve(next)
        val latest = show()
        port.now = port.now.copy(surface = port.now.surface.copy(revision = 3))
        check(bridge.approve(latest) == BridgeState.Stale)
        check(port.writes == 0)
    }

    @Test fun uncertainCompletionNeverTogglesAgain() {
        for (applied in listOf(false, true)) {
            val port = Port()
            val bridge = TrustedPageTranslationBridge(port)
            bridge.review(path, group, edits)
            bridge.approve(checkNotNull(bridge.preview()))
            port.now = port.now.copy(busy = false, status = if (applied) "Deutsch" else "error")
            bridge.observe()
            if (applied) {
                bridge.restore()
                checkNotNull(port.finish).invoke(false)
            }
            check(bridge.restore() == BridgeState.ReloadRequired)
            check(bridge.review(path, group, edits) == BridgeState.ReloadRequired)
            check(port.writes == 1)
        }
    }

    @Test fun cancelledRestoreCannotCompleteAnotherOperation() {
        val op = RestoreOperation()
        val results = mutableListOf<Boolean>()
        val old = op.begin { results.add(it) }
        op.cancel()
        val fresh = op.begin { results.add(it) }
        op.finish(old, true)
        check(results == listOf(false))
        op.finish(fresh, false)
        op.finish(fresh, true)
        check(results == listOf(false, false))
    }
}
