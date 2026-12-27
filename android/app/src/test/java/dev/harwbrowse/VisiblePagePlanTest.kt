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
        check("form,input,select" in js && "if (bound!==0)" in js)
        check("group.id>plan.anchor" in js)
    }
}
