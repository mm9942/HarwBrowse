package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.LocalGroup
import dev.harwbrowse.Outcome
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.Tab
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import java.security.MessageDigest
import java.util.Collections

internal enum class PagePath { ReviewedFixture, External }
internal enum class BridgeState { Idle, Unsupported, Blocked, Invalid, Review, Applying,
    Applied, Restoring, Restored, Stale, ReloadRequired }

internal class FixtureReview internal constructor(
    val group: LocalGroup, val source: Preview, val proposed: List<Literal>
)

internal data class FixtureState(val surface: EngineSlot, val demo: Boolean,
    val enabled: Boolean, val busy: Boolean, val status: String)

internal interface FixturePort {
    fun state(): FixtureState
    fun reviewed(group: LocalGroup, values: List<String>): Boolean
    fun restore(surface: EngineSlot, done: (Boolean) -> Unit)
    fun cancelRestore() {}
}

// UI-thread only. Cancel, timeout and callback compete for the same one-shot ID.
internal class RestoreOperation {
    private var id = 0L
    private var completion: ((Boolean) -> Unit)? = null
    fun begin(done: (Boolean) -> Unit): Long {
        check(completion == null)
        completion = done
        id++
        return id
    }
    fun finish(operation: Long, ok: Boolean) {
        if (id != operation) return
        val callback = completion ?: return
        completion = null
        callback(ok)
    }
    fun cancel() = finish(id, false)
}

private class DemoPort(private val tab: Tab) : FixturePort {
    override fun state() = FixtureState(tab.slot, tab.demo,
        tab.demo && tab.ready && tab.scripts && tab.view.settings.javaScriptEnabled &&
            tab.view.settings.blockNetworkLoads && tab.view.url == "https://fixture.invalid/",
        tab.busy, tab.status)

    override fun reviewed(group: LocalGroup, values: List<String>): Boolean {
        tab.toggle(group = group, values = values)
        return tab.busy
    }

    private val operation = RestoreOperation()
    override fun cancelRestore() = operation.cancel()
    override fun restore(surface: EngineSlot, done: (Boolean) -> Unit) {
        // toggle() would apply sample data if rendered state had disappeared.
        // Fixed, fixture-only command. routes.js verifies plan, node identity and
        // every current translated value synchronously before restoring originals.
        tab.busy = true
        val id = operation.begin { ok ->
            val same = tab.slot == surface
            if (same) tab.status = if (ok) "Original" else "Fehler · neu laden"
            // Only this owner can use busy until cancellation or completion.
            tab.busy = false
            done(same && ok)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            operation.finish(id, false)
        }, 5000L)
        try {
            tab.view.evaluateJavascript("(() => { try { window.router.restore(); return true; } catch (_) { return false; } })()") {
                operation.finish(id, it == "true")
            }
        } catch (_: RuntimeException) { operation.finish(id, false) }
    }
}

// One owner per demo Tab, on the UI thread. Route all fixture edits through it.
// Observe slot, ready, busy and status from Compose and call observe() on changes.
// Discard on tab disposal. An uncertain write requires reload, never a second toggle.
internal class TrustedPageTranslationBridge(private val host: FixturePort) {
    constructor(tab: Tab) : this(DemoPort(tab))

    private var snapshot: FixtureState? = null
    private var session: PageTranslation? = null
    private var live: Live? = null
    private var shown: FixtureReview? = null
    private var command: TextChange? = null
    var state = BridgeState.Idle
        private set

    private fun stop(reason: BridgeState): BridgeState {
        session?.invalidate()
        session = null
        shown = null
        command = null
        live = null
        snapshot = null
        state = reason
        return state
    }

    fun revoke(): BridgeState = when (state) {
        BridgeState.Review -> stop(BridgeState.Stale)
        else -> state // A submitted edit can only be undone by a verified restore.
    }

    // Edits or route changes replace the previous consent object. Only local,
    // user-reviewed literals are supported. No provider is invoked or simulated.
    fun review(path: PagePath, group: LocalGroup, edits: List<Literal>): BridgeState {
        if (state in setOf(BridgeState.Applying, BridgeState.Applied, BridgeState.Restoring,
                BridgeState.ReloadRequired)) return state
        stop(BridgeState.Idle)
        val now = host.state()
        if (path != PagePath.ReviewedFixture || !now.demo) return stop(BridgeState.Unsupported)
        if (!now.enabled || now.busy || now.status != "Original") return stop(BridgeState.Blocked)
        if (edits.size != group.source.size) return stop(BridgeState.Invalid)
        val copy = Collections.unmodifiableList(edits.toList())
        if (!group.valid(copy.map { it.text }) || copy.indices.any { copy[it].id != "n$it" })
            return stop(BridgeState.Invalid)
        val input = fixture(now.surface, group)
        val reducer = PageTranslation(input.document, input.route)
        val preview = reducer.review(input) ?: return stop(BridgeState.Invalid)
        snapshot = now
        session = reducer
        live = input
        shown = FixtureReview(group, preview, copy)
        state = BridgeState.Review
        return state
    }

