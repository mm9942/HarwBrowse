package dev.harwbrowse

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember

// PROCESS_TEXT is untrusted. Never reuse an existing key or return the result.
internal fun selection(intent:Intent):String? = runCatching {
    if (intent.action!=Intent.ACTION_PROCESS_TEXT || intent.type!="text/plain" ||
        intent.data!=null || intent.clipData!=null) return null
    val raw=intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: return null
    if (raw.length !in 1..4000) return null
    raw.toString().takeIf { text -> text.isNotBlank() && text.length<=4000 &&
        text.none { (it.isISOControl() && it !in "\n\r\t") || it in '\u202a'..'\u202e' ||
            it in '\u2066'..'\u2069' } }
}.getOrNull()

class SelectionActivity: ComponentActivity() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        setResult(RESULT_CANCELED)
        val source=selection(intent)
        if (source==null) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme {
                val draft=remember { ManualTranslation().also { it.enterSource(source) } }
                TranslationScreen(draft,androidx.compose.runtime.rememberCoroutineScope(),
                    close={ finish() },external=true)
            }
        }
    }
}
