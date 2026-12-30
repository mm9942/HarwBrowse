package dev.harwbrowse

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Explicit favorites are durable and encrypted by the existing LocalVault.
 * No write can replace an unreadable saved list. UI sees only committed rows. */
internal class PersistentFavorites(private val read:suspend ()->List<String>?,
                                   private val save:suspend (List<String>)->Boolean) {
    private val lock=Mutex()
    var entries by mutableStateOf<List<String>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private suspend fun ensureLoaded():Boolean {
        if(loaded)return true
        val current=read()?.takeIf(Favorites::valid) ?: return false
        entries=current.toList();loaded=true;return true
    }
    suspend fun load():Boolean=lock.withLock {ensureLoaded()}
    private suspend fun change(build:(List<String>)->List<String>?):Boolean=lock.withLock {
        if(!ensureLoaded())return@withLock false
        val next=build(entries)?.takeIf(Favorites::valid) ?: return@withLock false
        if(next==entries)return@withLock true
        if(!save(next))return@withLock false
        entries=next.toList();true
    }
    suspend fun toggle(origin:String)=change {rows->
        if(!Favorites.valid(listOf(origin))) null
        else if(origin in rows) rows-origin else if(rows.size<256) rows+origin else null
    }
    suspend fun remove(origin:String)=change {it-origin}
    suspend fun clear()=change {emptyList()}
}

internal data class SavedChat(val id:String,val createdAt:Long,val lines:List<String>)
internal data class ChatHistorySnapshot(val selected:String?,val chats:List<SavedChat>)
/** Only completed, ordinary in-app conversations; not drafts, model config,
 * credentials, browser contents, or remote-owned session transcripts. */
internal object ChatHistoryCodec {
    const val MAX_CHATS=12
    private const val MAX_LINES=200
    private const val MAX_LINE=262144
    private const val MAX_PAYLOAD=2*1024*1024
    private fun validId(id:String)=runCatching {UUID.fromString(id).toString()==id}.getOrDefault(false)
    private fun valid(snapshot:ChatHistorySnapshot):Boolean {
        if(snapshot.chats.size>MAX_CHATS || snapshot.chats.map{it.id}.distinct().size!=snapshot.chats.size ||
            snapshot.selected!=null && snapshot.chats.none{it.id==snapshot.selected})return false
        var size=0L
        return snapshot.chats.all {chat->
            validId(chat.id)&&chat.createdAt>0&&chat.lines.size in 2..MAX_LINES&&chat.lines.size%2==0&&
                chat.lines.withIndex().all {(i,line)->
                    size+=line.toByteArray().size
                    val prefix=if(i%2==0) "Du · " else if(line.startsWith("OpenAI · ")) "OpenAI · " else if(line.startsWith("ChatGPT · ")) "ChatGPT · " else "Harw · "
                    line.length<=MAX_LINE&&line.startsWith(prefix)&&line.removePrefix(prefix).isNotBlank()&&
                        line.toByteArray().toString(Charsets.UTF_8)==line&&size<=MAX_PAYLOAD
                }
        }
    }
    fun encode(snapshot:ChatHistorySnapshot):List<String> {
        require(valid(snapshot))
        return listOf(JSONObject().put("schema",1).put("selected",snapshot.selected?:JSONObject.NULL).toString())+
            snapshot.chats.map {chat->JSONObject().put("id",chat.id).put("created",chat.createdAt)
                .put("lines",JSONArray(chat.lines)).toString()}
    }
    fun decode(encoded:List<String>):ChatHistorySnapshot?=runCatching {
        if(encoded.isEmpty())return ChatHistorySnapshot(null,emptyList())
        require(encoded.size<=MAX_CHATS+1&&encoded.sumOf{it.length.toLong()}<=MAX_PAYLOAD*2L)
        val header=JSONObject(encoded.first())
        require(header.keys().asSequence().toSet()==setOf("schema","selected")&&header.getInt("schema")==1)
        val selected=if(header.isNull("selected"))null else header.getString("selected")
        val chats=encoded.drop(1).map {raw->
            val row=JSONObject(raw);require(row.keys().asSequence().toSet()==setOf("id","created","lines"))
            val lines=row.getJSONArray("lines");require(lines.length() in 2..MAX_LINES)
            SavedChat(row.getString("id"),row.getLong("created"),List(lines.length()){lines.getString(it)})
        }
        ChatHistorySnapshot(selected,chats).also {require(valid(it))}
    }.getOrNull()
    val vault=LocalVault("harw.normal.chat-history.v1",{decode(it)!=null},4*1024*1024)
}


internal data class OriginVisit(val origin:String,val count:Int,val lastVisited:Long)
internal data class OriginHistorySnapshot(val enabled:Boolean,val visits:List<OriginVisit>)

/** Encrypted bounded origin-only history. The header records the explicit
 * recording choice even for an empty list. A legacy manual list can be
 * imported once, as unknown count/time, without turning recording on. */
