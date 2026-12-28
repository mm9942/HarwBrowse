package dev.harwbrowse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private fun HarwPageChoice.recipient(endpoint: String): String {
    val account = accountRef?.let { " · Konto …" + it.takeLast(10) }.orEmpty()
    return "$provider / $model · $endpoint$account"
}

@Composable
private fun AnalysisRecipient(call: AnalysisCall, reserved: Boolean) {
    val range = call.range
    Text("${range.role.title} · Text ${range.first + 1}–${range.first + range.count}",
        style = MaterialTheme.typography.titleSmall)
    Text(call.choice.recipient(call.endpoint),
        style = MaterialTheme.typography.bodySmall)
    val limit = if (reserved) "bis zu " else ""
    Text("$limit${call.inputBytes} Byte · max. ${call.outputLimit} Ausgabetoken",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun PageAnalysisReviewPanel(review: PageAnalysisReview, candidate: CandidateReview? = null) {
    if (candidate == null) {
        Text("Nur diese Seite · bis zu ${review.requests} Modellanfragen",
            style = MaterialTheme.typography.titleMedium)
        Text("Bis zu ${review.inputBytes} Byte Textdaten und ${review.outputTokens} Ausgabetoken. " +
            "Anweisungen und Protokolldaten kommen hinzu. Jede Anfrage kann Kosten verursachen.")
        if (review.document.choice.accountRef != null || (review.before + review.checks).any { it.choice.accountRef != null }) {
            Text("ChatGPT nutzt deinen Tarif. Die App prüft die Tokenmenge erst nach der Antwort.")
        }
        review.before.forEach { AnalysisRecipient(it, false) }
        val document = review.document
        Text("Übersetzung · alle ${document.count} Textbausteine · ${document.requests} Anfragen",
            style = MaterialTheme.typography.titleSmall)
        Text(document.choice.recipient(document.endpoint))
        Text("Bis zu ${document.inputBytes} Byte · max. ${document.reservedOutputTokens} Ausgabetoken",
            style = MaterialTheme.typography.bodySmall)
        if (review.before.isNotEmpty()) {
            Text("Dieser Übersetzungsanbieter erhält auch passende Hinweise aus den gewählten Voranalysen. " +
                "Bis zu $HINT_BYTES_PER_BATCH Byte pro Anfrage sind schon eingerechnet.")
        }
        if (review.checks.isNotEmpty()) {
            Text("Die Überprüfung erhält Original und Übersetzung erst nach einer weiteren Freigabe.")
            review.checks.forEach { AnalysisRecipient(it, true) }
        }
        Text("Originaltexte", style = MaterialTheme.typography.titleSmall)
    } else {
        Text("Übersetzung vor Überprüfung", style = MaterialTheme.typography.titleMedium)
        Text("Die folgenden Anfragen senden die angegebenen Originaltexte und Übersetzungen gemeinsam. " +
            "Weitere Kosten sind möglich. Bei Einwänden wird die Seite nicht geändert.")
        candidate.calls.forEach { AnalysisRecipient(it, false) }
    }
    key(candidate) {
        Column(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
            review.frame.slots.forEachIndexed { i, slot ->
                Text("${i + 1}. ${slot.text}", style = MaterialTheme.typography.bodySmall)
                if (candidate != null) Text(candidate.values[i], style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
