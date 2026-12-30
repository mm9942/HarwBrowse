package dev.harwbrowse

import dev.harwbrowse.translation.*
import org.junit.Test

class VisiblePagePlanTest {
    private val slot=EngineSlot("tab",1,4)
    private val origin="https://reader.example.org"
    private fun permit()=checkNotNull(ArticleApproval.issue(slot,"$origin/story",origin,
        ArticleApproval.BATCH_MODEL,Target.Deutsch,true,true,true,true))

    @Test fun onlyExplicitForegroundRoutesUseVisibleCapture() {
        check(foregroundLiteralRoute(PLAN_ROUTE))
        check(foregroundLiteralRoute(HARW_LOCAL_ROUTE))
        check(!foregroundLiteralRoute("https://api.openai.com/v1/responses"))
        check(!foregroundLiteralRoute("harw-remote"))
        check(!foregroundLiteralRoute(null))
        check(!ArticleApproval.eligibleUrl("https://kakuyomu.jp/works/123","https://kakuyomu.jp"))
        check(!ArticleApproval.eligibleUrl("https://ncode.syosetu.com/n1234/","https://ncode.syosetu.com"))
        check(ArticleApproval.foregroundEligibleUrl("https://ncode.syosetu.com/n1234/","https://ncode.syosetu.com"))
        check(ArticleApproval.foregroundEligibleUrl("https://kakuyomu.jp/works/123","https://kakuyomu.jp"))
        check(ArticleApproval.foregroundEligibleUrl("https://kakuyomu.jp/works/1680000000000000000/episodes/1680000000000000001","https://kakuyomu.jp"))
        check(ArticleApproval.foregroundEligibleUrl("https://ncode.syosetu.com/n1234ab/12345/","https://ncode.syosetu.com"))
        check(!ArticleApproval.foregroundEligibleUrl("https://reader.example.org/abcdefghijklmnopqrstuvwxyzABCDEF","https://reader.example.org"))
        check(!WorldPolicy.literal("1234567890123456"))
    }

    @Test fun readerTranslationAndAgentPermissionAreDistinct() {
        val base=permit().initial
        for(site in listOf("https://syosetu.com","https://ncode.syosetu.com","https://kakuyomu.jp")) {
            val page=base.copy(url="$site/story",origin=site)
            fun routed(route:String)=page.copy(route=page.route.copy(destination=page.route.destination.copy(route=route)))
            check(WorldPolicy.allowed(routed(HARW_LOCAL_ROUTE)))
            check(WorldPolicy.allowed(routed(PLAN_ROUTE)))
            check(!WorldPolicy.allowed(routed("harw-remote")))
            check(!WorldPolicy.allowed(routed("https://api.openai.com/v1/responses")))
            check(!WorldPolicy.allowed(routed(HARW_LOCAL_ROUTE).copy(privacyAllows=false)))
            check(!WorldPolicy.allowed(routed(HARW_LOCAL_ROUTE).copy(url="$site/account")))
            check(!WorldPolicy.allowed(routed(PLAN_ROUTE).copy(url="$site/story?token=private")))
            check(!WorldPolicy.allowed(routed(HARW_LOCAL_ROUTE).copy(origin="https://elsewhere.example.org")))
        }
    }

    @Test fun foregroundIrMixesRolesWithoutPersistentMemoryAccess() {
        val base=permit().initial
        val g=base.copy(route=base.route.copy(destination=base.route.destination.copy(route=HARW_LOCAL_ROUTE)))
        val segments=listOf(Segment("ホーム",Semantic.Navigation),Segment("物語",Semantic.Heading),Segment("朝です。",Semantic.Prose))
        val scope=pageScope(g,segments)
        check(scope.binding.scope.kind==ScopeStore.Kind.ForegroundPage && scope.binding.scope.id==g.navigation)
        val memory=ScopeStore()
        check(memory.correct(scope,0,"term","value")==null && memory.read(scope,"term").value==null)
        check(runCatching{pageScope(base,segments)}.isFailure)
    }

