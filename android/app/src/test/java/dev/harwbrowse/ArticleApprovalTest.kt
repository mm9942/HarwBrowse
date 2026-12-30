package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ArticleApprovalTest {
    private val slot=EngineSlot("tab",2,4)
    private val origin="https://reading.example.org"
    private fun issue(url:String="$origin/story",site:String=origin,rights:Boolean=true,js:Boolean=true,
                      direct:Boolean=true,disclose:Boolean=true,model:String="model-snapshot")=
        ArticleApproval.issue(slot,url,site,model,Target.Deutsch,rights,js,direct,disclose)
    private val text="A boat enters the bay."
    private val response="""{"id":"synthetic","model":"model-snapshot","status":"completed","output":[{"type":"message","status":"completed","role":"assistant","content":[{"type":"output_text","text":"Ein Boot fährt in die Bucht."}]}]}"""

    @Test fun reloadRequiresStoppedDirectGrantAndNoWrites() {
        val owner=checkNotNull(issue())
        check(!owner.halted)
        owner.stopSending()
        check(owner.halted)
        for(state in WorldState.entries) {
            check(!canReloadStoppedPage(state,1,owner.halted))
            check(canReloadStoppedPage(state,0,owner.halted)==(state in setOf(WorldState.Ready,WorldState.Review)))
        }
        owner.revoke()
        check(!owner.halted && !canReloadStoppedPage(WorldState.Review,0,owner.halted))
    }

    @Test fun reopeningNeedsAcknowledgedUndoAndTheSameDirectDocument() {
        val owner=checkNotNull(issue())
        val url=owner.initial.url
        check(owner.restoredSurface(WorldState.Restored,1,slot,url)==null)
        owner.stopSending()
        for(state in WorldState.entries) {
            check((owner.restoredSurface(state,1,slot,url)===slot)==(state==WorldState.Restored))
        }
        check(owner.restoredSurface(WorldState.Restored,0,slot,url)==null)
        check(owner.restoredSurface(WorldState.Restored,9,slot,url)==null)
        check(owner.restoredSurface(WorldState.Restored,1,EngineSlot("tab",2,4),url)==null)
        check(owner.restoredSurface(WorldState.Restored,1,slot,url+"/other")==null)
        owner.revoke()
        check(owner.restoredSurface(WorldState.Restored,1,slot,url)==null)
    }

    @Test fun denyWrongOriginPrivateAndUnapproved() {
        for (url in listOf("$origin/story?key=a","$origin/profile","$origin/../story",
            "$origin/story#anchor","http://reading.example.org/story","https://elsewhere.example.org/story"))
            check(issue(url)==null) { "Unzulässige synthetische URL: $url" }
        for(host in listOf("ncode.syosetu.com","kakuyomu.jp","example.onion","192.168.0.1","test.local")) {
            val site="https://$host"
            check(issue("$site/story",site)==null)
        }
        check(issue(js=false)==null && issue(rights=false)==null && issue(direct=false)==null)
        check(issue(disclose=false)==null && issue(model="bad model")==null)
    }

    @Test fun legacyCaptureDeniedButForegroundReaderEligible() {
        for(host in listOf("syosetu.com","ncode.syosetu.com","kakuyomu.jp")) {
            val site="https://$host"
            check(!ArticleApproval.eligibleUrl("$site/story",site))
            check(ArticleApproval.foregroundEligibleUrl("$site/story",site))
            check(ArticleApproval.unavailableReason("$site/story",site).contains("kein Agenten"))
            check(ArticleApproval.siteReviewNotice("$site/story")!=null)
        }
        check(ArticleApproval.eligibleUrl("$origin/news/story",origin))
        check(ArticleApproval.unavailableReason("$origin/profile",origin).contains("Seitenfreigabe"))
    }

    @Test fun rejectAmbiguousPathsAndAuthorities() {
        for (path in listOf("/..", "/../../story", "/./story", "/a/../story", "//story",
            "/%2e%2e/story", "/story%2fprivate")) {
            check(issue(origin+path)==null) { path }
            check(!WorldPolicy.eligibleUrl(origin+path,origin)) { path }
        }
        for (host in listOf("localhost", "127.0.0.1", "127.1", "2130706433", "[::1]",
            "10.0.0.1", "172.16.0.1", "169.254.1.1", "reader.localhost", "reader.localdomain",
            "reader..org","reader.org.", "reader.org:", "reader.org:443", "user@reader.org",
            "user:pass@reader.org", "xn--abc.org", "reader.corp")) {
            val site="https://$host"
            check(issue("$site/story",site)==null) { host }
            check(!WorldPolicy.eligibleUrl("$site/story",site)) { host }
        }
        check(issue("$origin/news/part-1.html")!=null)
    }

    @Test fun navigationIsOneUseAndHasNoWorkMemory() {
        val owner=checkNotNull(issue())
        val first=owner.initial
        check(first.memory.binding.scope.kind==ScopeStore.Kind.Site && first.memory.through==null)
        check(first.memory.binding.target=="de" && first.route.limit.requests==1)
        check(first.navigation!=checkNotNull(issue()).initial.navigation)
        check(owner.live(slot.copy(epoch=3,revision=6))!=null)
        check(owner.live(slot.copy(surfaceRef="other"))==null && owner.live(slot.copy(epoch=4))==null)
        owner.revoke()
        check(owner.live(slot)==null)
    }

    @Test fun oneDispatchAndRevokedBeforeTransport() {
        val owner=checkNotNull(issue())
        val route=owner.initial.route
        val rows=listOf(Literal("n0",text))
        val shown=Preview(route,"digest",0,1,rows)
        val request=Request("op","digest",route,rows)
        var sent=false
        fun bind(r:Request)=owner.bind(r,shown,"synthetic-key",slot,{true}) {_,_,_-> sent=true; "Unexpected" }
        check(runCatching {bind(Request("op","wrong",route,rows))}.isFailure)
        check(runCatching {bind(Request("op","digest",route,listOf(Literal("n0","changed"))))}.isFailure)
        val call=bind(request)
        check(runCatching {bind(request)}.isFailure)
        owner.revoke()
        check(runCatching {call()}.isFailure && !sent)
        val unknown=ArticleApproval.receipt(request,null)
        check(unknown.outcome==Outcome.AckUnknown && unknown.rows.isEmpty())
    }

    @Test fun singleReceiptBoundToTheExactOperation() {
        val owner=checkNotNull(issue())
        val route=owner.initial.route
        val rows=listOf(Literal("n0",text))
        val approved=Preview(route,"digest",0,1,rows)
        var calls=0
        val call=owner.bind(Request("operation","digest",route,rows),approved,"synthetic-key",slot,{true}) {_,body,consume->
            check(JSONObject(body).getString("input")==text)
            consume()
            check(runCatching { consume() }.isFailure)
            calls++
            response
        }
        val receipt=call()
        check(receipt.outcome==Outcome.Accepted && receipt.operation=="operation")
        check(receipt.digest==approved.digest && receipt.resolutionStamp==route.destination.stamp)
        check(receipt.rows.single().id=="n0" && receipt.rows.single().text=="Ein Boot fährt in die Bucht.")
        check(runCatching {call()}.isFailure && calls==1)
    }

    @Test fun officialBodyContainsNoPageOrBrowserMetadata() {
        val body=Standalone.articleBody("synthetic-key","model-snapshot",text,Target.English)
        val json=JSONObject(body)
        check("synthetic-key" !in body && origin !in body && json.length()==5)
        check(json.getString("model")=="model-snapshot" && json.getString("input")==text)
        check(json.getString("instructions").contains("English"))
        check(!json.getBoolean("store") && json.getInt("max_output_tokens")==2048)
    }

    @Test fun boundaryRejectsWithdrawalExpiryAndInactiveWorker() {
        for(mode in 0..2) {
            val owner=checkNotNull(issue())
            val route=owner.initial.route
            val rows=listOf(Literal("n0",text))
            val shown=Preview(route,"digest",0,1,rows)
            var sent=false
            val call=owner.bind(Request("op","digest",route,rows),shown,"synthetic-key",slot,{mode!=2}) {_,_,consume->
                if(mode==0) owner.revoke()
                if(mode==1) android.os.SystemClock.sleep(300)
                consume()
                sent=true
                response
            }
            check(runCatching {call()}.isFailure && !sent)
        }
    }

    @Test fun wrongModelOrUnsafeResponseDoesNotBecomeAWrite() {
        for(raw in listOf(response.replace("model-snapshot","other"),response.replace("assistant","user"),
            response.replace("completed","incomplete"),response.replace("Ein Boot","<a>"),
            response.replace("output_text","refusal"),response.replace("message","function_call")))
            check(runCatching {articleResponse(raw,"model-snapshot")}.isFailure)
    }

    @Test fun ambiguousPaidReplyCannotReachTheRenderer() {
        for(raw in listOf(
            response.replaceFirst("\"status\":", "\"status\":\"failed\",\"status\":"),
            response.replace("\"text\":", "\"text\":\"other\",\"text\":"),
            response.replace("\"model\":", "\"model\":\"other\",\"model\":"),
            response+"{}"
        )) check(runCatching { articleResponse(raw,"model-snapshot") }.isFailure)
    }

    @Test fun onlyOneFinalAssistantLiteralCanFollowReasoningMetadata() {
        fun prefix(item:String)=response.replace("\"output\":[", "\"output\":[$item,")
        val output=articleResponse(prefix("""{"type":"reasoning","summary":[]}"""),"model-snapshot")
        check(output=="Ein Boot fährt in die Bucht.")
        for(item in listOf("""{"type":"function_call"}""",
            """{"type":"reasoning","content":[]}""",
            """{"type":"reasoning","status":"incomplete"}""",
            """{"type":"reasoning"},{"type":"reasoning"}""")) {
            check(runCatching { articleResponse(prefix(item),"model-snapshot") }.isFailure)
        }
    }

    private fun exerciseBatch(reply:String, bad:Boolean=false, stale:Boolean=false) {
        val model=ArticleApproval.BATCH_MODEL
        val owner=checkNotNull(issue(model=model))
        val g=owner.initial
        val source=listOf("Copper", "A boat enters the bay.")
        val slots=source.mapIndexed { i,line ->
            val hash=java.security.MessageDigest.getInstance("SHA-256").digest(line.toByteArray())
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
            SourceSlot("n$i",i+1L,g.revision,hash,i+1L)
        }
        val plan=Admission(slot,"top",g.navigation,"group",g.revision,"attempt",
            g.route.destination.stamp,g.permit,emptyMap(),slots)
        val doc=Document(origin,plan,g.memory,listOf(Segment(source[0],Semantic.Heading),Segment(source[1],Semantic.Prose)))
        val live=Live(doc,g.route,true,true)
        val page=PageTranslation(doc,g.route)
        val shown=checkNotNull(page.review(live))
        val req=checkNotNull(page.approve(live,shown))
        var sends=0
        val send=owner.bind(req,shown,"synthetic-key",slot,{true}) { _,body,consume ->
            val json=JSONObject(body)
            check(json.getString("input")=="n0\tCopper\nn1\tA boat enters the bay.")
            check(json.getString("model")==model && !body.contains(origin))
            consume()
            sends++
            response.replace("model-snapshot",model).replace("\"Ein Boot fährt in die Bucht.\"",JSONObject.quote(reply))
        }
        val outcome=runCatching { send() }
        check(sends==1 && runCatching { send() }.isFailure && sends==1)
        if(bad) {
            check(outcome.isFailure && page.apply(live)==null && page.retry(live)==null)
            return
        }
        if(stale) {
            val next=live.copy(document=doc.copy(admission=plan.copy(lease="changed")))
            check(page.receive(next,outcome.getOrThrow())==Phase.Stale && page.apply(live)==null)
            return
        }
        check(page.receive(live,outcome.getOrThrow())==Phase.Ready)
        val patch=checkNotNull(page.apply(live))
        val translated=listOf("Kupfer","Ein Boot läuft ein.")
        check(patch.expected==source && patch.replacement==translated)
        check(page.complete(patch,true)==Phase.Applied)
        val undo=checkNotNull(page.restore(slot,true))
        check(undo.expected==translated && undo.replacement==source)
        check(page.complete(undo,true)==Phase.Restored)
    }

    @Test fun mixedInlineBatchSendsOnlyAnonymousContextAndOrderedText() {
        val owner=checkNotNull(issue(model=ArticleApproval.BATCH_MODEL))
        val g=owner.initial
        val source=listOf("地図","と","注釈","を見て。","次の章")
        val slots=source.mapIndexed { i,line ->
            val hash=java.security.MessageDigest.getInstance("SHA-256").digest(line.toByteArray())
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
            SourceSlot("n$i",731L+i,g.revision,hash,if(i<4) 731L else 735L)
        }
        val plan=Admission(slot,"top",g.navigation,"private-group",g.revision,"private-capture",
            g.route.destination.stamp,g.permit,emptyMap(),slots)
        val doc=Document(origin,plan,g.memory,source.mapIndexed { i,s ->
            Segment(s,if(i<4) Semantic.Prose else Semantic.Heading)
        })
        val live=Live(doc,g.route,true,true)
        val page=PageTranslation(doc,g.route)
        val shown=checkNotNull(page.review(live))
        val request=checkNotNull(page.approve(live,shown))
        val translated=listOf("Karte"," und ","Anmerkungen"," ansehen.","Nächstes Kapitel")
        fun wire(items:List<String>)=items.mapIndexed { i,value -> "n$i\t$value" }.joinToString("\n")
        val send=owner.bind(request,shown,"synthetic-key",slot,{true}) { _,body,consume ->
            val json=JSONObject(body)
            val instructions=json.getString("instructions")
            check(instructions.contains("[n0 n1 n2 n3]") && !instructions.contains("n4"))
            check(json.getString("input")==wire(source) && source.none { instructions.contains(it) })
            for(privateValue in listOf("731","735","private-group","private-capture",origin,
                    g.navigation,g.permit,request.operation,request.digest,"Heading","Prose")) {
                check(!body.contains(privateValue))
            }
            consume()
            response.replace("model-snapshot",ArticleApproval.BATCH_MODEL)
                .replace("\"Ein Boot fährt in die Bucht.\"",JSONObject.quote(wire(translated)))
        }
        check(page.receive(live,inlineResult(doc,send()))==Phase.Ready)
        val change=checkNotNull(page.apply(live))
        check(change.replacement==translated && page.complete(change,true)==Phase.Applied)
        val undo=checkNotNull(page.restore(slot,true))
        check(undo.expected==translated && undo.replacement==source)
        check(page.complete(undo,true)==Phase.Restored)
    }

    @Test fun conflictingOrMalformedInlineBoundsNeverReachTransport() {
        val owner=checkNotNull(issue(model=ArticleApproval.BATCH_MODEL))
        val route=owner.initial.route
        val rows=listOf(Literal("n0","one"),Literal("n1","two"),Literal("n2","three"))
        var calls=0
        fun reject(view:List<IntRange>,send:List<IntRange>) {
            val shown=Preview(route,"digest",0,1,rows,view)
            val request=Request("operation","digest",route,rows,inlineRuns=send)
            check(runCatching {
                owner.bind(request,shown,"synthetic-key",slot,{true}) { _,_,_ ->
                    calls++
                    error("unexpected send")
                }.invoke()
            }.isFailure)
        }
        reject(listOf(0..1),listOf(1..2))
        for(invalid in listOf(listOf(-1..1),listOf(0..3),listOf(1..1),
                listOf(2..0),listOf(0..1,1..2),listOf(1..2,0..1))) reject(invalid,invalid)
        check(calls==0)
    }

    @Test fun batchSendApplyRestoreAndStaleNavigation() {
        val reply="n0\tKupfer\nn1\tEin Boot läuft ein."
        exerciseBatch(reply)
        exerciseBatch(reply,stale=true)
    }

    @Test fun malformedBatchNeverProducesPartialWriteOrReplay() {
        for(reply in listOf("n0\tKupfer","n1\tB\nn0\tA","n0\tA\nn0\tB","n0\tA\nn1\t<b>",
            "n0\tA\nn1\tB\nn2\tC","n0\tA\nn1\t")) exerciseBatch(reply,bad=true)
    }

    @Test fun chapterRequiresNewDigestAndConfirmedMonotonicWrite() {
        val owner=checkNotNull(issue())
        val route=owner.initial.route
        val rows=listOf(Literal("n0",text))
        var sent=0
        fun preview(id:String)=Preview(route,id,0,1,rows)
        fun send(p:Preview)=owner.bind(Request("op-"+p.digest,p.digest,route,rows),p,
            "synthetic-key",slot,{true}) {_,_,consume->
                consume()
                sent++
                JSONObject(response).put("id","synthetic-$sent").toString()
            }.invoke()
        val first=preview("section-a")
        val second=preview("section-b")
        check(send(first).outcome==Outcome.Accepted)
        check(runCatching { send(second) }.isFailure)
        check(!owner.acknowledgeWrite(second,1,3))
        check(!owner.acknowledgeWrite(preview(first.digest),1,3))
        check(owner.acknowledgeWrite(first,1,3))
        check(runCatching { send(first) }.isFailure)
        check(send(second).outcome==Outcome.Accepted)
        check(!owner.acknowledgeWrite(second,2,3))
        check(!owner.acknowledgeWrite(second,3,6))
        check(owner.acknowledgeWrite(second,2,6))
        owner.revoke()
        check(runCatching { send(preview("section-c")) }.isFailure && sent==2)
    }

    @Test fun duplicateProviderReceiptCannotSettleTheNextChapterSection() {
        val owner=checkNotNull(issue())
        val route=owner.initial.route
        val rows=listOf(Literal("n0",text))
        var calls=0
        fun call(p:Preview)=owner.bind(Request("op-"+p.digest,p.digest,route,rows),p,
            "synthetic-key",slot,{true}) {_,_,consume -> consume();calls++;response}
        val first=Preview(route,"section-a",0,1,rows)
        val second=Preview(route,"section-b",0,1,rows)
        check(call(first)().outcome==Outcome.Accepted && owner.acknowledgeWrite(first,1,3))
        val duplicate=call(second)
        check(runCatching {duplicate()}.isFailure && calls==2)
        check(!owner.acknowledgeWrite(second,2,6))
        check(runCatching {duplicate()}.isFailure && calls==2)
    }

    @Test fun uncertainChapterCannotAdvanceOrReplay() {
        val owner=checkNotNull(issue())
        val route=owner.initial.route
        val rows=listOf(Literal("n0",text))
        val shown=Preview(route,"section",0,1,rows)
        var sent=0
        val call=owner.bind(Request("op","section",route,rows),shown,"synthetic-key",slot,{true}) {
            _,_,consume-> consume(); sent++; error("lost synthetic acknowledgement")
        }
        check(runCatching { call() }.isFailure)
        check(!owner.acknowledgeWrite(shown,1,1))
        check(runCatching { call() }.isFailure && sent==1)
    }
}
