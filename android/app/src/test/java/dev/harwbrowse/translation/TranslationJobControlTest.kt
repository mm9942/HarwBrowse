package dev.harwbrowse.translation

import dev.harwbrowse.translation.TranslationJobControl.Action
import kotlinx.coroutines.runBlocking
import org.junit.Test

class TranslationJobControlTest {
    private val projection = TranslationJobProjection("one")
    private val controls = TranslationJobControl(projection)
    private val ready = TranslationJobObservation("one", TranslationJobState.Ready, 7uL)

    private suspend fun RegisteredCommands.click(row: TranslationJobObservation, action: Action?) {
        if (action == null) refresh(row) { true }
        else {
            review(row, action)
            prompt?.let { confirm(it) { true } }
        }
    }

    @Test fun ambiguousControlConsumesItsRevision() {
        projection.accept(ready)
        check(controls.begin(ready, Action.Pause, false) == null)
        check(controls.begin(ready, Action.Resume, true) == null)
        val first = checkNotNull(controls.begin(ready, Action.Pause, true))
        check(controls.finish(first))
        check(controls.begin(ready, Action.Cancel, true) == null)
        val paused = ready.copy(state = TranslationJobState.Pending, revision = 8uL)
        projection.accept(paused)
        val next = checkNotNull(controls.begin(paused, Action.Resume, true))
        check(!controls.finish(first) && controls.finish(next))
    }

    @Test fun unknownWriteNeedsFreshObservationAndCannotBeReplayed()=runBlocking {
        var sent=0
        var read=0
        var authorized=true
        val paused=ready.copy(state=TranslationJobState.Pending,revision=8uL)
        val observed=mutableListOf<TranslationJobObservation>()
        val commands=RegisteredCommands("one",{true},{authorized},{ticket->
            if(ticket==null) { read++; paused }
            else { check(ticket.action==Action.Pause && ticket.revision==7uL); sent++; null }
        },{observed.add(it)})
        check(commands.accept(ready))
        authorized=false
        commands.click(ready,Action.Pause)
        check(sent==0)
        authorized=true
        commands.click(ready.copy(),Action.Pause)
        check(sent==0)
        commands.click(ready,Action.Pause)
        commands.click(ready,Action.Cancel)
        check(sent==1 && read==0 && !commands.shows(ready,Action.Pause))
        commands.click(ready,null)
        check(read==1 && commands.shows(paused,Action.Resume))
        check(observed==listOf(ready,paused))
        commands.close()
        commands.click(paused,Action.Resume)
        check(sent==1)
    }

    @Test fun lateRepliesAndTerminalStatesCannotReopenControls()=runBlocking {
        var live=true
        val done=ready.copy(state=TranslationJobState.Completed,revision=8uL)
        var calls=0
        val controls=RegisteredCommands("one",{ live },{ true },{ calls++;live=false; done },{})
        check(controls.accept(ready))
        controls.click(ready,Action.Cancel)
        check(controls.observation===ready && !controls.completed() && calls==1)
        val settled=RegisteredCommands("one",{true},{true},{ calls++; done },{})
        check(settled.accept(ready))
        settled.click(ready,null)
        check(settled.completed() && !settled.ready(done) && calls==2)
        check(!settled.accept(done.copy(revision=9uL)))
        check(!settled.completed())
    }

    @Test fun staleDisplayAndLateReplyCannotChangeState() {
        projection.accept(ready)
        check(controls.begin(ready.copy(), Action.Pause, true) == null)
        val ticket = checkNotNull(controls.begin(ready, Action.Pause, true))
        val newer = ready.copy(revision = 8uL)
        projection.accept(newer)
        check(controls.begin(newer, Action.Cancel, true) == null)
        controls.close()
        check(!controls.finish(ticket) && controls.begin(newer, Action.Cancel, true) == null)
    }

    @Test fun paidResumeNeedsCurrentExplicitConfirmation()=runBlocking {
        val paused=ready.copy(state=TranslationJobState.Pending)
        var calls=0
        val commands=RegisteredCommands("one",{true},{true},{ ticket ->
            check(ticket?.action==Action.Resume)
            calls++
            null
        },{})
        check(commands.accept(paused))
        commands.review(paused,Action.Resume)
        val old=checkNotNull(commands.prompt)
        check(calls==0)
        commands.dismiss(old)
        commands.review(paused,Action.Resume)
        val fresh=checkNotNull(commands.prompt)
        commands.confirm(old) {true}
        check(commands.prompt===fresh && calls==0)
        commands.confirm(fresh) {true}
        commands.confirm(fresh) {true}
        check(calls==1 && commands.prompt==null && !commands.shows(paused,Action.Resume))
    }

    @Test fun refreshAndReplacementDiscardCancellationEvenAtIdenticalRevision()=runBlocking {
        var reads=0
        var writes=0
        fun session()=RegisteredCommands("one",{true},{true},{ ticket ->
            if(ticket==null) reads++ else writes++
            ready.copy()
        },{})
        val owner=session()
        val replacement=session()
        check(owner.accept(ready) && replacement.accept(ready))
        owner.review(ready,Action.Cancel)
        val stale=checkNotNull(owner.prompt)
        owner.refresh(ready) {true}
        check(owner.prompt==null && reads==1 && writes==0)
        owner.confirm(stale) {true}
        replacement.review(ready,Action.Cancel)
        val other=checkNotNull(replacement.prompt)
        replacement.confirm(stale) {true}
        check(replacement.prompt===other)
        replacement.close()
        replacement.confirm(other) {true}
        check(replacement.prompt==null && writes==0)
    }

    @Test fun lostRightsOrDocumentCannotSendReviewedAction()=runBlocking {
        var allowed=true
        var calls=0
        val commands=RegisteredCommands("one",{true},{allowed},{ calls++; null },{})
        check(commands.accept(ready))
        commands.review(ready,Action.Pause)
        val lost=checkNotNull(commands.prompt)
        allowed=false
        commands.confirm(lost) {true}
        allowed=true
        commands.confirm(lost) {true}
        commands.review(ready,Action.Cancel)
        val moved=checkNotNull(commands.prompt)
        commands.confirm(moved) {false}
        commands.confirm(moved) {true}
        check(calls==0 && commands.prompt==null)
        commands.review(ready,Action.Pause)
        val old=checkNotNull(commands.prompt)
        check(commands.accept(ready.copy(state=TranslationJobState.Running, revision=8uL)))
        commands.confirm(old) {true}
        check(commands.prompt==null && calls==0)
    }
}