    @Test fun quickMenuReloadStaysAtBottomForNormalAndPrivateTabs() {
        for(privateMode in listOf(false,true)) {
            val items=quickMenuItems(false,true,false,false,false,ChatView.Web,privateMode)
            check(items.last().third=="reload" && items.count{it.third=="reload"}==1)
            check(quickMenuItems(true,false,false,false,false,ChatView.Web,privateMode).none{it.third=="reload"})
        }
    }

    @Test fun unifiedMenuKeepsRoutesWithoutDuplicatingNavigation() {
        val normal=browserMenuItems(false,true,true,false,false,ChatView.Web,false)
        val routes=normal.map{it.third}
        check(routes.first()=="reload")
        check(routes.toSet().size==routes.size)
        check(routes.containsAll(listOf("star","favorites","history","translate","memory","manage","settings","close","newPrivate","new")))
        check(normal.first{it.third=="star"}.first=="starFilled")
        check(routes.none{it in setOf("back","forward","more")})
        val privateRoutes=browserMenuItems(false,false,false,false,false,ChatView.Web,true).map{it.third}
        check("star" !in privateRoutes && "chat" !in privateRoutes && "closeChat" !in privateRoutes)
        check("reload" in privateRoutes)
        val home=browserMenuItems(true,false,false,false,false,ChatView.Web,false).map{it.third}
        check(home.none{it in setOf("reload","translate","memory")})
    }

    @Test fun wholeDocumentLeaseIgnoresViewportGeometryButNotAuthority() {
        fun valid(closed:Boolean=false,surface:Boolean=true,article:Boolean=true,
                  sheet:Boolean=true,now:Long=10,until:Long=20,undo:Boolean=false) =
            loadedDocumentLeaseCurrent(closed,surface,article,sheet,now,until,undo)
        // The lifetime contract intentionally has no scroll or panel coordinate.
        check(valid())
        check(!valid(closed=true) && !valid(surface=false) && !valid(article=false))
        check(!valid(sheet=false) && !valid(now=20))
        check(valid(sheet=false,now=30,undo=true))
        check(!valid(surface=false,undo=true) && !valid(article=false,undo=true))
    }

    private fun documentGrant(route:String=HARW_LOCAL_ROUTE):WorldGrant {
        val base=permit().initial
        return base.copy(loadedDocument=true,
            route=base.route.copy(destination=base.route.destination.copy(route=route)))
    }

    @Test fun appliedVisibleExcerptRemainsUndoableOnlyOnTheSameCommittedSurface() {
        val applied=documentGrant(PLAN_ROUTE).copy(loadedDocument=false,viewport=PlanBounds.measure(900,450))
        var active=false
        val undo=DocumentUndo(applied) {active}
        check(undo.retain(slot,applied.url,applied.url,WorldState.Applied,true))
        check(undo.current()==null)
        active=true
        val restore=checkNotNull(undo.current())
        check(WorldPolicy.matches(applied,restore,true))
        check(!WorldPolicy.matches(applied,restore,false))
        check(!undo.retain(slot.copy(),applied.url,applied.url,WorldState.Applied,true))
        check(undo.current()==null)
        check(!DocumentUndo(applied.copy(viewport=null)){true}
            .retain(slot,applied.url,applied.url,WorldState.Applied,true))
    }

    @Test fun wholePageUndoSurvivesRepeatedSuspensionWithoutProviderAuthority() {
        for(route in listOf(HARW_LOCAL_ROUTE,PLAN_DOCUMENT_ROUTE)) {
            val applied=documentGrant(route)
            var foreground=false
            var live=slot
            val undo=DocumentUndo(applied) { foreground && live===it.surface }
            check(undo.current()==null)
            repeat(3) {
                check(undo.retain(slot,applied.url,applied.url,WorldState.Applied,true))
                check(undo.current()==null)
            }
            foreground=true
            val restored=checkNotNull(undo.current())
            check(restored===undo.grant && !restored.captureAllowed && !restored.shareWithPage)
            check(WorldPolicy.matches(applied,restored,true))
            check(!WorldPolicy.matches(applied,restored,false))
            check(!WorldPolicy.matches(applied.copy(navigation="other"),restored,true))
            live=slot.copy()
            check(undo.current()==null)
            live=slot
            undo.close()
            check(!undo.retain(slot,applied.url,applied.url,WorldState.Applied,true))
            check(undo.current()==null)
        }
    }

