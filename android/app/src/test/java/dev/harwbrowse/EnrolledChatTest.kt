package dev.harwbrowse

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class EnrolledChatTest {
    private class Owner(val response:SendState):EnrolledChat {
        override val assistant="Berg"
        private var live=true
        private var revoke:()->Unit={}
        var issueCount=0
        var sendCount=0
        var released=0
        var onIssue:suspend (String)->Unit={}
        var onSubmit:suspend ()->Unit={}
        var answer:String?=null
        var readExpired=false
        var readCount=0
        var duringRead:()->Unit={}
        override fun current()=live
        override fun onRevoked(callback:()->Unit) {revoke=callback}
        fun revokeNow() {live=false;revoke()}
        override fun close() {live=false}
        override suspend fun issue(message:String):EnrolledChat.Turn {
            issueCount++
            onIssue(message)
            return turn()
        }
        private fun turn():EnrolledChat.Turn=object:EnrolledChat.Turn {
            override fun current()=live
            override suspend fun submitOnce():SendState {sendCount++;onSubmit();return response}
            override suspend fun approvedReply():ReplyRead {
                readCount++
                duringRead()
                if(readExpired) return ReplyRead.PermissionExpired
                return answer?.let { ReplyRead.Complete(it) } ?: ReplyRead.NoReply
            }
            override fun close() {released++}
        }
    }

    @Test fun unknownNeverSendsTwiceAndReconcilesOnlyItsOwnChat()=runBlocking {
        val session=Session()
        val direct=session.current
        direct.draft="Private local draft"
        val owner=Owner(SendState.Unknown)
        check(session.openEnrolled(owner))
        val chat=session.current
        val exchange=checkNotNull(chat.exchange)
        check(chat.draft.isEmpty())
        chat.draft="Question"
        exchange.send(chat,"Changed",ChatApproval(session))
        check(owner.sendCount==0)
        exchange.send(chat,"Question",ChatApproval(session))
        exchange.send(chat,"Question",ChatApproval(session))
        check(owner.sendCount==1 && !exchange.canSend && exchange.canRead && chat.lines.isEmpty())
        exchange.read(chat)
        check(exchange.awaiting && chat.draft=="Question")
        session.current=direct
        owner.answer="Answer"
        exchange.read(chat)
        check(direct.lines.isEmpty() && direct.draft=="Private local draft")
        check(chat.lines.toList()==listOf("Du · Question","Harw · Berg · Answer"))
        check(chat.draft.isEmpty() && exchange.canSend && owner.sendCount==1)
    }

    @Test fun acceptedIsNotAReplyAndRevocationDiscardsLateContent()=runBlocking {
        val session=Session()
        val owner=Owner(SendState.Accepted)
        check(session.openEnrolled(owner))
        val chat=session.current
        val exchange=checkNotNull(chat.exchange)
        chat.draft="Question"
        exchange.send(chat,chat.draft,ChatApproval(session))
        check(chat.lines.toList()==listOf("Du · Question") && !exchange.canSend)
        owner.answer="Late text"
        owner.duringRead=owner::revokeNow
        exchange.read(chat)
        check(chat.lines.isEmpty() && !exchange.canRead && !exchange.canSend)
        session.detachEnrolled()
        check(session.current===chat && session.current.exchange===exchange)
    }

    @Test fun readExpiryDoesNotRetireOrResubmitTheBoundMessage()=runBlocking {
        for(result in listOf(SendState.Accepted,SendState.Unknown)) {
            val session=Session()
            val owner=Owner(result)
            check(session.openEnrolled(owner))
            val chat=session.current
            val exchange=checkNotNull(chat.exchange)
            chat.lines.add("Earlier")
            chat.draft="Question"
            exchange.send(chat,chat.draft,ChatApproval(session))
            val before=chat.lines.toList()
            val draft=chat.draft
            owner.readExpired=true
            owner.answer="Expired read"
            exchange.read(chat)
            check(exchange.canRead && !exchange.canSend && owner.readCount==1)
            check(chat.lines.toList()==before && chat.draft==draft)
            exchange.send(chat,"Question",ChatApproval(session))
            owner.readExpired=false
            owner.answer="Current read"
            exchange.read(chat)
            check(owner.readCount==2 && owner.sendCount==1 && exchange.canSend)
            check(chat.lines.toList()==listOf("Earlier","Du · Question","Harw · Berg · Current read"))
        }
    }

    @Test fun responsePagesPrependWithoutReversingParts() {
        val pages=ChatReplyWindow()
        check(pages.append(7u,6uL,0u,listOf("three"," four")))
        check(pages.append(7u,2uL,0u,emptyList()))
        check(pages.append(7u,0uL,1u,listOf("one ","two ")))
        check(pages.finish()=="one two three four" && pages.finish()==null)
    }

    @Test fun cursorConflictAndExcessDiscardPartialReply() {
        for(bad in listOf(Triple(8u,1uL,0u),Triple(7u,2uL,0u),Triple(7u,0uL,0u),Triple(7u,1uL,1u))) {
            val pages=ChatReplyWindow()
            check(pages.append(7u,2uL,0u,listOf("hidden")))
            check(!pages.append(bad.first,bad.second,bad.third,listOf("bad")))
            check(pages.finish()==null)
        }
        val large=ChatReplyWindow()
        check(!large.append(1u,1uL,0u,listOf("あ".repeat(22000))) && large.finish()==null)
        val count=ChatReplyWindow()
        check(!count.append(1u,1uL,0u,List(65){"x"}))
    }

    @Test fun selectionAndDraftChangesRetireSuspendedIssues()=runBlocking {
        for(change in 0..3) {
            val session=Session()
            val direct=session.current
            val owner=Owner(SendState.Accepted)
            check(session.openEnrolled(owner))
            val chat=session.current
            val exchange=checkNotNull(chat.exchange)
            chat.draft="one"
            val resume=CompletableDeferred<Unit>()
            owner.onIssue={ resume.await() }
            val approval=ChatApproval(session)
            val pending=launch(start=CoroutineStart.UNDISPATCHED) { exchange.send(chat,"one",approval) }
            check(chat.busy && owner.issueCount==1 && owner.sendCount==0)
            when(change) {
                0 -> session.current=direct
                1 -> { session.current=direct; session.current=chat }
                2 -> { chat.draft="two"; chat.draft="one" }
                else -> owner.revokeNow()
            }
            resume.complete(Unit)
            pending.join()
            check(!chat.busy && !exchange.awaiting && owner.released==1)
            check(owner.sendCount==0 && direct.lines.isEmpty() && chat.lines.isEmpty())
            session.current=chat
            exchange.send(chat,"one",approval)
            check(owner.issueCount==1)
            if(change!=3) {
                exchange.send(chat,"one",ChatApproval(session))
                check(owner.sendCount==1 && exchange.awaiting)
            }
        }
    }

    @Test fun cancelledIssueReturningLateClosesWithoutSubmission()=runBlocking {
        val session=Session()
        val owner=Owner(SendState.Accepted)
        check(session.openEnrolled(owner))
        val chat=session.current
        val exchange=checkNotNull(chat.exchange)
        chat.draft="keep"
        owner.onIssue={ currentCoroutineContext().job.cancel() }
        val attempt=launch(start=CoroutineStart.UNDISPATCHED) {
            exchange.send(chat,"keep",ChatApproval(session))
        }
        attempt.join()
        check(attempt.isCancelled && owner.released==1 && owner.sendCount==0)
        check(!chat.busy && exchange.canSend && chat.draft=="keep")
    }

    @Test fun cancelledSubmitRemainsReadOnlyUntilConfirmed()=runBlocking {
        val session=Session()
        val owner=Owner(SendState.Accepted)
        check(session.openEnrolled(owner))
        val chat=session.current
        val exchange=checkNotNull(chat.exchange)
        chat.draft="one"
        owner.onSubmit={ currentCoroutineContext().job.cancel() }
        val attempt=launch(start=CoroutineStart.UNDISPATCHED) {
            exchange.send(chat,"one",ChatApproval(session))
        }
        attempt.join()
        check(attempt.isCancelled && chat.lines.isEmpty() && chat.draft=="one")
        check(!chat.busy && exchange.canRead && !exchange.canSend && owner.released==0)
        exchange.send(chat,"one",ChatApproval(session))
        owner.answer="ok"
        exchange.read(chat)
        check(owner.sendCount==1 && owner.released==1 && chat.draft.isEmpty())
        check(chat.lines.toList()==listOf("Du · one","Harw · Berg · ok"))
    }

    @Test fun exactUtf8AtTheGrantBoundary()=runBlocking {
        val session=Session()
        val owner=Owner(SendState.Denied)
        check(session.openEnrolled(owner))
        val chat=session.current
        val exchange=checkNotNull(chat.exchange)
        val exact="  e\u0301\n" + "界".repeat(5459) + "!"
        check(exact.toByteArray().size==16384)
        val received=mutableListOf<String>()
        owner.onIssue={ received.add(it) }
        for(invalid in listOf(exact+"!", "bad\uD800")) {
            chat.draft=invalid
            exchange.send(chat,invalid,ChatApproval(session))
        }
        check(received.isEmpty())
        chat.draft=exact
        exchange.send(chat,exact.replace("e\u0301","é"),ChatApproval(session))
        check(received.isEmpty())
        val single=ChatApproval(session)
        exchange.send(chat,exact,single)
        exchange.send(chat,exact,single)
        check(received.single()==exact && owner.sendCount==1 && owner.released==1)
    }
}

