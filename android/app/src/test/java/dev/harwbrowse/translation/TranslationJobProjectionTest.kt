package dev.harwbrowse.translation

import org.junit.Test

class TranslationJobProjectionTest {
    @Test fun revisionsAreOwnerBoundAndTerminal() {
        val p = TranslationJobProjection("one")
        val ready = TranslationJobObservation("one", TranslationJobState.Ready, 4uL)
        check(p.accept(ready) == TranslationJobUpdate.Accepted)
        check(p.accept(ready.copy(jobHandle = "other")) == TranslationJobUpdate.ForeignJob)
        check(p.accept(ready.copy(revision = 3uL)) == TranslationJobUpdate.Stale)
        check(p.accept(ready) == TranslationJobUpdate.Duplicate)
        check(p.accept(ready.copy(state = TranslationJobState.Running)) == TranslationJobUpdate.Conflict)
        val done = ready.copy(state = TranslationJobState.Completed, revision = 9uL)
        check(p.accept(done) == TranslationJobUpdate.Accepted)
        check(p.accept(ready.copy(revision = ULong.MAX_VALUE)) == TranslationJobUpdate.Terminal)
        check(p.current === done)
    }
}
