package dev.harwbrowse

import android.content.Context
import android.security.keystore.*
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

internal class LocalVault(private val id:String,private val validate:(List<String>)->Boolean, private val maxBytes:Int) {
    constructor(id:String,validate:(List<String>)->Boolean):this(id,validate,262144)
    private fun file(c: Context) = AtomicFile(File(c.noBackupFilesDir, id))
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")
    private fun generate() = KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(id, KeyProperties.PURPOSE_ENCRYPT or
            KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM")
            .setEncryptionPaddings("NoPadding").setKeySize(256).build())
    }.generateKey()

    @Synchronized fun read(c: Context): List<String>? = runCatching {
        val f = file(c)
        val key = store().getKey(id, null)
        if (!f.baseFile.exists() && !File(f.baseFile.path+".bak").exists()) return emptyList()
        val bytes = f.openRead().use { input ->
            val size=input.channel.size()
            check(size in 28L..maxBytes.toLong())
            ByteArray(size.toInt()).also { java.io.DataInputStream(input).readFully(it) }
        }
        val aes = cipher()
        aes.init(Cipher.DECRYPT_MODE, requireNotNull(key), GCMParameterSpec(128, bytes, 0, 12))
        aes.updateAAD(id.toByteArray())
        val data = JSONArray(String(aes.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        List(data.length()) { data.getString(it) }.also { check(validate(it)) }
    }.getOrNull()

    @Synchronized fun save(c: Context, urls: List<String>) = runCatching {
        check(validate(urls) && read(c) != null)
        val aes = cipher()
        aes.init(Cipher.ENCRYPT_MODE, store().getKey(id, null) ?: generate())
        check(aes.iv.size == 12)
        aes.updateAAD(id.toByteArray())
        val bytes = aes.iv + aes.doFinal(JSONArray(urls).toString().toByteArray())
        val f = file(c)
        check(bytes.size <= maxBytes)
        val out = f.startWrite()
        try {
            out.write(bytes)
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
        check(read(c) == urls)
    }.isSuccess

    @Synchronized fun delete(c: Context) = runCatching {
        val f=file(c)
        val cleared=runCatching {
            f.delete()
            check(listOf("",".bak",".new").none { File(f.baseFile.path+it).exists() })
        }.isSuccess
        val revoked=runCatching { store().apply { deleteEntry(id); check(!containsAlias(id)) } }.isSuccess
        check(cleared && revoked)
    }.isSuccess
}

internal object Favorites {
    internal fun valid(urls:List<String>) = urls.size <= 256 && urls.distinct().size == urls.size &&
        urls.all { it.length <= 512 && directOrigin(it) == it }
    val saved=LocalVault("harw.normal.favorites.v1",::valid)
    val history=LocalVault("harw.normal.history.v1",::valid)
}
/** Normal-profile, origin-only visit state. Private tabs receive a separate
 * disabled instance. This class owns no storage or network. All mutations
 * happen on the UI thread; a generation fences late initial reads. */
internal class OriginHistory(private val clock:()->Long={System.currentTimeMillis()}) {
    private var recording by mutableStateOf(false)
    var enabled:Boolean
        get()=recording
        set(value){if(recording!=value){recording=value;revision++}}
    private val counts=mutableStateMapOf<String,Int>()
    private val times=mutableStateMapOf<String,Long>()
    private var revision=0L
    val entries=Entries()

    inner class Entries:AbstractMutableList<String>() {
        private val rows=mutableStateListOf<String>()
        var generation=Any()
            private set
        override val size get()=rows.size
        override fun get(index:Int)=rows[index]
        override fun set(index:Int,element:String):String=rows.set(index,element).also{revision++}
        override fun add(index:Int,element:String){rows.add(index,element);revision++}
        override fun removeAt(index:Int)=rows.removeAt(index).also{revision++}
        override fun clear(){
            generation=Any();rows.clear();counts.clear();times.clear();revision++
        }
        fun forget(origin:String){
            generation=Any();counts.remove(origin);times.remove(origin);rows.remove(origin);revision++
        }
        fun restore(token:Any?,origins:List<String>):Boolean{
            if(token!==generation||!Favorites.valid(origins))return false
            for(origin in origins)if(origin !in rows&&rows.size<256){rows.add(origin);revision++}
            return true
        }
        internal fun hydrate(visits:List<OriginVisit>){
            generation=Any();rows.clear();counts.clear();times.clear()
            for(visit in visits){rows.add(visit.origin);counts[visit.origin]=visit.count;times[visit.origin]=visit.lastVisited}
            revision++
        }
    }

    fun loadToken():Long=revision
    fun restoreSnapshot(token:Long,snapshot:OriginHistorySnapshot):Boolean {
        if(token!=revision||!OriginHistoryCodec.valid(snapshot))return false
        entries.hydrate(snapshot.visits)
        enabled=snapshot.enabled
        return true
    }
    fun snapshot()=OriginHistorySnapshot(enabled,entries.map {OriginVisit(it,counts[it]?:0,times[it]?:0L)})
    fun clear(){enabled=false;entries.clear()}
    fun frequent()=entries.filter {(counts[it] ?: 0)>1}.sortedByDescending {counts[it] ?: 0}.take(4)
    fun committed(origin:String){
        if(!enabled||!Favorites.valid(listOf(origin)))return
        counts[origin]=((counts[origin]?:0)+1).coerceAtMost(1000000)
        times[origin]=clock().coerceAtLeast(1)
        entries.remove(origin);entries.add(0,origin)
        if(entries.size>256){val oldest=entries.removeAt(entries.lastIndex);counts.remove(oldest);times.remove(oldest)}
    }
}

// UI thread. A device-list read must not undo removals made while it ran.
internal fun restoreFavorites(
    current: MutableList<String>, atRequest: List<String>, loaded: List<String>
): Boolean {
    if (current != atRequest || !Favorites.valid(loaded)) return false
    for (origin in loaded) if (origin !in current && current.size < 256) current.add(origin)
    return true
}

@Composable
internal fun FavoriteControls(context:Context, favorites:MutableList<String>,vault:LocalVault=Favorites.saved,onForget:(String)->Unit={}) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Nur Sitzung. Speichern ersetzt die verschlüsselte Liste auf diesem Gerät.") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    val history = favorites as? OriginHistory.Entries
    var selectOrigin by remember { mutableStateOf(false) }
    fun perform(action:String) {
        val token = history?.generation
        busy=true
        val snapshot=favorites.toList()
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO) {
                    when(action) {
                        "save" -> if (vault.save(context,snapshot)) snapshot else null
                        "delete" -> if (vault.delete(context)) emptyList() else null
                        else -> vault.read(context)
                    }
                }
                status=when {
                    result==null -> "Nicht bestätigt · Speicher oder Schlüssel nicht verfügbar. Löschung ggf. teilweise."
                    action=="save" -> "Gespeichert · ${snapshot.size} Adressen"
                    action=="delete" -> "Geräteliste und Schlüssel gelöscht. Sitzung bleibt erhalten."
                    history != null && !history.restore(token, result) ->
                        "Laden verworfen. Der Sitzungsverlauf wurde inzwischen geändert."
                    history == null && !restoreFavorites(favorites, snapshot, result) ->
                        "Laden verworfen. Die Favoriten wurden inzwischen geändert."
                    else -> "Geladen · ${result.size} Adressen"
                }
            } finally { busy=false }
        }
    }
    Text(status,style=MaterialTheme.typography.bodySmall)
    MenuRow("browser","Laden",!busy) {perform("load")}
    MenuRow("edit","Geräteliste ersetzen",!busy && favorites.isNotEmpty()) {confirm="save"}
    MenuRow("close","Geräteliste löschen",!busy) {confirm="delete"}
    if (history != null) {
        MenuRow("close", "Einzelne Adresse aus der Sitzung entfernen", !busy && history.isNotEmpty()) {
            selectOrigin = true
        }
        if (selectOrigin) AlertDialog(
            onDismissRequest = { selectOrigin = false },
            title = { Text("Aus dem Sitzungsverlauf entfernen") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Die gewählte Adresse und ihre Aufrufzahl werden entfernt. Geräteliste, offene Tabs und deren Navigation bleiben erhalten.")
                    history.toList().forEach { origin ->
                        TextButton({
                            history.forget(origin)
                            onForget(origin)
                            selectOrigin = false
                            status = "Adresse aus der Sitzung entfernt."
                        }) { Text(origin) }
                    }
                }
            },
            confirmButton = { TextButton({ selectOrigin = false }) { Text("Abbrechen") } }
        )
    }
    if(confirm!="") AlertDialog(onDismissRequest={confirm=""},
        title={Text(if(confirm=="save") "Geräteliste ersetzen?" else "Geräteliste löschen?")},
        confirmButton={TextButton({val op=confirm;confirm="";perform(op)}) {Text(if(confirm=="save") "Ersetzen" else "Löschen")}},
        dismissButton={TextButton({confirm=""}) {Text("Abbrechen")}})
}