class DirectChatDispatchTest {
    private fun ready()=Session().apply {
        model="chat-model"
        token="synthetic-token"
        current.draft="An owned question."
    }

    @Test fun reviewedRouteCannotBeChangedAwayAndBack()=runBlocking {
        val session=ready()
        val chat=session.current
        var calls=0
        for(change in 0..2) {
            val approval=ChatApproval(session)
            when(change) {
                0 -> {session.model="different"; session.model="chat-model"}
                1 -> {session.token="other"; session.token="synthetic-token"}
                else -> session.invalidateDirect()
            }
            session.sendDirect(chat,approval) { _,_,_,_ -> calls++; "unexpected" }
            check(calls==0 && !chat.busy && chat.lines.isEmpty())
        }
    }

    @Test fun revocationBetweenApprovalAndConnectionPreventsDispatch()=runBlocking {
        for(change in 0..4) {
            val session=ready()
            val chat=session.current
            val queued=CompletableDeferred<Unit>()
            val resume=CompletableDeferred<Unit>()
            var connected=false
            val approval=ChatApproval(session)
            val pending=launch(start=CoroutineStart.UNDISPATCHED) {
                session.sendDirect(chat,approval) { _,_,_,consume ->
                    queued.complete(Unit)
                    resume.await()
                    consume()
                    connected=true
                    "unexpected"
                }
            }
            kotlinx.coroutines.withTimeout(5000L) { queued.await() }
            try {
                when(change) {
                    0 -> {session.model="other";session.model="chat-model"}
                    1 -> {session.token="";session.token="synthetic-token"}
                    2 -> {session.current=Conversation();session.current=chat}
                    3 -> {chat.draft="different";chat.draft=approval.text}
                    else -> session.invalidateDirect()
                }
            } finally { resume.complete(Unit) }
            pending.join()
            session.sendDirect(chat,approval) { _,_,_,_ -> connected=true; "replayed" }
            check(!connected && chat.lines.isEmpty() && chat.draft==approval.text && !chat.busy)
        }
    }

