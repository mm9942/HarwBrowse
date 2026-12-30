package dev.harwbrowse

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import dev.harwbrowse.translation.TranslationJobControl
import dev.harwbrowse.translation.TranslationJobControl.Action
import dev.harwbrowse.translation.TranslationJobObservation
import dev.harwbrowse.translation.TranslationJobProjection
import dev.harwbrowse.translation.TranslationJobState
import dev.harwbrowse.translation.TranslationJobUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// No method for submit, control, result, projection or applying to the page.
// All callbacks and state transitions run on the Android main thread.
internal interface RestoredStatusReader : AutoCloseable {
    val handle: String
    fun current(): Boolean
    fun onRevoked(callback: () -> Unit)
    suspend fun read(): StatusRead
}

// Only the explicitly managed handoff implements this. A status-only reader
// cannot become a controller by presenting a job identifier or a UI flag.
internal interface ManagedRestoredReader : RestoredStatusReader {
    val approvedLabel: String
    fun permitted(action: Action, revision: ULong): Boolean
    suspend fun control(ticket: TranslationJobControl.Ticket): StatusRead
}

internal sealed interface StatusRead {
    class Confirmed(val value: TranslationJobObservation) : StatusRead
    data object Unavailable : StatusRead
    data object Invalid : StatusRead
}

internal class RestoredJobStatus {
    class Offer internal constructor(val row: TranslationJobObservation, val action: Action)

    // Every delivery gets a new identity, even when a handle string is reused.
    class Binding internal constructor(
        internal val source: RestoredStatusReader,
        internal val visible: () -> Boolean,
        internal val handle: String,
        internal val label: String?
    ) {
        internal val projection = TranslationJobProjection(handle)
        internal val writes = TranslationJobControl(projection)
        internal var offers by mutableStateOf(emptyList<Offer>())
        internal var uncertainRevision by mutableStateOf<ULong?>(null)
        internal var flight: Job? by mutableStateOf(null)
        internal var shown: TranslationJobObservation? by mutableStateOf(null)
        internal var unavailable by mutableStateOf(false)
    }

    var active by mutableStateOf<Binding?>(null)
        private set

    private fun current(b: Binding): Boolean {
        if (b !== active) return false
        val live = runCatching {
            b.visible() && b.source.current() && b.handle == b.source.handle &&
                (b.source as? ManagedRestoredReader)?.approvedLabel == b.label
        }.getOrDefault(false)
        if (!live) detach(b)
        return live && active === b
    }

