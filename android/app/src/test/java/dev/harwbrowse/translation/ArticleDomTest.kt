package dev.harwbrowse.translation

import dev.harwbrowse.Destination
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.Outcome
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class ArticleDomTest {
    private val scope = ScopeStore.Scope("profile", ScopeStore.Kind.Site, "site")
    private val grant = ArticleGrant(EngineSlot("tab", 2, 4), "https://example.org/article",
        "https://example.org", "lease", "permit", 2,
        ScopeStore.Key(ScopeStore.Binding(scope, "en", "de")),
        TranslationRoute(Destination("account", "provider", "model", "stamp"), Target.Deutsch, Usage(1, 256, 0)),
        pinnedStaticPublic = true, scriptsAllowed = true, privacyAllows = true,
        consent = true, restoreAllowed = true)

    private class Port : ArticlePort {
        var enabled = true
        var calls = 0
        lateinit var args: JSONArray
        lateinit var reply: (String?) -> Unit
        override fun eligible(url: String) = enabled
        override fun run(script: String, done: (String?) -> Unit) {
            calls++
            val data = script.substringAfterLast("atob('").substringBefore("'")
            args = JSONArray(Base64.getDecoder().decode(data).toString(Charsets.UTF_8))
            reply = done
        }
    }

    private val port = Port()
    private var now = grant
    private val dom = ArticleDom(port) { now }

    private fun captured() {
        dom.capture(0) { check(it == DomStatus.Captured) }
        port.reply(JSONArray().put(port.args.getString(0)).put("p").put("A short story").put(5).toString())
        check(checkNotNull(dom.live()).document.admission.slots.single().bindingId == 5L)
    }

    private fun prepared() {
        captured()
        val r = checkNotNull(dom.reducer)
        val live = checkNotNull(dom.live())
        val req = checkNotNull(r.approve(live, checkNotNull(r.review(live))))
        check(r.receive(live, Result(req.operation, req.digest, "stamp", Outcome.Accepted,
            listOf(Literal("n0", "Eine Geschichte")))) == Phase.Ready)
    }

    @Test fun scriptBoundaries() {
        val js = ArticleScript.capture
        listOf("MutationObserver", "isContentEditable", "getClientRects", "location.origin", "window.top",
            "node.parentElement !== parent", "node.data !== expected", "observer.takeRecords()", "node.data = after")
            .forEach { check(it in js) }
        listOf("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "fetch(",
            "XMLHttpRequest", "WebSocket", "sendBeacon", "eval(", "new Function")
            .forEach { check(it !in js) }
        val input = "');window.untrusted=true;//"
        check(input !in ArticleScript.call(ArticleScript.write, input))
        check(runCatching { ArticleScript.call(input) }.isFailure)
    }

    @Test fun refuseBeforeScript() {
        for (blocked in listOf(grant.copy(pinnedStaticPublic = false), grant.copy(consent = false),
            grant.copy(scriptsAllowed = false), grant.copy(privacyAllows = false),
            grant.copy(url = "https://example.org/account"), grant.copy(url = "https://example.org/?secret"),
            grant.copy(origin = "https://another.org"), grant.copy(origin = "https://localhost", url = "https://localhost/"))) {
            ArticleDom(port) { blocked }.capture(0) { check(it == DomStatus.Blocked) }
        }
        port.enabled = false
        dom.capture(0) { check(it == DomStatus.Blocked) }
        check(port.calls == 0)
    }

    @Test fun navigationDiscardsLateCapture() {
        dom.capture(0) { check(it == DomStatus.Stale) }
        now = grant.copy(surface = grant.surface.copy(epoch = 3))
        port.reply(null)
        check(dom.live() == null)
    }

    @Test fun revokedBeforeWrite() {
        prepared()
        now = grant.copy(consent = false)
        dom.apply { check(it == DomStatus.Stale) }
        check(port.calls == 1)
    }

    @Test fun restoreWithSeparateLocalPermissionAndRejectChangedValues() {
        prepared()
        dom.apply { check(it == DomStatus.Applied) }
        check(port.args.getString(2) == "A short story" && port.args.getString(3) == "Eine Geschichte")
        port.reply("true")
        now = grant.copy(consent = false)
        dom.restore { check(it == DomStatus.Stale) }
        check(port.args.getBoolean(1) && port.args.getString(2) == "Eine Geschichte")
        check(port.args.getString(3) == "A short story")
        port.reply("false")
        check(dom.status == DomStatus.Stale && port.calls == 3)
    }

    @Test fun restoreAcknowledged() {
        prepared()
        dom.apply {}
        port.reply("true")
        dom.restore {}
        port.reply("true")
        check(dom.status == DomStatus.Restored && dom.reducer == null)
    }

    @Test fun uncertainWriteCannotBeReplayed() {
        prepared()
        dom.apply {}
        now = grant.copy(revision = 3)
        port.reply("true")
        dom.apply {}
        check(dom.status == DomStatus.Unknown && port.calls == 2)
    }
}