    @Test fun lateAnswerCannotClearAReplacedDraft()=runBlocking {
        val session=ready()
        val chat=session.current
        val entered=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        val approval=ChatApproval(session)
        val pending=launch(start=CoroutineStart.UNDISPATCHED) {
            session.sendDirect(chat,approval) { _,_,_,consume ->
                consume()
                entered.complete(Unit)
                release.await()
                "stale"
            }
        }
        kotlinx.coroutines.withTimeout(5000L) { entered.await() }
        chat.draft="edited"
        chat.draft=approval.text
        release.complete(Unit)
        pending.join()
        check(!chat.busy && chat.draft==approval.text && chat.lines.isEmpty())
        check(chat.directNotice.contains("Kosten"))
    }

    @Test fun confirmationAndTransportPermitAreEachSingleUse()=runBlocking {
        val session=ready()
        val chat=session.current
        val approval=ChatApproval(session)
        var calls=0
        repeat(2) {
            session.sendDirect(chat,approval) { key,model,text,consume ->
                check(key=="synthetic-token" && model=="chat-model" && text==approval.text)
                consume()
                check(runCatching {consume()}.isFailure)
                calls++
                "An owned answer."
            }
        }
        check(calls==1 && !chat.busy && chat.draft.isEmpty() && chat.directNotice.isEmpty())
        check(chat.lines.toList()==listOf("Du · An owned question.","OpenAI · An owned answer."))
    }

    @Test fun credentialsCannotBecomeModelPromptOrReply()=runBlocking {
        val session=ready()
        val chat=session.current
        var calls=0
        chat.draft="question "+session.token
        session.sendDirect(chat,ChatApproval(session)) { _,_,_,_ -> calls++; "unexpected" }
        chat.draft="question"
        session.model=session.token
        session.sendDirect(chat,ChatApproval(session)) { _,_,_,_ -> calls++; "unexpected" }
        session.model="chat-model"
        session.sendDirect(chat,ChatApproval(session)) { key,_,_,consume -> consume(); key }
        check(calls==0 && chat.lines.isEmpty() && !chat.busy && chat.draft=="question")
        check(session.token !in chat.directNotice)
    }
}
