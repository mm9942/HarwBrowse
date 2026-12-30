package dev.harwbrowse

import dev.harwbrowse.translation.TranslationJobControl
import dev.harwbrowse.translation.TranslationJobControl.Action
import dev.harwbrowse.translation.TranslationJobObservation
import dev.harwbrowse.translation.TranslationJobState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test

class RestoredJobStatusTest {
    private open class Reader : RestoredStatusReader {
        override val handle = "local"
        var calls = 0
        var closes = 0
        var live = true
        var revoked: () -> Unit = {}
        var duringRegistration = false
        var next: suspend () -> StatusRead = { StatusRead.Unavailable }
        override fun onRevoked(callback: () -> Unit) {
            revoked = callback
            if (duringRegistration) callback()
        }
        override fun current() = live
        override suspend fun read(): StatusRead { calls++; return next() }
        override fun close() { closes++ }
    }
    private val running = TranslationJobObservation("local", TranslationJobState.Running, 3uL)

    @Test fun noReadUntilClickAndNoAutomaticRetry() = runBlocking {
        val state = RestoredJobStatus()
        val source = Reader()
        check(state.attach(source) { true })
        val view = checkNotNull(state.active)
        check(source.calls == 0)
        state.refresh(view)
        check(source.calls == 1 && view.unavailable && view.shown == null)
        source.next = { StatusRead.Confirmed(running) }
        state.refresh(view)
        check(view.shown == running && !view.unavailable && source.calls == 2)
        state.detach()
        state.refresh(view)
        check(view.shown == null && source.calls == 2 && source.closes == 1)
    }

    @Test fun sameHandleReplacementDropsLateNonCancellableReply() = runBlocking {
        val state = RestoredJobStatus()
        val first = Reader()
        val release = CompletableDeferred<Unit>()
        first.next = { withContext(NonCancellable) { release.await(); StatusRead.Confirmed(running) } }
        check(state.attach(first) { true })
        val old = checkNotNull(state.active)
        val inflight = launch(start = CoroutineStart.UNDISPATCHED) { state.refresh(old) }
        state.refresh(old)
        check(first.calls == 1)
        val second = Reader()
        check(state.attach(second) { true })
        val next = checkNotNull(state.active)
        first.revoked()
        release.complete(Unit)
        inflight.join()
        check(first.closes == 1 && next !== old && state.active === next)
        check(old.shown == null && next.shown == null && second.calls == 0)
        second.revoked()
        check(state.active == null && second.closes == 1)
    }

    @Test fun admissionRequiresForegroundAndHandlesStickyRevocation() {
        val state = RestoredJobStatus()
        val hidden = Reader()
        check(!state.attach(hidden) { false })
        val revoked = Reader().also { it.duringRegistration = true }
        check(!state.attach(revoked) { true })
        check(state.active == null && hidden.closes == 1 && revoked.closes == 1)
        check(hidden.calls == 0 && revoked.calls == 0)
    }

    @Test fun replacementOrRevocationDuringReadErasesState() = runBlocking {
        for (focusLoss in listOf(true, false)) {
            val state = RestoredJobStatus()
            val source = Reader()
            var visible = true
            check(state.attach(source) { visible })
            val view = checkNotNull(state.active)
            source.next = {
                if (focusLoss) visible = false else source.live = false
                StatusRead.Confirmed(running)
            }
            launch { state.refresh(view) }.join()
            check(state.active == null && view.shown == null && source.closes == 1)
        }
    }

    @Test fun conflictForeignAndRegressedRevisionRevokeObservation() = runBlocking {
        for (bad in listOf(running.copy(revision = 2uL), running.copy(jobHandle = "foreign"),
                running.copy(state = TranslationJobState.Ready))) {
            val state = RestoredJobStatus()
            val source = Reader()
            check(state.attach(source) { true })
            val view = checkNotNull(state.active)
            source.next = { StatusRead.Confirmed(running) }
            state.refresh(view)
            check(view.shown == running)
            source.next = { StatusRead.Confirmed(bad) }
            launch { state.refresh(view) }.join()
            check(state.active == null && view.shown == null && source.closes == 1)
        }
    }

    private class Managed : Reader(), ManagedRestoredReader {
        override var approvedLabel = "Reise am Fluss"
        var rights = Action.entries.toSet()
        val attempts = mutableListOf<Pair<Action, ULong>>()
        var answer: suspend () -> StatusRead = { StatusRead.Unavailable }
        override fun permitted(action: Action, revision: ULong) = live && action in rights
        override suspend fun control(ticket: TranslationJobControl.Ticket): StatusRead {
            attempts.add(ticket.action to ticket.revision)
            return answer()
        }
    }

    private val ready = running.copy(state = TranslationJobState.Ready)
    private val pending = running.copy(state = TranslationJobState.Pending, revision = 4uL)