    fun attach(reader: RestoredStatusReader, visible: () -> Boolean): Boolean {
        if (active?.source === reader) return false
        val handle = runCatching { reader.handle }.getOrNull()
        if (handle.isNullOrBlank() || !runCatching { visible() && reader.current() }.getOrDefault(false)) {
            runCatching { reader.close() }
            return false
        }
        val label = (reader as? ManagedRestoredReader)?.let { managed ->
            val value = runCatching { managed.approvedLabel }.getOrNull()
            if (value.isNullOrBlank() || value.length > 80 || value.trim() != value ||
                value.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() ||
                    it == '\u2028' || it == '\u2029' } ||
                value.toByteArray().toString(Charsets.UTF_8) != value) {
                runCatching { reader.close() }
                return false
            }
            value
        }
        detach()
        if (active != null) {
            runCatching { reader.close() }
            return false
        }
        val b = Binding(reader, visible, handle, label)
        active = b
        // Registration must synchronously report any earlier revocation.
        try { reader.onRevoked { detach(b) } }
        catch (_: Exception) { detach(b); return false }
        return current(b)
    }

    fun detach(b: Binding? = active) {
        if (b == null || active !== b) return
        active = null
        b.offers = emptyList()
        b.writes.close()
        b.uncertainRevision = null
        b.shown = null
        b.unavailable = false
        val flight = b.flight
        b.flight = null
        flight?.cancel()
        runCatching { b.source.close() }
    }

    private fun permitted(b: Binding, reader: ManagedRestoredReader, offer: Offer) =
        runCatching { reader.permitted(offer.action, offer.row.revision) }.getOrDefault(false) &&
            current(b)

    suspend fun refresh(b: Binding) = exchange(b, null)
    suspend fun confirm(b: Binding, offer: Offer) = exchange(b, offer)

    private suspend fun exchange(b: Binding, offer: Offer?): Unit = coroutineScope {
        if (!current(b) || b.flight != null) return@coroutineScope
        val reader = b.source as? ManagedRestoredReader
        if (offer != null && (reader == null || b.shown !== offer.row ||
            b.offers.none { it === offer })) return@coroutineScope
        val flight = checkNotNull(coroutineContext[Job])
        b.flight = flight
        b.offers = emptyList()
        var ticket: TranslationJobControl.Ticket? = null
        b.shown = null
        b.unavailable = false
        try {
            val result = withTimeoutOrNull(15_000L) {
                ensureActive()
                if (!current(b)) return@withTimeoutOrNull StatusRead.Invalid
                if (offer == null) return@withTimeoutOrNull b.source.read()
                val managed = checkNotNull(reader)
                val allowed = permitted(b, managed, offer)
                val once = b.writes.begin(offer.row, offer.action, allowed)
                    ?: return@withTimeoutOrNull StatusRead.Invalid
                ticket = once
                b.uncertainRevision = once.revision
                ensureActive()
                if (!current(b) || b.flight !== flight) return@withTimeoutOrNull StatusRead.Invalid
                managed.control(once)
            } ?: StatusRead.Unavailable
            ensureActive()
            if (!current(b) || b.flight !== flight) return@coroutineScope
            when (result) {
                StatusRead.Invalid -> detach(b)
                StatusRead.Unavailable -> b.unavailable = true
                is StatusRead.Confirmed -> when (b.projection.accept(result.value)) {
                    TranslationJobUpdate.Accepted, TranslationJobUpdate.Duplicate -> {
                        val row = checkNotNull(b.projection.current)
                        if (current(b)) {
                            ticket?.let { b.writes.finish(it) }
                            ticket = null
                            if (row.revision > (b.uncertainRevision ?: 0uL)) b.uncertainRevision = null
                            val offered = if (reader == null) emptyList() else Action.entries
                                .filter { b.writes.available(row, it) }
                                .map { Offer(row, it) }
                                .filter { current(b) && permitted(b, reader, it) }
                            if (current(b) && b.flight === flight) {
                                b.shown = row
                                b.offers = offered
                            }
                        }
                    }
                    else -> detach(b)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (current(b)) b.unavailable = true
        } finally {
            ticket?.let { b.writes.finish(it) }
            if (b.flight === flight) b.flight = null
        }
    }
}

@Composable
internal fun RestoredJobPanel(owner: RestoredJobStatus, binding: RestoredJobStatus.Binding) {
    val scope = rememberCoroutineScope()
    if (owner.active !== binding) return
    Text("Wiederhergestellter Übersetzungsauftrag")
    if (binding.label == null)
        Text("Nur Status. Der Auftrag wird weder neu gesendet noch auf die aktuelle Seite angewendet.")
    else {
        Text(binding.label)
        Text("Aktionen gelten nur für diesen Harw-Auftrag. Es wird keine Seite erneut übertragen.")
    }
    val row = binding.shown
    if (row != null) {
        val label = when (row.state) {
            TranslationJobState.Pending -> "Wartet auf Freigabe oder Fortsetzung"
            TranslationJobState.Ready -> "Bereit"
            TranslationJobState.Running -> "In Arbeit"
            TranslationJobState.Completed -> "Auf dem Server abgeschlossen"
            TranslationJobState.Blocked -> "Blockiert"
            TranslationJobState.Cancelled -> "Abgebrochen"
            TranslationJobState.Failed -> "Fehlgeschlagen"
        }
        Text(label + " · Revision " + row.revision)
    }
    if (binding.uncertainRevision != null) Text("Änderung nicht bestätigt. Status prüfen. Keine automatische Wiederholung.")
    else if (binding.unavailable) Text("Keine bestätigte Rückmeldung. Du kannst den Status erneut prüfen.")
    var selected by remember(binding) { mutableStateOf<RestoredJobStatus.Offer?>(null) }
    val prompt = selected?.takeIf { chosen -> binding.offers.any { it === chosen } }
    if (prompt == null) {
        binding.offers.forEach { offer ->
            TextButton({ selected = offer }) { Text(jobActionLabel(offer.action)) }
        }
    } else {
        Text(jobActionLabel(prompt.action) + " · Revision " + prompt.row.revision + "?")
        if (prompt.action == Action.Resume) Text("Die Fortsetzung kann weitere Kosten verursachen.")
        if (prompt.action == Action.Cancel) Text("Der Abbruch kann nicht rückgängig gemacht werden.")
        TextButton({
            selected = null
            scope.launch { owner.confirm(binding, prompt) }
        }) { Text("Bestätigen") }
        TextButton({ selected = null }) { Text("Zurück") }
    }
    TextButton({ selected = null; scope.launch { owner.refresh(binding) } }, enabled = binding.flight == null) {
        Text(if (binding.flight == null) "Status prüfen" else "Status wird geprüft …")
    }
    TextButton({ owner.detach(binding) }) { Text("Statusansicht schließen") }
}

internal fun jobActionLabel(action: Action) = when (action) {
    Action.Pause -> "Auftrag pausieren"
    Action.Resume -> "Auftrag fortsetzen"
    Action.Cancel -> "Auftrag abbrechen"
}
