package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test
import androidx.compose.ui.geometry.Rect

class IntegrationTest {
    @Test fun resizeAndDragStayInBounds() {
        val r=Rect(20f,40f,360f,540f)
        for (x in -1..1) for (y in -1..1) for (d in listOf(-10000f,10000f)) {
            val a=adjust(r,d,d,x,y,400f,600f,288f,280f)
            check(a.left>=0 && a.top>=0 && a.right<=400 && a.bottom<=600)
            check(a.width>=288 && a.height>=280)
            if (x<0) check(a.right==r.right)
            if (y<0) check(a.bottom==r.bottom)
            if (x>0) check(a.left==r.left)
            if (y>0) check(a.top==r.top)
        }
    }
    @Test fun noSecretsInSavedOrigins() {
        check(Favorites.valid(listOf("https://example.invalid")))
        for (s in listOf("http://example.invalid","https://x.onion","https://x.invalid/?token=x",
            "https://user@x.invalid","https://x.invalid/path")) check(!Favorites.valid(listOf(s)))
    }

    private val owner=Owner("u","p")
    private val a=PieceRef("rev","edition",Occurrence.Spine(1,"one"),0,0..8,"group","hash",1)
    private val b=a.copy(paragraph=1,sourceHash="next")
    private val dest=Destination("synthetic","offline","fixture","stamp")
    private val usage=Usage(1,10,0)
    private val plan=JobPlan(owner,Purpose.TranslationOnly,"manifest",listOf(a,b),1,
        Role.entries.associateWith { dest },Role.entries.associateWith { usage },
        Permissions(true,true,true,true,true,true),Retention("job","memory","output"),100)
    private val r=StageRequest(JobRef(owner,"job"),1,a,Role.Translate,"op","input",
        listOf("lock1"),"permit",Reservation("reservation",usage,dest),90)
    private val result=StageResult("op",Outcome.Accepted,BoundedValue.CheckedRef(Role.Translate,"validated"),
        listOf("witness"),"stamp",usage,Charge.Free)
    private var commits=0
    private val host=object:TranslationJobPort {
        private var saved:PieceReceipt?=null
        override fun authorized(plan:JobPlan,request:StageRequest)=request.claimEpoch==1L &&
            request.dependencyStamps==listOf("lock1") && request.pieceRef==a
        override fun committed(job:JobRef,piece:PieceRef)=saved?.takeIf { it.jobRef==job && it.pieceRef==piece }
        override fun commitIfCurrent(plan:JobPlan,request:StageRequest,results:List<StageResult>):PieceReceipt? {
            if (!authorized(plan,request) || saved!=null || request.role!=Role.VerifySeam ||
                results.size!=Role.entries.size) return null
            commits++
            return PieceReceipt(request.jobRef,a,request.operationId,"attempt",1,"dep","exec","projection",
                "result",usage,Charge.Free,Outcome.Committed).also { saved=it }
        }
    }
    @Test fun j1IdentityAndFence() {
        check(a==a.copy() && a!=a.copy(sourceHash="changed"))
        check(!JobAdmission.admit(plan,r.copy(claimEpoch=2),0,host))
    }
    @Test fun j2SeparateFrontiers() {
        val view=Disclosure(emptySet(),setOf(a,b))
        check(view.permits(plan,a,b,false) && !view.permits(plan,a,b,true))
        check(!view.permits(plan,b,a,false) && !view.permits(plan,a,a,false))
        val c=Candidate(a,RelationKind.Kinship,1,2,0..2)
        val request=r.copy(role=Role.ExtractRelations)
        fun accept(items:List<Candidate>)=JobAdmission.validate(request,result.copy(boundedValue=BoundedValue.Relations(items)))
        check(accept(List(8){c})==Gate.Accept && accept(List(9){c})==Gate.Reject)
        check(accept(listOf(c.copy(source=b)))==Gate.Reject)
    }
    @Test fun readerGapsNeverBecomeAPrefix() {
        val pieces=(1..4).map { a.copy(paragraph=it) }
        val manifest=plan.copy(orderedPieceRefs=pieces)
        for (read in listOf(emptySet(),setOf(1),setOf(1,3))) {
            val coverage=pieces.filter { it.paragraph in read }.toSet()
            val disclosure=Disclosure(coverage,pieces.take(3).toSet())
            val eligible=pieces.filter { disclosure.permits(manifest,it,pieces.last(),true) }
            check(eligible.map { it.paragraph }.toSet()==read)
            check(eligible.none { it.paragraph==2 })
        }
    }
    @Test fun j3NoReplayOrQuotaFallback() {
        check(!JobAdmission.admit(plan.copy(limits=plan.limits+(Role.Translate to Usage(0,0,0))),r,0,host))
        assertNull(JobAdmission.retryDelay(true,true,0,90,0,100))
        assertNull(JobAdmission.retryDelay(false,true,0,1,0,100))
        check(JobAdmission.validate(r,result.copy(chargeState=Charge.Unknown))==Gate.AckUnknown)
        check(JobAdmission.validate(r,result.copy(actualResolutionStamp="other"))==Gate.Reject)
    }
    @Test fun j4SequentialOfflineReceipt() {
        check(!JobAdmission.admit(plan,r.copy(pieceRef=b),0,host))
        check(!JobAdmission.admit(plan,r.copy(dependencyStamps=listOf("lock2")),0,host))
        val results=mutableListOf<StageResult>()
        for (role in Role.entries) {
            val step=r.copy(role=role,operationId=role.name)
            check(JobAdmission.admit(plan,step,0,host))
            val value=if(role==Role.ExtractRelations) BoundedValue.Relations(emptyList())
                else BoundedValue.CheckedRef(role,"fixture")
            val reply=result.copy(operationId=step.operationId,boundedValue=value)
            check(JobAdmission.validate(step,reply)==Gate.Accept)
            results.add(reply)
            if (role==Role.VerifySeam) check(host.commitIfCurrent(plan,step,results)!=null)
        }
        check(commits==1 && !JobAdmission.admit(plan,r,0,host))
    }
    @Test fun j5ExpiryAndKeySeparation() {
        check(runCatching { Retention("x","x",null) }.isFailure)
        check(!JobAdmission.admit(plan,r,100,host))
    }
    @Test fun j6NoImplicitSourceOrHost() {
        check(!JobAdmission.admit(plan,r,0,null))
        check(!JobAdmission.admit(plan.copy(permissions=plan.permissions.copy(rights=false)),r,0,host))
        check(!JobAdmission.admit(plan,r.copy(pieceRef=a.copy(canonicalChapterOrSpineOccurrence=Occurrence.Chapter("other"))),0,host))
    }
}
