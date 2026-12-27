package dev.harwbrowse.translation

import android.webkit.WebView
import dev.harwbrowse.Admission
import dev.harwbrowse.EngineSlot
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.SourceSlot
import dev.harwbrowse.directOrigin
import org.json.JSONArray
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

// Main-thread owner. Never derive trust from a URL or a page assertion. A pinned
// document has trusted, sanitized public provenance, no author script/handlers,
// and navigation locked through completion. Ordinary WebView tabs lack this grant.
internal data class ArticleGrant(
    val surface: EngineSlot, val url: String, val origin: String,
    val lease: String, val permit: String, val revision: Long,
    val memory: ScopeStore.Key, val route: TranslationRoute,
    val pinnedStaticPublic: Boolean, val scriptsAllowed: Boolean,
    val privacyAllows: Boolean, val consent: Boolean, val restoreAllowed: Boolean
)

internal enum class DomStatus { Idle, Blocked, Reading, Captured, Writing, Applied, Restoring,
    Restored, Stale, Unknown }

internal interface ArticlePort {
    fun eligible(url: String): Boolean
    fun run(script: String, done: (String?) -> Unit)
}

private class ArticleView(private val view: WebView) : ArticlePort {
    override fun eligible(url: String) = view.url == url && view.settings.javaScriptEnabled &&
        view.settings.blockNetworkLoads
    override fun run(script: String, done: (String?) -> Unit) {
        view.evaluateJavascript(script) { done(it) }
    }
}

// One capture and at most one apply/restore pair. Never retry an unacknowledged
// write. Invalidate on navigation, route/permit change or disposal. The host must
// keep the document pinned until callback even if the user leaves the UI.
internal class ArticleDom(private val port: ArticlePort, private val current: () -> ArticleGrant?) {
    constructor(view: WebView, current: () -> ArticleGrant?) : this(ArticleView(view), current)

    private val nonce = UUID.randomUUID().toString()
    private var grant: ArticleGrant? = null
    private var translated: String? = null
    var status = DomStatus.Idle
        private set
    private var input: Live? = null
    var reducer: PageTranslation? = null
        private set

    private fun allowed(g: ArticleGrant, restoring: Boolean): Boolean {
        if (!g.pinnedStaticPublic || !g.privacyAllows || !g.scriptsAllowed ||
            !(if (restoring) g.restoreAllowed else g.consent) ||
            g.lease.isBlank() || g.permit.isBlank() || g.revision < 0 ||
            g.url.length !in 1..2048 || directOrigin(g.url) != g.origin) return false
        val uri = URI(g.url)
        val host = uri.host.lowercase()
        if (uri.rawQuery != null || uri.rawFragment != null || uri.port != -1 ||
            !host.matches(Regex("[a-z0-9.-]+\\.[a-z]{2,}")) ||
            host.substringAfterLast('.') in setOf("local", "internal", "localhost", "invalid", "lan", "home", "arpa", "test") ||
            !uri.rawPath.matches(Regex("/[A-Za-z0-9_./-]*")) ||
            Regex("login|account|auth|checkout|payment|profile|password|reset|private|token|session|admin|inbox", RegexOption.IGNORE_CASE)
                .containsMatchIn(g.url)) return false
        return port.eligible(g.url)
    }

    private fun valid(restore: Boolean = false): Boolean {
        val now = current() ?: return false
        val initial = grant ?: return false
        return (if (restore) now.copy(consent = initial.consent) else now) == initial && allowed(now, restore)
    }

    private fun stop(reason: DomStatus): DomStatus {
        reducer?.invalidate()
        input = null
        reducer = null
        translated = null
        grant = null
        status = reason
        return reason
    }

    fun invalidate() = stop(if (status in setOf(DomStatus.Writing, DomStatus.Restoring, DomStatus.Unknown))
        DomStatus.Unknown else DomStatus.Stale)

