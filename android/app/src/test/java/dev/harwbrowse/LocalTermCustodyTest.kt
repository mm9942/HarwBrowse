package dev.harwbrowse

import org.junit.Test

class LocalTermCustodyTest {
    @Test fun staleEditsCannotCrossRevisionOrRecreation() {
        val book=NotebookRevision()
        val old=book.open(false)
        book.validate(old,0,0,false)
        check(runCatching {book.validate(old,0,1,false)}.isFailure)
        book.validate(old,1,1,false)
        val operations=mutableListOf<String>()
        check(book.forget({operations+="mark $it";true},{operations+="erase";true}))
        check(operations==listOf("mark true","erase","mark false"))
        val fresh=book.open(false)
        check(old!==fresh)
        for(sameCounter in listOf(0L,1L)) {
            check(runCatching {book.validate(old,sameCounter,sameCounter,false)}.isFailure)
            book.validate(fresh,sameCounter,sameCounter,false)
        }
    }

    @Test fun incompleteEraseBlocksAccessUntilConfirmedRetry() {
        for(fail in listOf("start","delete","finish")) {
            val book=NotebookRevision()
            val original=book.open(false)
            var deleted=false
            check(!book.forget(
                { pending -> if(pending) fail!="start" else fail!="finish" },
                { deleted=true; fail!="delete" }
            ))
            check(deleted==(fail!="start"))
            check(runCatching {book.open(false)}.isFailure)
            check(runCatching {book.validate(original,0,0,false)}.isFailure)
            check(book.forget({true},{true}))
            check(book.open(false)!==original)
        }
    }

    @Test fun persistedDeletionMarkerBlocksNewSessionAndOldWriters() {
        val afterRestart=NotebookRevision()
        check(runCatching {afterRestart.open(true)}.isFailure)
        check(runCatching {afterRestart.validate(Any(),1,1,true)}.isFailure)
        val current=afterRestart.open(false)
        check(runCatching {afterRestart.validate(current,Long.MAX_VALUE,Long.MAX_VALUE,false)}.isFailure)
    }
}
