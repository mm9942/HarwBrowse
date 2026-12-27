package dev.harwbrowse.translation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// One controller per registered job. Only explicit user actions enter begin().
internal class TranslationJobControl(private val projection: TranslationJobProjection) {
    enum class Action { Pause, Resume, Cancel }
    class Ticket internal constructor(val action: Action, val revision: ULong)

    private var pending: Ticket? = null
    private var consumed by mutableStateOf(0uL)
    private var closed = false

    fun available(displayed: TranslationJobObservation, action: Action): Boolean {
        if (closed || pending != null || projection.current !== displayed ||
            displayed.revision <= consumed || displayed.revision == ULong.MAX_VALUE) return false
        return when (action) {
            Action.Pause -> displayed.state == TranslationJobState.Ready
            Action.Resume -> displayed.state == TranslationJobState.Pending
            Action.Cancel -> displayed.state in setOf(TranslationJobState.Pending,
                TranslationJobState.Ready, TranslationJobState.Running, TranslationJobState.Blocked)
        }
    }

    fun begin(displayed: TranslationJobObservation, action: Action, canControl: Boolean): Ticket? {
        if (!canControl || !available(displayed,action)) return null
        consumed = displayed.revision
        return Ticket(action, consumed).also { pending = it }
    }

    // An unknown acknowledgement consumes this revision too. Refresh status explicitly.
    fun finish(ticket: Ticket): Boolean {
        if (pending !== ticket) return false
        pending = null
        return true
    }

    fun close() {
        closed = true
        pending = null
    }
}

/** One live job at a time. No lookup by id from UI, and no local resume scheduler. */
internal interface ControlledPageVisit : ApprovedPageVisit {
    val commands: RegisteredCommands?
}

// Issued by the registration adapter on the main thread. Calls serialize with
// final settlement. A manual read never creates another job or repeats a write.
internal class RegisteredCommands(
    handle: String,
    private val current: () -> Boolean,
    private val permitted: (TranslationJobControl.Action) -> Boolean,
    private val exchange: suspend (TranslationJobControl.Ticket?) -> TranslationJobObservation?,
    private val published: (TranslationJobObservation) -> Unit
) {
    // A confirmation belongs to one command owner and exactly one observation.
    // Even a duplicate status read invalidates it. It never survives UI disposal.
    class Prompt internal constructor(val row: TranslationJobObservation, val action: TranslationJobControl.Action)
    var prompt by mutableStateOf<Prompt?>(null)
        private set

    private val projection = TranslationJobProjection(handle)
    private val writes = TranslationJobControl(projection)
    private val lock = Mutex()
    private var closed by mutableStateOf(false)
    private var rights by mutableStateOf(emptySet<TranslationJobControl.Action>())
    private var busy by mutableStateOf(false)
    var notice by mutableStateOf("")
        private set
    val observation get() = projection.current
    val terminal get() = observation?.state in setOf(TranslationJobState.Cancelled,
        TranslationJobState.Failed, TranslationJobState.Completed)

    // A live owner callback may retire this object synchronously.
    private fun valid() = !closed && current() && !closed

    fun accept(next: TranslationJobObservation): Boolean {
        prompt = null
        if (!valid()) return false
        when (projection.accept(next)) {
            TranslationJobUpdate.Accepted -> published(next)
            TranslationJobUpdate.Duplicate -> Unit
            else -> { close(); return false }
        }
        if (!valid()) return false
        rights = if (terminal) emptySet() else TranslationJobControl.Action.entries.filter(permitted).toSet()
        return !closed
    }

    fun ready(row: TranslationJobObservation) =
        !closed && !busy && !terminal && observation === row

    fun shows(row: TranslationJobObservation, action: TranslationJobControl.Action) =
        ready(row) && action in rights && writes.available(row, action)

    fun review(row: TranslationJobObservation, action: TranslationJobControl.Action) {
        if (prompt != null || !shows(row, action)) return
        if (runCatching { valid() && permitted(action) && valid() }.getOrDefault(false) &&
            prompt == null && shows(row, action)) prompt = Prompt(row, action)
    }

    fun dismiss(shown: Prompt?) {
        if (prompt === shown) prompt = null
    }

    suspend fun confirm(shown: Prompt, foreground: () -> Boolean) {
        if (prompt !== shown) return
        prompt = null
        if (shows(shown.row, shown.action)) perform(shown.row, shown.action, foreground)
    }

    suspend fun refresh(row: TranslationJobObservation, foreground: () -> Boolean) {
        if (!ready(row)) return
        prompt = null
        perform(row, null, foreground)
    }

    private suspend fun perform(row: TranslationJobObservation, action: TranslationJobControl.Action?,
                                foreground: () -> Boolean) {
        if (!ready(row) || !lock.tryLock()) return
        var ticket: TranslationJobControl.Ticket? = null
        try {
            if (!foreground() || !valid() || !ready(row)) return
            if (action != null) {
                if (!shows(row, action)) return
                ticket = writes.begin(row,action,permitted(action)) ?: return
            }
            busy = true
            notice = if (action == null) "Status wird geprüft …" else "Änderung angefordert …"
            if (!foreground() || !valid() || observation !== row) return
            val next = exchange(ticket)
            if (!foreground() || !valid()) return
            notice = when {
                next == null || !accept(next) -> "Keine Bestätigung. Status prüfen."
                action != null && next.revision <= row.revision -> "Änderung nicht bestätigt. Status prüfen."
                else -> ""
            }
        } catch (e: CancellationException) {
            if (!closed) notice = "Rückmeldung ausstehend. Kein automatischer Neuversand."
            throw e
        } catch (_: Exception) {
            if (!closed) notice = "Keine Bestätigung. Status prüfen."
        } finally {
            ticket?.let { writes.finish(it) }
            busy = false
            lock.unlock()
        }
    }

    // Entered once after a latched terminal signal from the original owner.
    suspend fun completed(): Boolean = lock.withLock {
        prompt = null
        if (!valid()) return@withLock false
        busy = true
        try {
            if (!terminal && !accept(exchange(null) ?: return@withLock false)) return@withLock false
            !closed && observation?.state == TranslationJobState.Completed
        } finally { busy = false }
    }

    fun close() {
        closed = true
        prompt = null
        writes.close()
        rights = emptySet()
    }
}