    fun capture(ordinal: Int, done: (DomStatus) -> Unit) {
        if (status != DomStatus.Idle) return done(status)
        val g = current()
        if (ordinal !in 0..31 || g == null || !allowed(g, false)) return done(stop(DomStatus.Blocked))
        grant = g
        status = DomStatus.Reading
        val script = ArticleScript.call(ArticleScript.capture, nonce, g.origin, g.url, ordinal)
        port.run(script) { raw ->
            if (status != DomStatus.Reading || !valid()) return@run done(stop(DomStatus.Stale))
            val live = runCatching {
                require(raw != null && raw.length <= 8192)
                val result = JSONArray(raw)
                require(result.length() == 4 && result.get(0) == nonce)
                val role = when (result.get(1)) {
                    "p" -> Semantic.Prose
                    "h" -> Semantic.Heading
                    else -> error("role")
                }
                val text = result.get(2) as String
                require(literal(text))
                val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                val id = (result.get(3) as Int).toLong()
                require(id in 1L..512L)
                val slot = SourceSlot("n0", id, g.revision, hash, id)
                val plan = Admission(g.surface, "top", g.lease, "article-$id", g.revision, nonce,
                    g.route.destination.stamp, g.permit, emptyMap(), listOf(slot))
                val document = Document(g.origin, plan, g.memory, listOf(Segment(text, role)))
                reducer = PageTranslation(document, g.route)
                Live(document, g.route, scriptsEnabled = true, authorized = true)
            }.getOrNull() ?: return@run done(stop(DomStatus.Blocked))
            input = live
            status = DomStatus.Captured
            done(status)
        }
    }

    // Check again before review, approval and receipt. No provider transport here.
    fun live(): Live? {
        if (status != DomStatus.Captured) return null
        if (!valid()) stop(DomStatus.Stale)
        return input
    }

    fun apply(done: (DomStatus) -> Unit) {
        val now = live() ?: return done(status)
        val change = reducer?.apply(now) ?: return done(status)
        write(change, false, done)
    }

    fun restore(done: (DomStatus) -> Unit) {
        if (status != DomStatus.Applied) return done(status)
        if (!valid(true)) return done(stop(DomStatus.Stale))
        val change = reducer?.restore(checkNotNull(grant).surface, true)
            ?: return done(stop(DomStatus.Stale))
        write(change, true, done)
    }

    private fun write(change: TextChange, restore: Boolean, done: (DomStatus) -> Unit) {
        val doc = checkNotNull(input).document
        val original = doc.segments.single().text
        val expected = if (restore) translated else original
        val value = change.replacement.singleOrNull()
        if (change.admission != doc.admission || change.expected.singleOrNull() != expected ||
            value == null || !literal(value) || (restore && value != original) || !valid(restore))
            return done(stop(DomStatus.Stale))
        val pending = if (restore) DomStatus.Restoring else DomStatus.Writing
        status = pending
        port.run(ArticleScript.call(ArticleScript.write, nonce, restore, expected, value)) { raw ->
            if (status != pending || !valid(restore) || raw !in listOf("true", "false"))
                return@run done(stop(DomStatus.Unknown))
            checkNotNull(reducer).complete(change, raw == "true")
            if (raw == "false") return@run done(stop(DomStatus.Stale))
            if (restore) stop(DomStatus.Restored) else {
                translated = value
                status = DomStatus.Applied
            }
            done(status)
        }
    }

    private fun literal(s: String) = s.length in 1..1024 && s.isNotBlank() &&
        s.none { it.isISOControl() || it == '<' || it == '>' || it == '@' || it in '\u202a'..'\u202e' ||
            it in '\u2066'..'\u2069' } && s.toByteArray().toString(Charsets.UTF_8) == s &&
        !Regex("""\d{4}|(?:\d[ -]?){6}|[A-Za-z0-9_-]{32}|password|passcode|secret|token|credential|otp|iban|credit card|https?://""",
            RegexOption.IGNORE_CASE).containsMatchIn(s)
}

internal object ArticleScript {
    fun call(body: String, vararg args: Any?): String {
        require(body === capture || body === write)
        val json = JSONArray().apply { args.forEach { put(it) } }.toString()
        val data = Base64.getEncoder().encodeToString(json.toByteArray())
        return "($body)(JSON.parse(new TextDecoder().decode(Uint8Array.from(atob('$data'),c=>c.charCodeAt(0)))))"
    }

