package dev.harwbrowse

import android.content.Context
import androidx.compose.runtime.*
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Normal active-session recovery is distinct from a manual layout copy.
 * Nothing is read from the DOM or saved for private/demo tabs. No POST body,
 * query, fragment, credentials, title, raw WebView Bundle or model grant. */
internal data class RecoverySource(val url:String,val privateMode:Boolean,val demo:Boolean,val scripts:Boolean,
    val pinned:Boolean=false,val category:String="",val topic:String="",val workLabel:String="")
internal data class RecoveryTab(val url:String,val scripts:Boolean,val pinned:Boolean=false,
    val category:String="",val topic:String="",val workLabel:String="")
internal data class ActiveSessionSnapshot(val enabled:Boolean,val selected:Int,val tabs:List<RecoveryTab>)

internal object ActiveSessionCodec {
    private const val MAX=8
    private val secretSegment=Regex("(?i)(login|sign.?in|oauth|auth|account|reset|callback|password|token|payment|checkout|session)")
    fun safeUrl(raw:String):String? {
        if(raw.isEmpty())return ""
        val origin=directOrigin(raw)?.takeIf{it.length<=512} ?: return null
        if(raw.length>2048)return origin
        val uri=runCatching { URI(raw) }.getOrNull() ?: return origin
        val path=uri.rawPath.ifEmpty{"/"}
        if(uri.rawQuery!=null || uri.rawFragment!=null || uri.rawUserInfo!=null ||
            !path.matches(Regex("/[A-Za-z0-9._~/-]*")) || path.split('/').any{secretSegment.matches(it)})return origin
        val candidate=origin+path
        return if(runCatching {ArticleApproval.foregroundEligibleUrl(candidate,origin)}.getOrDefault(false))candidate else origin
    }
    private fun label(value:String,limit:Int):String=value.takeIf {it.length<=limit &&
        it.toByteArray().toString(Charsets.UTF_8)==it && it.none{c->c.isISOControl()||c in '\u202a'..'\u202e'||c in '\u2066'..'\u2069'}} ?: ""
    fun capture(enabled:Boolean,sources:List<RecoverySource>,selected:Int):ActiveSessionSnapshot {
        if(!enabled)return ActiveSessionSnapshot(false,0,emptyList())
        val rows=sources.withIndex().mapNotNull{(i,s)->
            if(s.privateMode||s.demo)null else safeUrl(s.url)?.let{url->i to RecoveryTab(url,s.scripts,s.pinned,
                label(s.category,40),label(s.topic,60),label(s.workLabel,100))}
        }.take(MAX)
        return ActiveSessionSnapshot(true,rows.indexOfFirst{it.first==selected}.coerceAtLeast(0),rows.map{it.second})
    }
    private fun valid(s:ActiveSessionSnapshot):Boolean = s.tabs.size<=MAX &&
        (if(s.tabs.isEmpty())s.selected==0 else s.selected in s.tabs.indices) &&
        (s.enabled||s.tabs.isEmpty()) && s.tabs.all{ r ->
            safeUrl(r.url)==r.url || r.url.isNotEmpty() && directOrigin(r.url)==r.url
        } && s.tabs.all{r->label(r.category,40)==r.category && label(r.topic,60)==r.topic && label(r.workLabel,100)==r.workLabel}
    fun encode(s:ActiveSessionSnapshot):List<String>{
        require(valid(s))
        return listOf(JSONObject().put("format",1).put("enabled",s.enabled).put("selected",s.selected).toString())+
            s.tabs.map{JSONObject().put("url",it.url).put("scripts",it.scripts).put("pinned",it.pinned)
                .put("category",it.category).put("topic",it.topic).put("work",it.workLabel).toString()}
    }
    fun decode(fields:List<String>):ActiveSessionSnapshot?=runCatching{
        if(fields.isEmpty())return ActiveSessionSnapshot(true,0,emptyList())
        require(fields.size in 1..MAX+1 && fields.sumOf{it.length.toLong()}<=32768)
        val header=JSONObject(fields.first())
        require(header.keys().asSequence().toSet()==setOf("format","enabled","selected")&&header.getInt("format")==1&&header.get("enabled") is Boolean)
        val index=header.get("selected") as Number;require(index.toDouble()==index.toInt().toDouble())
        val rows=fields.drop(1).map{raw->
            val row=JSONObject(raw)
            require(row.keys().asSequence().toSet()==setOf("url","scripts","pinned","category","topic","work") &&
                row.get("scripts") is Boolean && row.get("pinned") is Boolean)
            RecoveryTab(row.getString("url"),row.getBoolean("scripts"),row.getBoolean("pinned"),
                row.getString("category"),row.getString("topic"),row.getString("work"))
        }
        ActiveSessionSnapshot(header.getBoolean("enabled"),index.toInt(),rows).also{require(valid(it))}
    }.getOrNull()
    val vault=LocalVault("harw.normal.active-session.v1",{decode(it)!=null},128*1024)
}

/** A verified read precedes every session writer. Superseded Activities must
 * not overwrite the new Activity's checkpoint; writes serialize and atomically
 * replace the encrypted LocalVault. */
internal class ActiveSessionPersistence(private val read:suspend ()->List<String>?,
    private val write:suspend (List<String>)->Boolean, private val gate:Gate=Gate()) {
    class Gate {val lock=Mutex();var owner:Any?=null}
    private val token=Any()
    private var saved:ActiveSessionSnapshot?=null
    var notice by mutableStateOf("Tab-Sitzung wird geladen …")
        private set
    suspend fun load():ActiveSessionSnapshot?=gate.lock.withLock {
        gate.owner=null
        val value=read()?.let(ActiveSessionCodec::decode)
        if(value==null) {notice="Gesicherte Tab-Sitzung ist nicht lesbar. Keine Überschreibung.";return@withLock null}
        gate.owner=token;saved=value;notice="";value
    }
    suspend fun save(snapshot:ActiveSessionSnapshot):Boolean=gate.lock.withLock {
        if(gate.owner!==token || saved==null)return@withLock false
        if(snapshot==saved)return@withLock true
        val payload=runCatching{ActiveSessionCodec.encode(snapshot)}.getOrNull() ?: return@withLock false
        if(!write(payload)){notice="Tab-Sitzung konnte nicht gesichert werden.";return@withLock false}
        saved=snapshot;notice="";true
    }
    fun interruptedRestoration(){notice="Gesicherte Sitzung bleibt erhalten; Wiederherstellung beim nächsten Start."}
    companion object {
        private val deviceGate=Gate()
        fun device(context:Context):ActiveSessionPersistence {
            val app=context.applicationContext
            return ActiveSessionPersistence({withContext(Dispatchers.IO){ActiveSessionCodec.vault.read(app)}},
                {fields->withContext(Dispatchers.IO){ActiveSessionCodec.vault.save(app,fields)}},deviceGate)
        }
    }
}
