package dev.harwbrowse.translation

import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IsolatedWorldArticleBridgeTest {
    private val origin = "https://example.org"
    private val url = "$origin/story"
    private val binding = ScopeStore.Binding(ScopeStore.Scope("profile", ScopeStore.Kind.Site, origin),
        "en", "de")
    private val grant = WorldGrant("navigation", url, origin, EngineSlot("tab", 1, 2), "permit", 3,
        ScopeStore.Key(binding), TranslationRoute(Destination("owner", "route", "model", "stamp"),
            Target.Deutsch, Usage(1, 512, 0)), publicArticle = true, scriptsAllowed = true,
        privacyAllows = true, captureAllowed = true, shareWithPage = true, restoreAllowed = true)

    @Test fun deadRendererNeverCallsNativeHookRemoval() {
        var calls=0
        releaseWorldHooks(false,{calls++},{calls++})
        check(calls==0)
        releaseWorldHooks(true,{calls++;error("script")},{calls++})
        check(calls==2)
    }

    @Test fun distinctNavigationChannelsCannotRemoveEachOthersListener() {
        val one="HarwArticleSignal_"+"a".repeat(32)
        val two="HarwArticleSignal_"+"b".repeat(32)
        val first=WorldCode.forNavigation(url,"same-url",one)
        val second=WorldCode.forNavigation(url,"same-url",two)
        check(one in first && two !in first && two in second && one !in second)
        check(first!=second)
        check(runCatching {WorldCode.forNavigation(url,"same-url","HarwArticleSignal;alert(1)")}.isFailure)
    }

    @Test fun navigationEntrypointsCannotCollideInsideOnePersistentWorld() {
        val first=WorldCode.forNavigation(url,"first","HarwArticleSignal_"+"a".repeat(32))
        val next=WorldCode.forNavigation(url,"next","HarwArticleSignal_"+"b".repeat(32))
        fun entry(js:String)=Regex("Object\\.defineProperty\\(globalThis, '([A-Za-z0-9_]+)'").find(js)!!.groupValues[1]
        val a=entry(first);val b=entry(next)
        check(a!=b) { "A replacement script must never redefine the old document entrypoint" }
        check("globalThis.$a(" in WorldCode.command("first","read",url,0))
        check("globalThis.$b(" in WorldCode.command("next","read",url,0))
    }

    @Test fun handshakeAcceptsIsolatedSignalBeforeNativeUrlCommit() {
        // WebView.url may still identify the previous document when the exact
        // origin-scoped isolated world emits its document-start signal.
        check(WorldHandshake.accepts(true, true, origin, origin, "ready:nonce", "nonce", false, true))
        check(!WorldHandshake.accepts(true, false, origin, origin, "ready:nonce", "nonce", false, true))
        check(!WorldHandshake.accepts(true, true, "https://other.example", origin, "ready:nonce", "nonce", false, true))
        check(!WorldHandshake.accepts(true, true, origin, origin, "ready:old", "nonce", false, true))
        check(!WorldHandshake.accepts(true, true, origin, origin, "ready:nonce", "nonce", true, true))
        check(!WorldHandshake.accepts(true, true, origin, origin, "ready:nonce", "nonce", false, false))
    }

    @Test fun readyOnlyForTheIntendedMainDocument() {
        check(WorldPolicy.ready(grant, grant, origin, true, url))
        check(!WorldPolicy.ready(grant, grant, origin, false, url))
        check(!WorldPolicy.ready(grant, grant, "https://example.org.other.com", true, url))
        check(!WorldPolicy.ready(grant, grant, origin, true, url + "/other"))
        check(!WorldPolicy.ready(grant, grant.copy(navigation = "reload"), origin, true, url))
        check(!WorldPolicy.ready(grant, grant.copy(surface = EngineSlot("other", 1, 2)), origin, true, url))
    }

    @Test fun denyPrivateRoutesAndDisabledScripts() {
        for (g in listOf(grant.copy(publicArticle = false), grant.copy(privacyAllows = false),
            grant.copy(scriptsAllowed = false), grant.copy(url = "$origin/account"),
            grant.copy(url = "$url?key=value"), grant.copy(url = "https://user@example.org/story"),
            grant.copy(origin = "*"), grant.copy(url = "https://127.0.0.1/", origin = "https://127.0.0.1")))
            check(!WorldPolicy.allowed(g))
    }

    @Test fun staleReceiptCannotWriteOrRestore() {
        for (g in listOf(null, grant.copy(navigation = "other"), grant.copy(revision = 4),
            grant.copy(permit = "new"), grant.copy(surface = grant.surface.copy(epoch = 3)),
            grant.copy(privacyAllows = false), grant.copy(scriptsAllowed = false))) {
            check(!WorldPolicy.matches(grant, g, false))
            check(!WorldPolicy.matches(grant, g, true))
        }
        val restoreOnly = grant.copy(captureAllowed = false, shareWithPage = false)
        check(!WorldPolicy.matches(grant, restoreOnly, false))
        check(WorldPolicy.matches(grant, restoreOnly, true))
        check(!WorldPolicy.matches(grant, restoreOnly.copy(restoreAllowed = false), true))
    }

    @Test fun wholeDocumentScopeCannotBeAcquiredFromAnExcerptOrUnrelatedRoute() {
        val local=grant.copy(route=grant.route.copy(destination=grant.route.destination.copy(route=HARW_LOCAL_ROUTE)))
        val document=local.copy(loadedDocument=true)
        check(WorldPolicy.allowed(document))
        check(!WorldPolicy.matches(local,document,false))
        check(!WorldPolicy.matches(document,local,true))
        check(!WorldPolicy.allowed(grant.copy(loadedDocument=true)))
        check(!WorldPolicy.allowed(document.copy(route=document.route.copy(destination=document.route.destination.copy(route=PLAN_ROUTE)))))
        val external=document.copy(route=document.route.copy(destination=document.route.destination.copy(route=PLAN_DOCUMENT_ROUTE)))
        check(!WorldPolicy.allowed(external))
        val visible=external.copy(viewport=PlanBounds.measure(800,500))
        check(WorldPolicy.allowed(visible))
        check(!WorldPolicy.matches(visible,external,false))
        check(!WorldPolicy.allowed(external.copy(loadedDocument=false)))
        check(!WorldPolicy.matches(document,external,false))
    }

    @Test fun dataCannotSelectExecutableCode() {
        val hostile = "');location.href='x';//"
        val command = WorldCode.command("key", "apply", url, "source", hostile)
        check(hostile !in command && url !in command)
        val data = command.substringAfter("atob('").substringBefore("'")
        check(JSONArray(Base64.getDecoder().decode(data).toString(Charsets.UTF_8)).getString(4) == hostile)
        check(runCatching { WorldCode.command("key", hostile, url, 0) }.isFailure)
        check(!WorldPolicy.literal("<script>") && !WorldPolicy.literal("secret 012345"))
        check(WorldPolicy.literal("Grüße aus Köln."))
    }

    @Test fun protocolHasFixedReadinessAndOneWriteSite() {
        val js = WorldCode.bootstrap
        check("postMessage('ready:' + generation)" in js && "postMessage('expired:' + old.key)" in js)
        check("location.href !== target" in js)
        val first=WorldCode.forNavigation(url,"first")
        check(first!=WorldCode.forNavigation(url,"next") && url !in first && "__NAV_DATA__" !in first)
        check(js.split("postMessage(").size == 3 && js.split("x.node.data = after").size == 2)
        for (guard in listOf("window !== window.top", "location.href !== url", "MutationObserver",
            "x.node.parentElement !== x.parent", "x.node.data !== x.expected",
            "x.observer.takeRecords()", "v!==x.nodes[i].source", "getClientRects", "isContentEditable"))
            check(guard in js)
        for (forbidden in listOf("innerHTML", "outerHTML", "fetch(", "eval(", "new Function",
            "XMLHttpRequest", "document.write", "sendBeacon")) check(forbidden !in js)
        val raw = JSONArray().put("key").put(true).toString()
        check(WorldCode.decode(raw).getBoolean(1))
        check(WorldCode.decode(JSONObject.quote(raw)).getBoolean(1))
        check(runCatching { WorldCode.decode("x".repeat(16385)) }.isFailure)
    }

    @Test fun sourceProbeMustPrecedeWriteAndRejectOldGeneration() {
        val js = WorldCode.bootstrap
        val probe = js.indexOf("if (op === 'check')")
        check(js.indexOf("x.node.data !== x.expected") in 1 until probe)
        check(js.indexOf("x.observer.takeRecords()") in 1 until probe)
        check(js.indexOf("x.node.data = after") > probe)
        check("new MutationObserver(records=>{if(unsafeRecords(records))expire();})" in js)
        check("['class','style'].includes(r.attributeName)" in js && "!inventory()" in js)
        check(WorldCode.expired("expired:new", "new"))
        check(!WorldCode.expired("expired:old", "new"))
        val old = JSONArray().put("old").put(true)
        check(!WorldCode.confirmed(old, "new"))
        check(!WorldCode.confirmed(JSONArray().put("new").put(false), "new"))
        check(!WorldCode.confirmed(JSONArray().put("new").put("true"), "new"))
        check(WorldCode.confirmed(JSONArray().put("new").put(true), "new"))
    }

    @Test fun continuationRequiresExactAnchorAndRestoresInOneTurn() {
        val js=WorldCode.bootstrap
        for(token in listOf("plan.anchor!==anchor","id<=anchor","plan.previous!==arg",
            "item.node.data!==item.expected","plan.observer.takeRecords()","x.history.concat(x.nodes)"))
            check(js.indexOf(token) in 1 until js.indexOf("x.node.data = after"))
        check("scrollTo(" !in js && "scrollIntoView(" !in js)
    }
}
