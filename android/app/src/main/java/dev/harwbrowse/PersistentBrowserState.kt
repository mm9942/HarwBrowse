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
                    val prefix=if(i%2==0) "Du · " else if(line.startsWith("OpenAI · ")) "OpenAI · " else "Harw · "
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
