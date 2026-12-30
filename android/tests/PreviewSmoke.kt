package dev.harwbrowse.adapter

import kotlinx.coroutines.runBlocking
import uniffi.harw_app_adapter.Outcome

// Linux JVM + Linux FFI companion check. This is not an Android ABI test.
fun main() = runBlocking {
    check(BrowserPreview.open(false)==null)
    val first=checkNotNull(BrowserPreview.open(true))
    first.use {
        check(it.start()==Outcome.PENDING)
        check(it.observe()==Outcome.PENDING)
        check(runCatching { it.review("different") }.isFailure)
        check(it.review(BrowserPreview.exactText)==Outcome.REVIEWED)
        check(it.observe()==Outcome.REVIEWED)
    }
    check(runCatching { first.start() }.isFailure)
    checkNotNull(BrowserPreview.open(true)).use {
        check(it.start()==Outcome.PENDING)
        check(it.cancel()==Outcome.CANCELLED)
        check(it.observe()==Outcome.CANCELLED)
    }
    println("Linux JVM UniFFI preview review, cancel and close passed")
}
