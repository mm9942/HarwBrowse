package dev.harwbrowse

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.harw_app_paired_ffi.ChatPage
import uniffi.harw_app_paired_ffi.ChatResponse
import uniffi.harw_app_paired_ffi.RegisteredApp

// Only the Android owner with a verified foreground session may construct
// these bindings. No intents, process-global "last turn", model or URL lookup.
internal interface BrowserChatOwner : AutoCloseable {
    val assistant:String
    fun current():Boolean
    fun onRevoked(callback:()->Unit)
    // Local issue only, no dispatch here. The trusted registry binds the
    // exact UTF-8 commitment before submitTextOnce (SDK 1833681d).
    suspend fun firstMessage(reviewed:String):BoundMessage?

    interface BoundMessage : AutoCloseable {
        val firstIssue:RegisteredApp
        val reviewed:String
        fun current():Boolean
        // The issuer must have linked this response to this exact submitted
        // message, its expected head, caller generation and confirmed turn.
        suspend fun confirmedResponse():RegisteredApp?
    }
}

internal fun MainActivity.openRegisteredChat(owner:BrowserChatOwner):Boolean {
    val route=RegisteredChat(owner)
    if(receiveEnrolledChat(route)) return true
    route.close()
    return false
}

private class RegisteredChat(private val owner:BrowserChatOwner):EnrolledChat {
    override val assistant=owner.assistant
    private var closed=false
    override fun current()=!closed && owner.current() && assistant==owner.assistant
    override fun onRevoked(callback:()->Unit) = owner.onRevoked(callback)
    override suspend fun issue(message:String):EnrolledChat.Turn? {
        if(!current()) return null
        val issued=owner.firstMessage(message) ?: return null
        var transferred=false
        try {
            currentCoroutineContext().ensureActive()
            if(!current() || !issued.current() || issued.reviewed!=message) return null
            val registration=issued.firstIssue
            val handle=registration.message() ?: return null
            try {
                currentCoroutineContext().ensureActive()
                if(!current() || !issued.current() || issued.firstIssue!==registration ||
                    issued.reviewed!=message) return null
                transferred=true
            } finally {
                if(!transferred) runCatching { handle.close() }
            }
            return object:EnrolledChat.Turn {
                private var retired=false
                private var spent=false
                override fun current()=!retired && this@RegisteredChat.current() &&
                    issued.current() && issued.firstIssue===registration && issued.reviewed==message
                override suspend fun submitOnce():SendState {
                    if(spent || !current()) return SendState.Revoked
                    spent=true
                    currentCoroutineContext().ensureActive()
                    val sent=handle.submitTextOnce(message)
                    if(!current()) return SendState.Revoked
                    return when(sent) {
                        is ChatResponse.Accepted -> SendState.Accepted
                        is ChatResponse.AckUnknown -> SendState.Unknown
                        is ChatResponse.Denied -> SendState.Denied
                        is ChatResponse.Stale -> SendState.Stale
                        is ChatResponse.Busy -> SendState.Busy
                        is ChatResponse.Revoked -> SendState.Revoked
                    }
                }
                override suspend fun approvedReply():ReplyRead {
                    if(!spent || !current()) return ReplyRead.NoReply
                    val response=issued.confirmedResponse() ?: return ReplyRead.NoReply
                    try {
                        if(!current()) return ReplyRead.NoReply
                        val reader=response.responses() ?: return ReplyRead.NoReply
                        try {
                            val buffer=ChatReplyWindow()
                            // Finite authorized history traversal, never a status loop.
                            repeat(17) {
                                currentCoroutineContext().ensureActive()
                                if(!current()) return ReplyRead.NoReply
                                val page=reader.page(buffer.durable,buffer.live)
                                if(!current()) return ReplyRead.NoReply
                                when(page) {
                                    is ChatPage.Text -> if(!buffer.append(page.generation,page.durable,
                                        page.live,page.values)) return ReplyRead.NoReply
                                    is ChatPage.End -> return buffer.finish()?.let { ReplyRead.Complete(it) } ?: ReplyRead.NoReply
                                    is ChatPage.Revoked -> return ReplyRead.PermissionExpired
                                    is ChatPage.Unavailable -> return ReplyRead.NoReply
                                }
                            }
                            return ReplyRead.NoReply
                        } finally {reader.close()}
                    } finally {response.close()}
                }
                private fun retire() {
                    if(retired) return
                    retired=true
                    try {handle.close()} finally {issued.close()}
                }
                override fun close()=retire()
            }
        } finally {if(!transferred) issued.close()}
    }
    override fun close() {
        if(closed) return
        closed=true
        owner.close()
    }
}
