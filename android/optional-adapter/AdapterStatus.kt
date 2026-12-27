package dev.harwbrowse

import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dev.harwbrowse.adapter.BrowserPreview
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.*
import uniffi.harw_app_adapter.Outcome

internal fun verifiedLibraries(apk:String):Boolean = ZipFile(apk).use { zip ->
    mapOf("libharw_app_adapter_ffi.so" to "9e2c0a3a765c823fc9dd989556ff5b26abd4fcb777282b9f251f9a762e3d6e77",
        "libjnidispatch.so" to "abc26e994517bcaa3309acdb0a27373864086c7569c89d3087b8626fada9ef06").all { (name,expected) ->
        val entry=zip.getEntry("lib/arm64-v8a/$name") ?: return@all false
        val digest=MessageDigest.getInstance("SHA-256")
        zip.getInputStream(entry).use { input ->
            val block=ByteArray(8192)
            while (true) {
                val n=input.read(block)
                if(n<0) break
                digest.update(block,0,n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }==expected
    }
}

@Composable
internal fun AdapterStatus() {
    val apk=LocalContext.current.applicationInfo.sourceDir
    val scope=rememberCoroutineScope()
    var status by remember { mutableStateOf("Noch nicht geprüft") }
    var busy by remember { mutableStateOf(false) }
    Text("Harw · lokaler ARM64-Selbsttest · nur „${BrowserPreview.exactText}“ · ohne Website, Netzwerk oder KI")
    TextButton({
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check("arm64-v8a" in Build.SUPPORTED_ABIS && verifiedLibraries(apk))
                    checkNotNull(BrowserPreview.open(true)).use { preview ->
                        check(preview.start()==Outcome.PENDING)
                        check(preview.observe()==Outcome.PENDING)
                        check(preview.review(BrowserPreview.exactText)==Outcome.REVIEWED)
                        check(preview.observe()==Outcome.REVIEWED)
                    }
                }
                status="Lokale Vorschau geprüft · keine Kopplung"
            } catch(e:CancellationException) { throw e }
            catch (_:LinkageError) { status="Native Bibliothek nicht verfügbar" }
            catch (_:Exception) { status="Lokale Vorschau nicht bestätigt" }
            finally { busy=false }
        }
    },enabled=!busy) { Text("Lokale Vorschau prüfen") }
    Text(status)
}
