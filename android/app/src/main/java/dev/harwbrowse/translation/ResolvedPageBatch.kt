package dev.harwbrowse.translation

import dev.harwbrowse.Outcome

// Typed recipient-side projection of the SDK's PageResult.Ready. Only the
// authenticated registration owner may implement NativePageIssue. No JSON,
// WebView channel, provider key or inferred success can issue this capability.
internal class PageDigest(bytes:ByteArray) {
    private val value=bytes.copyOf()
    init { require(value.size==32 && value.any { it!=0.toByte() }) }
    override fun equals(other:Any?)=other is PageDigest && value.contentEquals(other.value)
    override fun hashCode()=value.contentHashCode()
}

internal class PageSettlement(val epoch:ULong,val digest:PageDigest) {
    init { require(epoch!=0uL) }
}

internal class ResolvedPage(
    val document:ULong, val revision:ULong, val epoch:ULong,
    val receiptDigest:PageDigest, val resultDigest:PageDigest, slots:List<OrderedTextSlot>
) {
    val slots=java.util.Collections.unmodifiableList(slots.toList())
}

// Captured before submission. The trusted owner binds its independent native
// Snapshot, issuer route, first-issue right, memory head, budget and user grant.
// A restored job is never passed to this interface.
internal interface NativePageIssue {
    val document:ULong
    val revision:ULong
    val original:Document
    val reviewed:Preview
    fun current():Boolean
    suspend fun submitOnce()
    suspend fun awaitSettlement():PageSettlement
    suspend fun resolvePage():ResolvedPage?
    fun close()
}

internal class PageResolution(private val request:Request, private val document:ULong,
    private val revision:ULong, original:Document, shown:Preview) {
    private val order:ApprovedSlotOrder
    private var used=false

    init {
        val plan=original.admission
        require(document!=0uL && revision!=0uL && plan.generation>0 && revision==plan.generation.toULong())
        require(request.schema==1 && request.operation.isNotBlank() && request.route==shown.route &&
            shown.digest==request.digest && shown.count==1 && shown.index==0 &&
            request.route.destination.stamp==plan.resolutionStamp &&
            request.rows.size in 1..8 && request.rows.size==plan.slots.size &&
            request.rows.size==shown.rows.size && request.rows.size==original.segments.size)
        val rows=request.rows.mapIndexed { i, r ->
            val slot=plan.slots[i]
            require(slot.bindingId>0 && slot.alias==r.id && slot.alias==shown.rows[i].id &&
                slot.revision==plan.generation && r.text==shown.rows[i].text &&
                original.segments[i].text==r.text && WorldPolicy.literal(r.text))
            OrderedTextSlot(slot.bindingId.toULong(),r.text)
        }
        require(rows.sumOf {it.text.toByteArray().size}<=10240)
        order=checkNotNull(ApprovedSlotOrder.capture(rows))
    }

    // A malformed or stale delivery consumes the local ticket as well.
    fun consume(receipt:PageSettlement, output:ResolvedPage):Result? {
        if(used) return null
        used=true
        val rows=output.slots
        if(output.document!=document || output.revision!=revision ||
            output.epoch!=receipt.epoch || output.receiptDigest!=receipt.digest ||
            !order.matches(rows) || rows.any {!WorldPolicy.literal(it.text)} ||
            rows.sumOf {it.text.toByteArray().size}>10240) return null
        return Result(request.operation,request.digest,request.route.destination.stamp,Outcome.Accepted,
            rows.mapIndexed { i,slot->Literal(request.rows[i].id,slot.text) })
    }
}

// Supplied exclusively by the authenticated companion integration, after
// explicit native page consent. Neither the page nor a menu choice can create
// a grant. The companion owns enrollment, settlement, model and rate limits.
internal interface ApprovedPageVisit {
    val grant:WorldGrant
    fun current():WorldGrant?
    suspend fun firstIssue(document:Document, reviewed:Preview):NativePageIssue?
    fun revoke()
}