internal object OriginHistoryCodec{
    fun valid(value:OriginHistorySnapshot)=Favorites.valid(value.visits.map{it.origin})&&
        value.visits.all{it.count in 0..1000000&&it.lastVisited>=0&&
            ((it.count==0&&it.lastVisited==0L)||(it.count>0&&it.lastVisited>0L))}
    fun encode(value:OriginHistorySnapshot):List<String>{
        require(valid(value))
        return listOf(JSONObject().put("schema",2).put("recording",value.enabled).toString())+
            value.visits.map{JSONObject().put("origin",it.origin).put("count",it.count)
                .put("last",it.lastVisited).toString()}
    }
    fun decode(encoded:List<String>):OriginHistorySnapshot?=runCatching{
        if(encoded.isEmpty())return OriginHistorySnapshot(false,emptyList())
        require(encoded.size<=257&&encoded.sumOf{it.length.toLong()}<=262144)
        val header=JSONObject(encoded.first())
        require(header.keys().asSequence().toSet()==setOf("schema","recording")&&header.getInt("schema")==2&&
            header.get("recording") is Boolean)
        val visits=encoded.drop(1).map{raw->
            val row=JSONObject(raw)
            require(row.keys().asSequence().toSet()==setOf("origin","count","last"))
            val count=row.get("count") as Number;val last=row.get("last") as Number
            require(count.toDouble()==count.toInt().toDouble()&&last.toDouble()==last.toLong().toDouble())
            OriginVisit(row.getString("origin"),count.toInt(),last.toLong())
        }
        OriginHistorySnapshot(header.getBoolean("recording"),visits).also{require(valid(it))}
    }.getOrNull()
    fun legacy(origins:List<String>):OriginHistorySnapshot?=
        origins.takeIf(Favorites::valid)?.let{OriginHistorySnapshot(false,it.map{origin->OriginVisit(origin,0,0)})}
    val vault=LocalVault("harw.normal.origin-history.v2",{decode(it)!=null},512*1024)
}

/** One serialized writer per normal-profile history. It never writes before a
 * verified initial read, never resurrects a deleted generation, and never
 * treats a failed write or key deletion as confirmed persistence. */
internal class OriginHistoryPersistence(
    private val history:OriginHistory,private val read:suspend ()->List<String>?,
    private val legacy:suspend ()->List<String>?,private val save:suspend (List<String>)->Boolean,
    private val erase:suspend ()->Boolean,private val defaultRecording:Boolean=false,
    private val clearPending:()->Boolean={false},private val markClearPending:(Boolean)->Boolean={true},
    private val recordingPaused:()->Boolean={false},
    private val writeRecordingPaused:(Boolean)->Boolean={true}
){
    private val writer=Mutex()
    var ready by mutableStateOf(false)
        private set
    var notice by mutableStateOf("Verlauf wird geladen …")
        private set
    var clearRequest by mutableLongStateOf(0L)
        private set
    private var handled=0L
    private var clearMarked=false
    private fun mark(value:Boolean)=try {markClearPending(value)} catch (_:RuntimeException){false}
    private var saved:OriginHistorySnapshot?=null
    fun setRecording(enabled:Boolean){
        if(!ready)return
        val confirmed=try {writeRecordingPaused(!enabled)} catch (_:RuntimeException){false}
        if(enabled && !confirmed){
            notice="Aufzeichnung konnte nicht aktiviert werden."
            return
        }
        history.enabled=enabled
        if(!confirmed)notice="Aufzeichnung pausiert. Speicherung der Einstellung nicht bestätigt."
    }
    fun requestClear(){
        ready=false
        history.clear()
        notice="Verlauf wird auf diesem Gerät gelöscht …"
        clearMarked=mark(true)
        if(!clearMarked)notice="Löschauftrag konnte nicht gesichert werden. Erneut löschen."
        clearRequest++
    }
    suspend fun initialize()=writer.withLock {initializeLocked()}
    private suspend fun initializeLocked(){
        if(try {clearPending()} catch (_:RuntimeException){true}){
            history.clear()
            notice="Frühere Löschung nicht bestätigt. Erneut löschen, um den Gerätespeicher zu bereinigen."
            return
        }
        val token=history.loadToken()
        val encoded=read()
        if(encoded==null){notice="Verlauf ist nicht lesbar. Vorhandene Daten bleiben unverändert.";return}
        val snapshot=if(encoded.isEmpty())legacy()?.let(OriginHistoryCodec::legacy)?.let {
            if(it.visits.isEmpty()&&defaultRecording)it.copy(enabled=true)else it
        } else OriginHistoryCodec.decode(encoded)
        if(snapshot==null){notice="Gespeicherter Verlauf ist nicht lesbar. Vorhandene Daten bleiben unverändert.";return}
        val paused=try {recordingPaused()} catch (_:RuntimeException){true}
        val restored=if(paused) snapshot.copy(enabled=false) else snapshot
        if(!history.restoreSnapshot(token,restored)||clearRequest!=0L)return
        // Persist a header even for an empty migration so an old manual list
        // cannot be imported again after subsequent removals.
        if(encoded.isEmpty()&&!save(OriginHistoryCodec.encode(snapshot))){
            notice="Verlauf konnte nicht verschlüsselt gespeichert werden.";return
        }
        if(clearRequest!=0L)return
        saved=snapshot
        ready=true
        notice=""
    }
    suspend fun persist(snapshot:OriginHistorySnapshot,request:Long)=writer.withLock {persistLocked(snapshot,request)}
    private suspend fun persistLocked(snapshot:OriginHistorySnapshot,request:Long){
        if(request<clearRequest)return
        if(request>handled){
            handled=request
            val blank=OriginHistorySnapshot(false,emptyList())
            // Erase the previous manual vault before deleting the replacement.
            // If that fails, do not delete the replacement and revive old data.
            if(clearMarked&&erase()&&save(OriginHistoryCodec.encode(blank))&&(clearRequest!=request||mark(false))){
                if(clearRequest==request)clearMarked=false
                saved=blank
                if(clearRequest==request){ready=true;notice=""}
            }else{
                ready=false
                notice="Löschung nicht vollständig bestätigt. Erneut löschen, um den Gerätespeicher zu bereinigen."
            }
            return
        }
        if(!ready||snapshot==saved)return
        notice="Verlauf wird verschlüsselt gespeichert …"
        if(save(OriginHistoryCodec.encode(snapshot))){
            saved=snapshot
            notice=""
        }else notice="Verlauf konnte nicht vollständig gespeichert werden."
    }
}