    fun preview(): FixtureReview? {
        observe()
        return shown
    }

    fun approve(review: FixtureReview): BridgeState {
        if (review !== shown || state != BridgeState.Review) return state
        if (host.state() != snapshot) return stop(BridgeState.Stale)
        shown = null
        val reducer = checkNotNull(session)
        val input = checkNotNull(live)
        val request = reducer.approve(input, review.source) ?: return stop(BridgeState.Stale)
        // Accepted means the local editor supplied the reviewed values.
        val local = Result(request.operation, request.digest, input.route.destination.stamp,
            Outcome.Accepted, review.proposed)
        if (reducer.receive(input, local) != Phase.Ready) return stop(BridgeState.Invalid)
        val patch = reducer.apply(input) ?: return stop(BridgeState.Stale)
        if (patch.expected != review.group.source || !review.group.valid(patch.replacement) ||
            host.state() != snapshot) return stop(BridgeState.Stale)
        command = patch
        state = BridgeState.Applying
        if (!host.reviewed(review.group, patch.replacement)) return stop(BridgeState.ReloadRequired)
        return state
    }

    // Cancel before handing the tab to another owner, navigation or disposal.
    fun cancelRestore() {
        if (state == BridgeState.Restoring) {
            stop(BridgeState.ReloadRequired)
            host.cancelRestore()
        }
    }

    fun observe(): BridgeState {
        val before = snapshot ?: return state
        val now = host.state()
        if (now.surface != before.surface || !now.demo) {
            cancelRestore()
            return stop(BridgeState.Stale)
        }
        if (state == BridgeState.Review && now != before) return stop(BridgeState.Stale)
        if (state == BridgeState.Applying && !now.busy) {
            if (!now.enabled || now.status != "Deutsch") return stop(BridgeState.ReloadRequired)
            checkNotNull(session).complete(checkNotNull(command), true)
            command = null
            state = BridgeState.Applied
        }
        return state
    }

    fun restore(): BridgeState {
        if (observe() != BridgeState.Applied) return state
        val now = host.state()
        if (!now.enabled || now.busy || now.status != "Deutsch" || now.surface != snapshot?.surface)
            return stop(BridgeState.ReloadRequired)
        val reducer = checkNotNull(session)
        val patch = reducer.restore(now.surface, now.enabled) ?: return stop(BridgeState.Stale)
        command = patch
        state = BridgeState.Restoring
        host.restore(now.surface) { success ->
            if (command === patch) {
                val after = host.state()
                val restored = success && after == snapshot
                reducer.complete(patch, restored)
                stop(if (restored) BridgeState.Restored else BridgeState.ReloadRequired)
            }
        }
        return state
    }
}

// Fixture-v1 logical identities only. Actual DOM handles never leave routes.js.
// Production requires engine-owned capture and compare-and-write against that
// same plan, plus authenticated translation role resolution and receipt validation.
private fun fixture(surface: EngineSlot, group: LocalGroup): Live {
    val (semantic, base) = when (group) {
        LocalGroup.Heading -> Semantic.Heading to 10L
        LocalGroup.Prose -> Semantic.Prose to 20L
        LocalGroup.Note -> Semantic.Footnote to 30L
    }
    val slots = group.source.mapIndexed { i, text ->
        val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        val parent = if (group == LocalGroup.Prose && i == 1) 21L else base
        SourceSlot("n$i", base + i, surface.revision, hash, parent)
    }
    val destination = Destination("local", "fixture", "reviewed-editor", "fixture-v1")
    val plan = Admission(surface, "top", "demo", group.wire, surface.revision,
        "review", destination.stamp, "local-only", emptyMap(), slots)
    val scope = ScopeStore.Scope("demo", ScopeStore.Kind.NovelWork, "fixture", "port")
    val key = ScopeStore.Key(ScopeStore.Binding(scope, "en", "de"),
        ScopeStore.Position("fixture-v1", "1", "1", 0, 0))
    val document = Document("https://fixture.invalid", plan, key, group.source.map { Segment(it, semantic) })
    return Live(document, TranslationRoute(destination, Target.Deutsch, Usage(1, 384, 0)),
        scriptsEnabled = true, authorized = true)
}
