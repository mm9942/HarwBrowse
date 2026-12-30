package dev.harwbrowse.translation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.harwbrowse.directOrigin
import java.util.Collections

// One owner per explicit selection. The trusted browser supplies authorized public
// text slots and observes profile, navigation, selection, route and grant changes.
// Never bind this to page messages or an unverified external PROCESS_TEXT intent.
internal class NativeTranslationPanel private constructor(
    snapshot: Live, private val current: () -> Live?
) {
    companion object {
        fun open(current: () -> Live?): NativeTranslationPanel? {
            val live = current() ?: return null
            val doc = live.document
            if (!live.authorized || !live.scriptsEnabled || directOrigin(doc.origin) != doc.origin ||
                doc.segments.size !in 1..16 || doc.admission.slots.size != doc.segments.size ||
                doc.segments.any { !safe(it.text) } || doc.segments.sumOf { it.text.length } > 4096)
                return null
            val plan = doc.admission
            val copy = doc.copy(segments = doc.segments.toList(),
                admission = plan.copy(slots = plan.slots.toList(), dependencies = plan.dependencies.toMap()))
            return try {
                NativeTranslationPanel(live.copy(document = copy), current)
            } catch (_: IllegalArgumentException) { null }
        }

        private fun safe(s: String) = s.length in 1..4096 && s.isNotBlank() &&
            s.none { it == '<' || it == '>' || it in '\u202a'..'\u202e' ||
                it in '\u2066'..'\u2069' || (it.isISOControl() && it != '\n' && it != '\t') } &&
            s.toByteArray().toString(Charsets.UTF_8) == s
    }

    private var bound: Live? = snapshot
    private var session: PageTranslation? = PageTranslation(snapshot.document, snapshot.route)
    private var drafts by mutableStateOf(List(snapshot.document.segments.size) { "" })
    private var output by mutableStateOf<List<String>?>(null)
    var receiptPhase by mutableStateOf<Phase?>(null)
        private set
    var original by mutableStateOf(false)
        private set
    var local by mutableStateOf(false)
        private set
    var closed by mutableStateOf(false)
        private set

    // Call on invalidation even when the panel is off screen. Do not save in a Bundle.
    fun close() {
        session?.invalidate()
        session = null
        bound = null
        drafts = emptyList()
        output = null
        closed = true
    }

    // Native selections only. A transient mismatch retires this selection even
    // if the tab returns before Compose disposes the panel.
    private var retired = false
    fun active(): Boolean {
        if (closed || retired) return false
        if (bound != current()) retired = true
        return !retired
    }
    private fun valid(): Boolean {
        if (active()) return true
        close()
        return false
    }

    // Optional SDK seam. Only this selection's reducer can commit into this panel.
    // Owner must verify the actual host receipt before receive(). No dispatch here.
    fun review(): Preview? = if (valid()) session?.review(checkNotNull(bound)) else null
    fun approve(shown: Preview): Request? {
        if (!valid() || drafts.any { it.isNotEmpty() }) return null
        return session?.approve(checkNotNull(bound), shown)?.also { receiptPhase = Phase.Pending }
    }

    fun receive(result: Result): Phase {
        if (!valid()) return Phase.Stale
        val live = checkNotNull(bound)
        val r = session ?: return Phase.Stale
        val phase = r.receive(live, result)
        if (phase != Phase.Ready) {
            if (receiptPhase != null) receiptPhase = phase
            return phase
        }
        val change = r.apply(live) ?: return Phase.Stale
        val ok = change.admission == live.document.admission &&
            change.expected == live.document.segments.map { it.text } &&
            change.replacement.size == change.expected.size && change.replacement.all { safe(it) } &&
            valid()
        if (ok) {
            output = Collections.unmodifiableList(change.replacement.toList())
            drafts = emptyList()
            original = false
        }
        return r.complete(change, ok).also { receiptPhase = it }
    }

    fun edit(index: Int, text: String) {
        if (!valid() || receiptPhase != null || output != null || index !in drafts.indices || text.length > 4096) return
        drafts = drafts.toMutableList().also { it[index] = text }
    }

    fun draft(index: Int) = if (active()) drafts.getOrNull(index).orEmpty() else ""
    fun canShowLocal() = active() && receiptPhase == null && output == null && drafts.isNotEmpty() &&
        drafts.all { safe(it) } && session?.phase == Phase.Review

    fun showLocal() {
        if (!valid() || !canShowLocal()) return
        session?.invalidate()
        session = null
        output = Collections.unmodifiableList(drafts.toList())
        drafts = emptyList()
        local = true
        original = false
    }

    fun toggle() {
        if (valid() && output != null) original = !original
    }

    fun lines(): List<String> {
        if (!active()) return emptyList()
        if (!original) output?.let { return it }
        return checkNotNull(bound).document.segments.map { it.text }
    }

    internal val hasOutput get() = output != null
    internal val origin get() = bound?.document?.origin.orEmpty()
    internal val target get() = bound?.route?.target?.name.orEmpty()
}

// Render above the unchanged browser. current() must read observable owner state.
// The browser remains the sole navigation owner. No WebView, links or HTML.
@Composable
internal fun TranslationPanel(panel: NativeTranslationPanel, dismiss: () -> Unit) {
    DisposableEffect(panel) { onDispose { panel.close() } }
    fun leave() { panel.close(); dismiss() }
    if (!panel.active()) {
        LaunchedEffect(panel) { leave() }
        return
    }
    Dialog(onDismissRequest = ::leave,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HarwBrowse · Textauswahl", style = MaterialTheme.typography.titleMedium)
                Text(panel.origin, style = MaterialTheme.typography.labelSmall)
                Text(when {
                    panel.receiptPhase == Phase.Pending -> "Übersetzung angefordert"
                    panel.receiptPhase != null && !panel.hasOutput -> "Keine bestätigte Übersetzung · Kein erneuter Versand"
                    !panel.hasOutput -> "Eigene Übersetzung · ${panel.target} · Website bleibt unverändert"
                    panel.original -> "Original der Auswahl"
                    panel.local -> "Eigener Text · ${panel.target}"
                    else -> "Übersetzung · ${panel.target}"
                })
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    panel.lines().forEachIndexed { i, text ->
                        Text(text)
                        if (!panel.hasOutput && panel.receiptPhase == null) OutlinedTextField(
                            value = panel.draft(i), onValueChange = { panel.edit(i, it) },
                            label = { Text("Übersetzung ${i + 1}") }, modifier = Modifier.fillMaxWidth())
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = ::leave) { Text("Schließen") }
                    if (panel.hasOutput) TextButton(onClick = panel::toggle) {
                        Text(if (panel.original) "Übersetzung" else "Original")
                    } else if (panel.receiptPhase == null) Button(onClick = panel::showLocal, enabled = panel.canShowLocal()) {
                        Text("Anzeigen")
                    }
                }
            }
        }
    }
}
