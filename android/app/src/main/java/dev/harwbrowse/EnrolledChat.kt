package dev.harwbrowse

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Supplied by the foreground native owner. The opaque turn binds the selected
// session, installation, issuer grant and expected head. No registration by URL.
internal interface EnrolledChat : AutoCloseable {
    val assistant:String
    fun current():Boolean
    // Owner posts sticky revocation on the Android main thread.
    fun onRevoked(callback:()->Unit)
    suspend fun issue(message:String):Turn?
    interface Turn : AutoCloseable {
        fun current():Boolean
        suspend fun submitOnce():SendState
        suspend fun approvedReply():ReplyRead
    }
}

// The owner issues a separate grant for each read. Losing that grant
// consumes this read only, never the bound send or its correlation.
internal sealed interface ReplyRead {
    data class Complete(val text:String):ReplyRead
    data object NoReply:ReplyRead
    data object PermissionExpired:ReplyRead
}

internal enum class SendState(val label:String) {
    Accepted("Übermittlung bestätigt. Antwort separat abrufen."),
    Unknown("Empfang ungeklärt. Nur die bestätigte Antwort kann abgerufen werden."),
    Stale("Gespräch hat sich geändert. Erneute Freigabe erforderlich."),
    Denied("Versand nicht freigegeben."),
    Busy("Warteschlange belegt. Kein automatischer Neuversand."),
    Revoked("Verbindung widerrufen.")
}

// Frames inside each page are chronological. The next window is always older.
// Empty windows advance the cursor too. Never show partial or truncated text.
internal class ChatReplyWindow {
    private var generation:UInt?=null
    private val pages=ArrayDeque<List<String>>()
    private var bytes=0
    private var closed=false
    var durable=0uL
        private set
    var live=0u
        private set

    fun append(epoch:UInt,older:ULong,offset:UInt,parts:List<String>):Boolean {
        val validCursor=if(older==0uL) offset==1u else offset==0u
        if(closed || !validCursor || pages.size>=16 || parts.size>64 ||
            (generation!=null && (epoch!=generation || older>=durable))) return reject()
        var size=0
        for(part in parts) {
            if(part.length>65536 || part.any { it=='\u0000' }) return reject()
            val encoded=part.toByteArray()
            if(encoded.toString(Charsets.UTF_8)!=part) return reject()
            size+=encoded.size
            if(size>65536 || bytes+size>131072) return reject()
        }
        generation=epoch
        durable=older
        live=offset
        bytes+=size
        pages.addFirst(parts.toList())
        return true
    }

    private fun reject():Boolean { closed=true; pages.clear(); return false }
    fun finish():String? {
        if(closed) return null
        closed=true
        val result=pages.flatten().joinToString("")
        pages.clear()
        return result.takeIf { it.isNotBlank() }
    }
}

internal class ChatExchange(private val route:EnrolledChat,private val session:Session) {
    val name=route.assistant
    private var closed by mutableStateOf(false)
    private var turn by mutableStateOf<EnrolledChat.Turn?>(null)
    private var operation by mutableStateOf(false)
    private var uncertain by mutableStateOf(false)
    private var sent:String?=null
    var notice by mutableStateOf("")
        private set
    val awaiting get()=turn!=null || uncertain
    fun bind(chat:Conversation) {
        require(chat.exchange===this)
        route.onRevoked { disconnect(chat) }
    }
    fun current()=!closed && route.current() && name==route.assistant
    val canSend get()=current() && !awaiting && !operation
    val canRead get()=current() && turn?.current()==true && !operation

    suspend fun send(chat:Conversation,text:String,approval:ChatApproval) {
        currentCoroutineContext().ensureActive()
        if(chat.exchange!==this || !canSend || chat.busy || text.isBlank() ||
            !approval.matches(session,chat,text)) return
        val bytes=text.toByteArray()
        if(bytes.size>16384 || bytes.toString(Charsets.UTF_8)!=text) {
            notice="Nachricht ungültig oder größer als 16 KiB."
            return
        }
        if(!approval.claim(session,chat,text)) return
        operation=true
        chat.busy=true
        notice=""
        var dispatched=false
        try {
            val issued=route.issue(text)
            if(issued==null) { if(!closed) notice=SendState.Denied.label; return }
            // A native callback may complete after cancellation. Ownership
            // transfers only at reservation, never at the start of issuance.
            try {
                currentCoroutineContext().ensureActive()
                if(!issued.current() || !current() || !approval.matches(session,chat,text)) {
                    if(!closed) notice=SendState.Stale.label
                    return
                }
                currentCoroutineContext().ensureActive()
                turn=issued
            } finally {
                if(turn!==issued) runCatching { issued.close() }
            }
            // Once reserved, cancellation or a missing acknowledgement
            // leaves the turn available exclusively for reconciliation.
            sent=text
            uncertain=true
            notice=SendState.Unknown.label
            dispatched=true
            val result=issued.submitOnce()
            currentCoroutineContext().ensureActive()
            if(!current() || issued!==turn || !issued.current()) { disconnect(chat); return }
            notice=result.label
            when(result) {
                SendState.Accepted -> {
                    chat.lines.add("Du · $text")
                    if(chat.draft==text) chat.draft=""
                    uncertain=false
                }
                SendState.Unknown -> Unit
                SendState.Revoked -> disconnect(chat)
                else -> {
                    turn=null
                    sent=null
                    uncertain=false
                    issued.close()
                }
            }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { if(!closed) notice=if(dispatched) SendState.Unknown.label else SendState.Denied.label }
        finally { operation=false;chat.busy=false }
    }

    suspend fun read(chat:Conversation) {
        val issued=turn ?: return
        if(chat.exchange!==this || operation || chat.busy) return
        if(!current() || !issued.current()) { disconnect(chat); return }
        operation=true
        chat.busy=true
        try {
            val reply=issued.approvedReply()
            currentCoroutineContext().ensureActive()
            if(!current() || turn!==issued || !issued.current()) { disconnect(chat); return }
            if(reply==ReplyRead.PermissionExpired) {
                notice="Lesefreigabe abgelaufen. Erneut abrufen fordert nur den Zugriff auf die Antwort an."
                return
            }
            val answer=(reply as? ReplyRead.Complete)?.text
            if(answer.isNullOrBlank()) { notice="Keine bestätigte Antwort verfügbar."; return }
            if(uncertain) {
                val original=checkNotNull(sent)
                chat.lines.add("Du · $original")
                if(chat.draft==original) chat.draft=""
            }
            chat.lines.add("Harw · $name · $answer")
            uncertain=false
            notice=""
            sent=null
            turn=null
            issued.close()
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) {
            if(!current() || turn!==issued || !issued.current()) disconnect(chat)
            else notice="Abruf nicht bestätigt."
        }
        finally { operation=false;chat.busy=false }
    }

    fun disconnect(chat:Conversation) {
        if(chat.exchange!==this || closed) return
        closed=true
        val old=turn
        turn=null
        sent=null
        uncertain=false
        chat.draft=""
        chat.lines.clear()
        notice=SendState.Revoked.label
        runCatching {old?.close()}
        runCatching {route.close()}
    }
}
