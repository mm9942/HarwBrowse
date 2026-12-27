package dev.harwbrowse.translation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class TranslationJobState { Pending, Ready, Running, Completed, Blocked, Failed, Cancelled }

// JobResponse.Status has no job id. Bind at the native call site, never by "latest job".
internal data class TranslationJobObservation(
    val jobHandle: String, val state: TranslationJobState, val revision: ULong
) {
    override fun toString() = "TranslationJobObservation($state, $revision)"
}

internal enum class TranslationJobUpdate { Accepted, Duplicate, Stale, ForeignJob, Conflict, Terminal, Closed }

// Deliver authenticated callbacks on the owner thread. The wire has no percentage.
internal class TranslationJobProjection(private val handle: String) {
    init { require(handle.isNotBlank()) }

    var current by mutableStateOf<TranslationJobObservation?>(null)
        private set

    fun accept(next: TranslationJobObservation): TranslationJobUpdate {
        if (next.jobHandle != handle) return TranslationJobUpdate.ForeignJob
        val before = current
        if (before != null) {
            if (before.revision > next.revision) return TranslationJobUpdate.Stale
            if (before == next) return TranslationJobUpdate.Duplicate
            if (before.revision == next.revision) return TranslationJobUpdate.Conflict
            if (before.state in setOf(TranslationJobState.Completed, TranslationJobState.Failed,
                    TranslationJobState.Cancelled)) return TranslationJobUpdate.Terminal
        }
        current = next
        return TranslationJobUpdate.Accepted
    }
}

// Native UI can keep the job visible while the browser displays a different tab.
// No timer, percentage estimate or implicit status request.
@Composable
internal fun TranslationJobProgress(job: PageJobPipeline, refresh: () -> Unit) {
    val label = when (job.step) {
        PageJobStep.Closed -> when (job.progress?.state) {
            TranslationJobState.Cancelled -> "Auftrag abgebrochen"
            TranslationJobState.Failed -> "Auftrag fehlgeschlagen"
            else -> "Auftrag geschlossen"
        }
        PageJobStep.Prepared -> "Freigabe ausstehend"
        PageJobStep.Committed -> "Ergebnis hinterlegt"
        PageJobStep.Delivered -> "Ergebnis an die Seitenprüfung übergeben"
        else -> when (job.progress?.state) {
            TranslationJobState.Pending -> "Wartet auf Freigabe oder Fortsetzung"
            TranslationJobState.Ready -> "Bereit"
            TranslationJobState.Running -> "Übersetzung läuft"
            TranslationJobState.Completed -> "Übersetzung abgeschlossen"
            TranslationJobState.Blocked -> "Auftrag blockiert"
            TranslationJobState.Failed -> "Auftrag fehlgeschlagen"
            TranslationJobState.Cancelled -> "Auftrag abgebrochen"
            null -> "Status unbestätigt"
        }
    }
    Column {
        Text(label)
        if (job.step == PageJobStep.Submitted || job.step == PageJobStep.ObserveOnly) {
            TextButton(onClick = refresh) { Text("Status prüfen") }
        }
    }
}
