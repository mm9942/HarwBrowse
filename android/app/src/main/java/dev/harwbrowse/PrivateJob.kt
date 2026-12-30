package dev.harwbrowse

// Local identifiers only. No scheduler, model wire, URL, text search or credential handle.
internal enum class Role { Retrieve, ResolveTerms, Translate, ExtractRelations, VerifySeam }
internal enum class Purpose { TranslationOnly }
internal enum class Charge { Free, Reserved, Reconciled, Unknown }
internal enum class Outcome { Accepted, NotProcessed, AckUnknown, Denied, Committed }
internal data class Owner(val user:String,val profile:String)
internal data class JobRef(val owner:Owner,val job:String)
internal sealed interface Occurrence {
    data class Spine(val index:Int,val item:String):Occurrence
    data class Chapter(val authorizedId:String):Occurrence
}
internal data class PieceRef(val sourceRevision:String,val editionOrWork:String,
    val canonicalChapterOrSpineOccurrence:Occurrence,val paragraph:Int,val utf8Range:IntRange,
    val protectedGroupDigest:String,val sourceHash:String,val chunkerVersion:Int) {
    init {
        require(paragraph>=0 && !utf8Range.isEmpty() && utf8Range.first>=0 && chunkerVersion>0)
        require(listOf(sourceRevision,editionOrWork,protectedGroupDigest,sourceHash).none { it.isBlank() })
        when(val o=canonicalChapterOrSpineOccurrence) {
            is Occurrence.Spine -> require(o.index>=0 && o.item.isNotBlank())
            is Occurrence.Chapter -> require(o.authorizedId.isNotBlank())
        }
    }
}
internal data class Destination(val account:String,val route:String,val model:String,val stamp:String)
internal data class Usage(val requests:Int,val tokens:Long,val micros:Long) {
    init { require(requests>=0 && tokens>=0 && micros>=0) }
    fun covers(u:Usage) = requests>=u.requests && tokens>=u.tokens && micros>=u.micros
}
internal data class Permissions(val selected:Boolean,val rights:Boolean,val source:Boolean,
    val export:Boolean,val host:Boolean,val workingContext:Boolean)
internal data class Retention(val jobKey:String,val memoryKey:String,val sidecarKey:String?) {
    init {
        val keys=listOfNotNull(jobKey,memoryKey,sidecarKey)
        require(keys.none { it.isBlank() } && keys.distinct().size==keys.size)
    }
}
internal data class JobPlan(val owner:Owner,val purpose:Purpose,val manifestDigest:String,
    val orderedPieceRefs:List<PieceRef>,val graphRevision:Long,val roleResolutions:Map<Role,Destination>,
    val limits:Map<Role,Usage>,val permissions:Permissions,val retention:Retention,val expiresAt:Long)
internal data class Reservation(val id:String,val upper:Usage,val destination:Destination)
internal data class StageRequest(val jobRef:JobRef,val claimEpoch:Long,val pieceRef:PieceRef,
    val role:Role,val operationId:String,val inputDigest:String,val dependencyStamps:List<String>,
    val permitRef:String,val budgetReservation:Reservation,val deadline:Long)
internal enum class RelationKind { Alias, AgeAtEvent, Kinship, Location, EventDependency, Temporal }
internal data class Candidate(val source:PieceRef,val kind:RelationKind,val subjectId:Long,
    val valueId:Long,val evidence:IntRange)
internal sealed interface BoundedValue {
    data class Relations(val items:List<Candidate>):BoundedValue
    data class CheckedRef(val role:Role,val ref:String):BoundedValue
}
internal data class StageResult(val operationId:String,val status:Outcome,val boundedValue:BoundedValue?,
    val witnesses:List<String>,val actualResolutionStamp:String?,val usage:Usage?,val chargeState:Charge)
internal data class PieceReceipt(val jobRef:JobRef,val pieceRef:PieceRef,val operationId:String,
    val attemptId:String,val claimEpoch:Long,val dependencyDigest:String,val executionDigest:String,
    val projectionDigest:String,val resultDigest:String,val usage:Usage,val chargeState:Charge,val state:Outcome)

