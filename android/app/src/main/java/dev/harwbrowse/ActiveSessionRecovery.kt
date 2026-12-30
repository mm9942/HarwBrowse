package dev.harwbrowse

import android.content.Context
import androidx.compose.runtime.*
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Normal active-session recovery is distinct from a manual layout copy.
 * Nothing is read from the DOM or saved for private/demo tabs. No POST body,
 * query, fragment, credentials, title, raw WebView Bundle or model grant. */
internal data class RecoverySource(val url:String,val privateMode:Boolean,val demo:Boolean,val scripts:Boolean,
    val pinned:Boolean=false,val category:String="",val topic:String="",val workLabel:String="",
    val liveId:String?=null)
internal data class RecoveryTab(val url:String,val scripts:Boolean,val pinned:Boolean=false,
    val category:String="",val topic:String="",val workLabel:String="")

// Keep creation order intact for the quick switcher. Manual ranks are a
// subset of the saved slots, since tabs opened after a move have no rank.
// Neither live IDs nor holes left by excluded tabs belong on disk.
internal data class ActiveSessionSnapshot(val enabled:Boolean,val selected:Int,val tabs:List<RecoveryTab>,
    val manual:List<Int> = emptyList(),val sort:TabSort=TabSort.Newest,
    val grouping:OverviewGrouping=OverviewGrouping.Flat) {
    fun restoredOrder(newIds:List<String>):List<String> {
        require(newIds.size==tabs.size)
        return manual.map { newIds[it] }
    }
}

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
    fun capture(enabled:Boolean,sources:List<RecoverySource>,selected:Int,
        manualOrder:List<String> = emptyList(),sort:TabSort=TabSort.Newest,
        grouping:OverviewGrouping=OverviewGrouping.Flat):ActiveSessionSnapshot {
        if(!enabled)return ActiveSessionSnapshot(false,0,emptyList())
        val rows=sources.withIndex().mapNotNull{(i,s)->
            if(s.privateMode||s.demo)null else safeUrl(s.url)?.let{url->i to RecoveryTab(url,s.scripts,s.pinned,
                label(s.category,40),label(s.topic,60),label(s.workLabel,100))}
        }.take(MAX)
        if(rows.isEmpty())return ActiveSessionSnapshot(true,0,emptyList())
        val manual=manualOrder.mapNotNull { id ->
            rows.indexOfFirst { (index,_) -> sources[index].liveId==id }.takeIf { it>=0 }
        }.distinct()
        return ActiveSessionSnapshot(true,rows.indexOfFirst{it.first==selected}.coerceAtLeast(0),
            rows.map{it.second},manual,sort,grouping)
    }
    private fun valid(s:ActiveSessionSnapshot):Boolean = s.tabs.size<=MAX &&
        (if(s.tabs.isEmpty())s.selected==0 else s.selected in s.tabs.indices) &&
        s.manual.size<=s.tabs.size && s.manual.distinct().size==s.manual.size &&
        s.manual.all {it in s.tabs.indices} &&
        (s.tabs.isNotEmpty() || (s.sort==TabSort.Newest && s.grouping==OverviewGrouping.Flat)) &&
        (s.enabled||s.tabs.isEmpty()) && s.tabs.all{ r ->
            safeUrl(r.url)==r.url || r.url.isNotEmpty() && directOrigin(r.url)==r.url
        } && s.tabs.all{r->label(r.category,40)==r.category && label(r.topic,60)==r.topic && label(r.workLabel,100)==r.workLabel}
    fun encode(s:ActiveSessionSnapshot):List<String>{
        require(valid(s))
        return listOf(JSONObject().put("format",2).put("enabled",s.enabled).put("selected",s.selected)
            .put("manual",JSONArray(s.manual)).put("sort",s.sort.name).put("grouping",s.grouping.name).toString())+
            s.tabs.map{JSONObject().put("url",it.url).put("scripts",it.scripts).put("pinned",it.pinned)
                .put("category",it.category).put("topic",it.topic).put("work",it.workLabel).toString()}
    }
    fun decode(fields:List<String>):ActiveSessionSnapshot?=runCatching{
        if(fields.isEmpty())return ActiveSessionSnapshot(true,0,emptyList())
        require(fields.size in 1..MAX+1 && fields.sumOf{it.length.toLong()}<=32768)
        val header=JSONObject(fields.first())
        val format=header.get("format") as Int
        val keys=setOf("format","enabled","selected")
        require(format==1 || format==2)
        require(header.keys().asSequence().toSet()==if(format==1)keys else keys+setOf("manual","sort","grouping"))
        val enabled=header.get("enabled") as Boolean
        val index=header.get("selected") as Int
        val rows=fields.drop(1).map{raw->
            val row=JSONObject(raw)
            require(row.keys().asSequence().toSet()==setOf("url","scripts","pinned","category","topic","work") &&
                row.get("scripts") is Boolean && row.get("pinned") is Boolean)
            RecoveryTab(row.getString("url"),row.getBoolean("scripts"),row.getBoolean("pinned"),
                row.getString("category"),row.getString("topic"),row.getString("work"))
        }
        // Version 1 stored no layout. Treat it as automatic sorting.
        val snapshot=if(format==1) ActiveSessionSnapshot(enabled,index,rows) else {
            val ranks=header.getJSONArray("manual")
            require(ranks.length()<=rows.size)
            ActiveSessionSnapshot(enabled,index,rows,List(ranks.length()){ranks.get(it) as Int},
                TabSort.valueOf(header.get("sort") as String),
                OverviewGrouping.valueOf(header.get("grouping") as String))
        }
        snapshot.also{require(valid(it))}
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
    private var pendingRestore: ActiveSessionSnapshot? = null

    enum class RestoreResult { Ready, Deferred, Unavailable }

    var notice by mutableStateOf("Tab-Sitzung wird geladen …")
        private set
    suspend fun load():ActiveSessionSnapshot?=gate.lock.withLock {
        gate.owner=null
        saved=null
        pendingRestore=null
        val value=read()?.let(ActiveSessionCodec::decode)
        if(value==null) {notice="Gesicherte Tab-Sitzung ist nicht lesbar. Keine Überschreibung.";return@withLock null}
        gate.owner=token
        saved=value
        pendingRestore=value.takeIf { it.enabled && it.tabs.isNotEmpty() }
        notice=""
        value
    }
    suspend fun save(snapshot:ActiveSessionSnapshot):Boolean=gate.lock.withLock {
        if(gate.owner!==token || saved==null || pendingRestore!=null)return@withLock false
        if(snapshot==saved)return@withLock true
        val payload=runCatching{ActiveSessionCodec.encode(snapshot)}.getOrNull() ?: return@withLock false
        if(!write(payload)){notice="Tab-Sitzung konnte nicht gesichert werden.";return@withLock false}
        saved=snapshot;notice="";true
    }
    /**
     * Retry from current capacity. Allocate without publishing; install must be atomic,
     * return false without taking ownership, and never throw after taking ownership.
     */
    suspend fun <T : Any> retryRestoration(
        capacity: Int,
        create: (RecoveryTab) -> T?,
        prepare: (T, RecoveryTab) -> Boolean,
        dispose: (T) -> Unit,
        install: (ActiveSessionSnapshot, List<T>) -> Boolean
    ): RestoreResult = gate.lock.withLock {
        if (gate.owner !== token) return@withLock RestoreResult.Unavailable
        val snapshot = pendingRestore ?: return@withLock RestoreResult.Ready
        if (snapshot.tabs.size > capacity) {
            interruptedRestoration()
            return@withLock RestoreResult.Deferred
        }
        val candidates = mutableListOf<T>()
        var installed = false
        try {
            for (row in snapshot.tabs) {
                val candidate = create(row) ?: return@withLock RestoreResult.Deferred
                candidates.add(candidate)
                if (!prepare(candidate, row)) return@withLock RestoreResult.Deferred
            }
            if (!install(snapshot, candidates.toList())) return@withLock RestoreResult.Deferred
            installed = true
            pendingRestore = null
            notice = ""
            RestoreResult.Ready
        } finally {
            if (!installed) {
                candidates.asReversed().forEach { candidate ->
                    try { dispose(candidate) } catch (_: RuntimeException) { /* Continue releasing candidates. */ }
                }
                interruptedRestoration()
            }
        }
    }

    fun interruptedRestoration(){notice="Gesicherte Sitzung bleibt erhalten; Wiederherstellung kann erneut versucht werden."}
    companion object {
        private val deviceGate=Gate()
        fun device(context:Context):ActiveSessionPersistence {
            val app=context.applicationContext
            return ActiveSessionPersistence({withContext(Dispatchers.IO){ActiveSessionCodec.vault.read(app)}},
                {fields->withContext(Dispatchers.IO){ActiveSessionCodec.vault.save(app,fields)}},deviceGate)
        }
    }
}
