package dev.harwbrowse

import dev.harw.paired.JobCall
import dev.harw.paired.JobReply
import dev.harw.paired.Literal
import dev.harw.paired.Operation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

// Local veto only. No app offer, credentials, grant, service or native job.
class PageSeriesDisclosureTest {
    private val ids = listOf(8uL, 3uL)
    private val call = JobCall("a".repeat(64), Operation.RESOLVE, 4uL, 2uL, 1uL, 3uL, "b".repeat(64))
    private val digest = "c".repeat(64)
    private fun selection() = PageSeriesDisclosure.Selection(call.correlation, 1uL, 2uL, ids)
    private val scope = selection()
    private var active: PageSeriesDisclosure.Selection? = scope
    private fun receipt() = PageSeriesDisclosure.Settlement(scope, 3uL, call.receipt, digest)
    private var settled: PageSeriesDisclosure.Settlement? = receipt()
    private fun gate() = PageSeriesDisclosure(scope, { active }, { settled })
    private fun page(order: List<ULong> = ids, result: String = digest) =
        JobReply.Page(1uL, 2uL, 3uL, call.receipt, result, order.map { Literal(it, "sample") })

    @Test fun onlyOneOrderedReply() = runBlocking {
        val gate = gate()
        assertTrue(gate.matches(call.correlation, 1uL, 2uL, ids))
        assertFalse(gate.matches(call.correlation, 1uL, 2uL, ids.reversed()))
        val reply = page()
        assertSame(reply, gate.resolve(call) {
            assertSame(JobReply.Denied, gate.resolve(call) { error("reentrant") })
            reply
        })
        assertTrue(gate.current())
        assertSame(JobReply.Denied, gate.resolve(call.copy(sequence = 5uL)) { error("replay") })
        active = null
        assertFalse(gate.current())
        active = scope
        assertFalse(gate.current())
    }

    @Test fun noArmWithoutExactSettlementAndOptIn() = runBlocking {
        for (wrong in listOf(call.copy(correlation = digest), call.copy(document = 2uL),
                call.copy(revision = 1uL), call.copy(epoch = 4uL), call.copy(receipt = digest))) {
            assertSame(JobReply.Denied, gate().resolve(wrong) { error("wrong scope") })
        }
        settled = null
        assertSame(JobReply.Denied, gate().resolve(call) { error("unsettled") })
        settled = receipt()
        active = null
        assertSame(JobReply.Denied, gate().resolve(call) { error("no consent") })
    }

    @Test fun ownerReplacementOrChangedReadbackDropsReply() = runBlocking {
        assertSame(JobReply.Denied, gate().resolve(call) { active = selection(); page() })
        active = scope
        assertSame(JobReply.Denied, gate().resolve(call) { settled = receipt(); page() })
        assertSame(JobReply.Denied, gate().resolve(call) { page(ids.reversed()) })
        assertSame(JobReply.Denied, gate().resolve(call) { page(result = call.receipt) })
    }

    @Test fun uncertainOrInterruptedResolutionNeverRearms() = runBlocking {
        val gate = gate()
        assertSame(JobReply.Denied, gate.resolve(call) { JobReply.AckUnknown })
        assertSame(JobReply.Denied, gate.resolve(call) { error("retry") })
        val interrupted = PageSeriesDisclosure(scope, { active }, { settled })
        try {
            interrupted.resolve(call) { throw java.util.concurrent.CancellationException() }
            fail("interruption swallowed")
        } catch (_: java.util.concurrent.CancellationException) {
            assertFalse(interrupted.current())
        }
        assertSame(JobReply.Denied, interrupted.resolve(call) { error("repeat") })
    }
}