// Host checks authenticated selection, scope, rights, budget intersection and active lease.
// No actual production host is linked. Android must keep background execution disabled.
internal interface TranslationJobPort {
    fun authorized(plan:JobPlan,request:StageRequest):Boolean
    fun committed(job:JobRef,piece:PieceRef):PieceReceipt?
    fun commitIfCurrent(plan:JobPlan,request:StageRequest,results:List<StageResult>):PieceReceipt?
}
internal enum class Gate { Accept, Pause, AckUnknown, Reject }
internal object JobAdmission {
    fun admit(plan:JobPlan,r:StageRequest,now:Long,host:TranslationJobPort?):Boolean {
        val p=plan.permissions
        if (host==null || !p.selected || !p.rights || !p.source || !p.host || !p.export) return false
        if (r.jobRef.owner!=plan.owner || r.claimEpoch<=0 || now<0 || now>=r.deadline ||
            r.deadline>plan.expiresAt || r.pieceRef !in plan.orderedPieceRefs ||
            plan.orderedPieceRefs.distinct().size!=plan.orderedPieceRefs.size) return false
        val b=r.budgetReservation
        if (listOf(r.jobRef.job,plan.owner.user,plan.owner.profile,r.operationId,r.inputDigest,
                r.permitRef,b.id,plan.manifestDigest,b.destination.stamp).any { it.isBlank() } ||
            r.dependencyStamps.isEmpty() || r.dependencyStamps.any { it.isBlank() } ||
            b.upper.requests!=1 || plan.roleResolutions[r.role]!=b.destination ||
            plan.limits[r.role]?.covers(b.upper)!=true) return false
        return host.authorized(plan,r) && host.committed(r.jobRef,r.pieceRef)==null
    }
    fun validate(r:StageRequest,v:StageResult):Gate {
        if (r.operationId!=v.operationId) return Gate.Reject
        if (v.status==Outcome.AckUnknown || v.chargeState==Charge.Unknown) return Gate.AckUnknown
        if (v.status!=Outcome.Accepted || v.chargeState !in listOf(Charge.Free,Charge.Reconciled) ||
            v.actualResolutionStamp!=r.budgetReservation.destination.stamp || v.usage==null ||
            !r.budgetReservation.upper.covers(v.usage) || v.witnesses.size !in 1..64 ||
            v.witnesses.any { it.length !in 1..128 }) return Gate.Reject
        val ok=when(val b=v.boundedValue) {
            is BoundedValue.Relations -> r.role==Role.ExtractRelations && b.items.size<=8 &&
                b.items.all { it.source==r.pieceRef && it.subjectId>0 && it.valueId>0 &&
                    !it.evidence.isEmpty() && it.evidence.first in r.pieceRef.utf8Range &&
                    it.evidence.last in r.pieceRef.utf8Range }
            is BoundedValue.CheckedRef -> b.role==r.role && r.role!=Role.ExtractRelations &&
                b.ref.length in 1..128 && b.ref.isNotBlank()
            null -> false
        }
        return if (ok) Gate.Accept else Gate.Reject
    }
    fun retryDelay(verifiedUnprocessed:Boolean,idempotent:Boolean,retries:Int,minimum:Long,
                   jitter:Int,secondsLeft:Long):Long? {
        if (!verifiedUnprocessed || !idempotent || retries !in 0..1 || minimum !in 0L..60L ||
            jitter !in 0..3) return null
        return maxOf(minimum,(1L shl retries)+jitter).takeIf { it<secondsLeft }
    }
}
internal data class Disclosure(val confirmedRead:Set<PieceRef>,val jobValidated:Set<PieceRef>) {
    fun permits(plan:JobPlan,source:PieceRef,target:PieceRef,reader:Boolean):Boolean {
        val i=plan.orderedPieceRefs.indexOf(source)
        val j=plan.orderedPieceRefs.indexOf(target)
        if (i<0 || j<=i) return false
        return if (reader) source in confirmedRead else plan.permissions.workingContext && source in jobValidated
    }
}

// The host uses an exclusive prefix length. Never turn a sparse set into max(index).
internal fun Disclosure.readerPrefix(ordered:List<PieceRef>):Int {
    if(ordered.size!=ordered.distinct().size || !ordered.containsAll(confirmedRead)) return 0
    return ordered.takeWhile {it in confirmedRead}.size
}
internal fun PieceRef.endExclusive():Long = utf8Range.last.toLong()+1L