    @Test fun wholePageUndoRequiresConfirmedWriteAndExactCommittedDocument() {
        val applied=documentGrant()
        fun rejected(grant:WorldGrant=applied, surface:EngineSlot=slot, address:String=applied.url,
                     committed:String?=address, state:WorldState=WorldState.Applied, confirmed:Boolean=true) {
            val undo=DocumentUndo(grant) { true }
            check(!undo.retain(surface,address,committed,state,confirmed))
            check(undo.current()==null)
        }
        for(state in WorldState.values()) if(state!=WorldState.Applied) rejected(state=state)
        rejected(confirmed=false)
        rejected(grant=applied.copy(restoreAllowed=false))
        rejected(grant=applied.copy(loadedDocument=false))
        rejected(grant=documentGrant(PLAN_ROUTE))
        rejected(surface=slot.copy())
        rejected(surface=slot.copy(epoch=slot.epoch+1))
        rejected(address=applied.url+"/next")
        rejected(committed=null)
        rejected(committed=applied.url+"/next")
        val undo=DocumentUndo(applied) { true }
        check(undo.retain(slot,applied.url,applied.url,WorldState.Applied,true))
        check(!undo.retain(slot.copy(),applied.url,applied.url,WorldState.Applied,true))
        check(!undo.retain(slot,applied.url,applied.url,WorldState.Applied,true))
        check(undo.current()==null)
    }

    @Test fun panelAndRoundingNeverEnlargeTheViewport() {
        val frame=PageWindow(0,100,400,900,0,20,550)
        check(frame.bounds()?.heightPermille==490)
        check(frame.copy(panelTop=99).bounds()==null)
        check(frame.copy(panelTop=1010).bounds()==null)
        check(PlanBounds.measure(0,0)==null)
        check(frame.copy(y=21)!=frame)
    }

    @Test fun retainedUndoHasNoReadOrExportPermission() {
        val owner=permit()
        check(!owner.preserveUndo(slot.copy()))
        check(owner.preserveUndo(slot))
        val undo=checkNotNull(owner.live(slot))
        check(!WorldPolicy.matches(owner.initial,undo,false))
        check(WorldPolicy.matches(owner.initial,undo,true))
        check(owner.live(slot.copy())==null)
        owner.revoke()
        check(owner.live(slot)==null)
    }

    @Test fun novelCannotLendItsScopeToMenus() {
        val g=permit().initial
        val work=ScopeStore.Key(ScopeStore.Binding(
            ScopeStore.Scope("normal",ScopeStore.Kind.NovelWork,"series","work"),"ja","de"),
            ScopeStore.Position("edition","order","source",1,1))
        check(permitsSiteUi(g))
        check(!permitsSiteUi(g.copy(memory=work)))
        check(!permitsSiteUi(g.copy(origin="https://other.example.org")))
        check(!ArticleApproval.validModel("sk-accidental"))
    }

    @Test fun planProbeCannotFallBackToLoadedOffscreenQueue() {
        val js=WorldCode.bootstrap
        check("frame()!==viewport" in js && "b.top<0" in js && "b.bottom>Math.min" in js)
        check("doc.elementFromPoint(x,y)!==p" in js)
        check("form,input,textarea,select" in js && "if (bound!==0)" in js)
        check("doc.activeElement?.closest" in js && "!ceiling && doc.querySelector" in js)
        check("group.id>plan.anchor" in js)
    }
}