    @Test fun statusOnlyReaderCannotBeUpgradedWithAnOffer() = runBlocking {
        val state = RestoredJobStatus()
        val source = Reader()
        source.next = { StatusRead.Confirmed(ready) }
        check(state.attach(source) { true })
        val b = checkNotNull(state.active)
        state.refresh(b)
        check(b.shown == ready && b.offers.isEmpty())
        state.confirm(b, RestoredJobStatus.Offer(ready, Action.Cancel))
        check(b.shown == ready && source.calls == 1)
    }

    @Test fun showOnlyLiveActionsAndConsumeTheDisplayedRevision() = runBlocking {
        val state = RestoredJobStatus()
        val source = Managed()
        source.rights = setOf(Action.Pause, Action.Resume)
        source.next = { StatusRead.Confirmed(ready) }
        check(state.attach(source) { true })
        val b = checkNotNull(state.active)
        check(b.offers.isEmpty() && source.calls == 0)
        state.refresh(b)
        val pause = b.offers.single()
        check(pause.action == Action.Pause && source.attempts.isEmpty())
        source.answer = { StatusRead.Confirmed(pending) }
        state.confirm(b, pause)
        state.confirm(b, pause)
        check(b.shown == pending && b.offers.single().action == Action.Resume)
        source.answer = { StatusRead.Confirmed(ready.copy(revision = 5uL)) }
        state.confirm(b, b.offers.single())
        check(source.attempts == listOf(Action.Pause to 3uL, Action.Resume to 4uL))
        check(b.uncertainRevision == null && b.shown?.revision == 5uL)
    }

    @Test fun acknowledgmentLossBlocksCompetingWritesEvenAfterDuplicateRead() = runBlocking {
        val state = RestoredJobStatus()
        val source = Managed()
        source.next = { StatusRead.Confirmed(ready) }
        check(state.attach(source) { true })
        val b = checkNotNull(state.active)
        state.refresh(b)
        val cancel = b.offers.single { it.action == Action.Cancel }
        val pause = b.offers.single { it.action == Action.Pause }
        state.confirm(b, cancel)
        check(b.shown == null && b.uncertainRevision == 3uL && b.offers.isEmpty())
        state.refresh(b)
        check(b.shown == ready && b.offers.isEmpty() && b.uncertainRevision == 3uL)
        state.confirm(b, pause)
        source.next = { StatusRead.Confirmed(pending.copy(state = TranslationJobState.Cancelled)) }
        state.refresh(b)
        check(source.attempts == listOf(Action.Cancel to 3uL))
        check(b.uncertainRevision == null && b.offers.isEmpty())
    }

    @Test fun oldConfirmationsAndChangedGrantsCannotDispatch() = runBlocking {
        for (relabel in listOf(true, false)) {
            val state = RestoredJobStatus()
            val source = Managed()
            source.next = { StatusRead.Confirmed(running) }
            check(state.attach(source) { true })
            val b = checkNotNull(state.active)
            state.refresh(b)
            val expired = b.offers.single()
            state.refresh(b)
            state.confirm(b, expired)
            check(source.attempts.isEmpty())
            val latest = b.offers.single()
            if (relabel) source.approvedLabel = "Other" else source.rights = emptySet()
            launch { state.confirm(b, latest) }.join()
            check(source.attempts.isEmpty() && state.active == null && source.closes == 1)
        }
    }

    @Test fun replacementRetiresPendingWriteWithoutAcceptingLateReply() = runBlocking {
        val state = RestoredJobStatus()
        val source = Managed()
        source.next = { StatusRead.Confirmed(ready) }
        check(state.attach(source) { true })
        val b = checkNotNull(state.active)
        state.refresh(b)
        val old = b.offers.first()
        val release = CompletableDeferred<Unit>()
        source.answer = { withContext(NonCancellable) { release.await(); StatusRead.Confirmed(pending) } }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { state.confirm(b, old) }
        state.confirm(b, old)
        state.refresh(b)
        check(source.attempts.size == 1 && source.calls == 1)
        check(state.attach(Managed()) { true })
        val replacement = checkNotNull(state.active)
        release.complete(Unit)
        job.join()
        check(b.shown == null && b.offers.isEmpty() && source.closes == 1)
        check(state.active === replacement && replacement.shown == null && replacement.offers.isEmpty())
    }

    @Test fun malformedOrMisleadingJobLabelsCannotOpenControlPanel() {
        for (bad in listOf("", " trimmed", "line\nbreak", "abc\u202Edef", "x".repeat(81))) {
            val state = RestoredJobStatus()
            val source = Managed().also { it.approvedLabel = bad }
            check(!state.attach(source) { true } && source.closes == 1 && state.active == null)
        }
    }
}