    val capture = """
    (args) => {
      'use strict';
      const [key, origin, url, index] = args;
      const d = document;
      const here = () => window.top === window && location.origin === origin &&
        location.href === url && document === d && d.visibilityState === 'visible' &&
        d.designMode === 'off';
      if (!here() || window.__harwAppliedV1 || d.querySelector('script,iframe,frame,object,embed,form,input,textarea,select,[contenteditable],meta[http-equiv]')) return null;
      const denied = 'a,button,style,noscript,template,svg,math,canvas,dialog,[hidden],[inert],[aria-hidden],[role],[translate=no],[data-private],[autocomplete],[tabindex]';
      const walker = d.createTreeWalker(d.body, NodeFilter.SHOW_TEXT);
      function visible(n) {
        const p = n.parentElement;
        if (!p || p.childNodes.length !== 1 || !p.matches('article p,article h1,article h2,article h3,main p,main h1,main h2,main h3') ||
            p.isContentEditable || p.closest(denied) || n.length > 1024 || !n.data.trim() ||
            /[@<>\u0000-\u001f\u007f]|\d{4}|(?:\d[ -]?){6}|[A-Za-z0-9_-]{32}|password|passcode|secret|token|credential|otp|iban|credit card|https?:\/\//i.test(n.data)) return false;
        let depth = 0;
        for (let a = p; a; a = a.parentElement) {
          if (++depth > 32) return false;
          const s = getComputedStyle(a);
          if (s.display === 'none' || s.visibility !== 'visible' || s.opacity !== '1' ||
              s.contentVisibility === 'hidden' || s.clipPath !== 'none' || s.filter !== 'none' ||
              s.color.startsWith('rgba(') || s.webkitTextFillColor?.startsWith('rgba(') || parseFloat(s.fontSize) < 8) return false;
        }
        const r = d.createRange();
        r.selectNodeContents(n);
        const rects = Array.from(r.getClientRects());
        return rects.length > 0 && rects.every(b => b.width > 0 && b.height > 0 &&
          b.left >= 0 && b.right <= innerWidth && b.top >= 0 && b.bottom <= innerHeight &&
          d.elementFromPoint(b.left + b.width/2, b.top + b.height/2) === p);
      }
      let count = 0;
      for (let i = 0; i < 512; ++i) {
        const node = walker.nextNode();
        if (!node) break;
        if (!visible(node) || count++ !== index) continue;
        const parent = node.parentElement, source = node.data;
        let applied = false, expected = source, stale = false;
        const observer = new MutationObserver(() => { stale = true; observer.disconnect(); });
        const previous = Object.getOwnPropertyDescriptor(window, '__harwObserverV1')?.value;
        if (previous instanceof MutationObserver) previous.disconnect();
        observer.observe(d, {subtree:true,childList:true,characterData:true,attributes:true});
        const commit = ([token, undo, before, after]) => {
          if (window.__harwArticleV1 !== commit || token !== key || stale || undo !== applied || !here() || !node.isConnected ||
              node.ownerDocument !== d || node.parentElement !== parent || node.data !== expected ||
              before !== expected || typeof after !== 'string' || !after.trim() || after.length > 1024 ||
              /[<>\u0000-\u001f\u007f]/.test(after) || (undo && after !== source) ||
              (!undo && !visible(node)) || observer.takeRecords().length) return false;
          if (!undo) Object.defineProperty(window, '__harwAppliedV1', {value:true, configurable:true});
          node.data = after;
          observer.takeRecords();
          expected = after;
          applied = true;
          if (undo) { stale = true; observer.disconnect(); delete window.__harwArticleV1; delete window.__harwObserverV1; delete window.__harwAppliedV1; }
          return true;
        };
        Object.defineProperty(window, '__harwObserverV1', {value:observer, configurable:true});
        Object.defineProperty(window, '__harwArticleV1', {value:commit, configurable:true});
        return [key, parent.localName === 'p' ? 'p' : 'h', source, i+1];
      }
      return null;
    }
    """.trimIndent()

    val write = "(data) => typeof window.__harwArticleV1 === 'function' && window.__harwArticleV1(data)"
}
