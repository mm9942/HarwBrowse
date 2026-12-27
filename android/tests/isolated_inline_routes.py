"""Synthetic Chromium coverage of the production isolated-world DOM program.

No Android runtime, WebKit message transport, URL eligibility or provider is exercised.
"""
import base64
import json
import os
from pathlib import Path
from textwrap import dedent

from playwright.sync_api import sync_playwright

URL = "https://fixture.invalid/article"
KEY = "synthetic-navigation"
ORIGINAL = ["地図", "と", "注釈", "を見て。"]
GERMAN = ["Karte", " und ", "Anmerkungen", " ansehen."]
HTML = """<!doctype html><meta charset="utf-8"><style>body{font:18px sans-serif}</style>
<main><p><a href="/map">地図</a>と<a href="/notes">注釈</a>を見て。</p></main>
<button type="button" id="focus">保つ</button>"""
BRIDGE = (Path(__file__).resolve().parents[1] / "app/src/main/java/dev/harwbrowse"
          / "translation/IsolatedWorldArticleBridge.kt")


def bootstrap():
    kotlin = BRIDGE.read_text(encoding="utf-8")
    raw = kotlin.split('val bootstrap = """', 1)[1].split('""".trimIndent()', 1)[0]
    assert raw.count("__NAV_DATA__") == 1
    data = json.dumps([URL, KEY], separators=(",", ":")).encode()
    return dedent(raw).strip().replace("__NAV_DATA__", base64.b64encode(data).decode())


def labels_match(links):
    # Semantic fixture oracle, separate from the ordered slot protocol.
    return links == [["/map", "Karte"], ["/notes", "Anmerkungen"]]


def scenario(browser, mutation=None, heading=False, layout=None):
    html = HTML
    if layout:
        html += """<h2>\n  River\t</h2><p>\n Daybreak\n</p>
        <p style="white-space:pre-line">\nVerbatim\n</p>
        <p>\nNever\nsplit\n</p><p>\nToken value\n</p>
        <p><span>\nWrapped text\n</span></p>
        <p data-private>\nPrivate text\n</p>"""
    if heading:
        html += """<h2>Read <em>today</em></h2>
        <h3>Keep <span data-private>protected</span></h3>
        <h4>Open <a href="/blocked">nested link</a></h4>
        <h5>Leave <b hidden>hidden</b></h5>"""
    context = browser.new_context(viewport={"width": 390, "height": 720}, service_workers="block")
    context.route("**/*", lambda route: route.fulfill(body=html, content_type="text/html")
                  if route.request.url == URL else route.abort())
    try:
        page = context.new_page()
        page.goto(URL)
        page.evaluate("""() => {
          document.querySelector('#focus').focus();
          const p = document.querySelector('p');
          const nodes = () => Array.from(p.childNodes, n => n.nodeType === 3 ? n : n.firstChild);
          const saved = nodes();
          const parents = saved.map(n => n.parentNode);
          window.inspectFixture = () => ({
            same: nodes().every((n,i) => n === saved[i] && n.parentNode === parents[i]),
            links: Array.from(p.children, a => [a.getAttribute('href'),a.textContent]),
            values: nodes().map(n => n.data),
            focus: document.activeElement.id
          });
        }""")
        before = page.evaluate("inspectFixture()")
        assert before["values"] == ORIGINAL and before["focus"] == "focus"
        client = context.new_cdp_session(page)
        client.send("Page.enable")
        frame = client.send("Page.getFrameTree")["frameTree"]["frame"]["id"]
        world = client.send("Page.createIsolatedWorld", {
            "frameId": frame, "worldName": "HarwArticleIsolatedV1"
        })["executionContextId"]

        def evaluate(expression):
            reply = client.send("Runtime.evaluate", {
                "contextId": world, "expression": expression, "returnByValue": True
            })
            assert "exceptionDetails" not in reply, reply
            return reply["result"].get("value")

        def command(op, arg, after=None):
            data = json.dumps([KEY, op, URL, arg, after])
            return json.loads(evaluate("globalThis.__harwWorldV1(" + data + ")"))

        evaluate("globalThis.signals=[]; globalThis.HarwArticleSignal={postMessage:s=>signals.push(s)}; void 0")
        evaluate(bootstrap())
        assert evaluate("signals") == ["ready:" + KEY]
        assert page.evaluate("typeof globalThis.__harwWorldV1") == "undefined"
        if layout:
            original = page.evaluate("document.body.innerHTML")
            # The first fixture paragraph has four indivisible members. A
            # one-row capture must skip it; only the two plain blocks fit.
            assert command("read", [0, 1, 0, 0, True]) == [KEY, [], 0, False]
            assert command("read", [0, 1, 0, 900, True, True]) == []
            assert command("read", [0, 1, 0, 0, True, True]) == [
                KEY, [["River", 1, "h", 1]], 0, True
            ]
            assert command("check", ["River"]) == [KEY, True]
            assert command("apply", ["River"], ["x" * 1024]) == [KEY, False]
            assert command("apply", ["River"], ["\nFluss"]) == [KEY, False]
            assert page.evaluate("document.body.innerHTML") == original
            if layout == "changed":
                page.evaluate(r"document.querySelector('h2').firstChild.data='\n River\t'")
                assert command("apply", ["River"], ["Fluss"]) == [KEY, False]
                assert page.evaluate("document.querySelector('h2').textContent") == "\n River\t"
                return
            assert command("apply", ["River"], ["Fluss"]) == [KEY, True]
            assert page.evaluate("document.querySelector('h2').textContent") == "\n  Fluss\t"
            assert command("read", [0, 1, 1, 0, True, True]) == [
                KEY, [["Daybreak", 2, "p", 2]], 0, False
            ]
            if layout == "earlier":
                assert command("undoHistory", 1) == [KEY, True]
            else:
                assert command("apply", ["Daybreak"], ["Morgen"]) == [KEY, True]
                assert command("undo", ["Morgen"], ["Fake"]) == [KEY, False]
                assert command("undo", ["Morgen"], ["Daybreak"]) == [KEY, True]
            assert page.evaluate("document.body.innerHTML") == original
            return
        if heading:
            original = ORIGINAL + ["Read ", "today"]
            translated = GERMAN + ["Heute ", "lesen"]
            page.evaluate("window.emphasis = document.querySelector('h2 em')")
            source = page.evaluate("document.body.innerHTML")
            # Keep protected, hidden and interactive descendants out in their entirety.
            assert command("read", [0, 1, 0, 0, False]) == [KEY, [], 0, False]
            assert command("read", [0, 8, 0, 0, False]) == [
                KEY, [[s, i + 1, "p", 1] for i, s in enumerate(ORIGINAL)] +
                [["Read ", 5, "h", 5], ["today", 6, "h", 5]], 0, False
            ]
            assert command("apply", original, translated[:-1]) == [KEY, False]
            assert page.evaluate("document.body.innerHTML") == source
            assert command("apply", original, translated) == [KEY, True]
            assert page.evaluate("document.querySelector('h2').textContent") == "Heute lesen"
            assert page.evaluate("document.querySelector('h2 em') === emphasis")
            assert command("undo", translated, original) == [KEY, True]
            assert page.evaluate("document.body.innerHTML") == source
            assert page.evaluate("document.querySelector('h2 em') === emphasis")
            return
        # An indivisible sentence must not leak a prefix into a smaller capture.
        assert command("read", [0, 3, 0, 0, False]) == [KEY, [], 0, False]
        assert command("read", [0, 8, 0, 0, False]) == [
            KEY, [[s, i + 1, "p", 1] for i, s in enumerate(ORIGINAL)], 0, False
        ]
        assert command("check", ORIGINAL) == [KEY, True]
        if mutation:
            page.evaluate(mutation)
            changed = page.evaluate("inspectFixture()")
            assert evaluate("signals") == ["ready:" + KEY, "expired:" + KEY]
            assert command("apply", ORIGINAL, GERMAN) == [KEY, False]
            assert page.evaluate("inspectFixture()") == changed
            return

        for invalid in (GERMAN[:-1], GERMAN[:-1] + ["<em>"]):
            assert command("apply", ORIGINAL, invalid) == [KEY, False]
            assert page.evaluate("inspectFixture()") == before
        assert command("apply", ORIGINAL, GERMAN) == [KEY, True]
        after = page.evaluate("inspectFixture()")
        assert after["same"] and after["focus"] == "focus" and after["values"] == GERMAN
        assert labels_match(after["links"])
        assert not labels_match([["/map", "Anmerkungen"], ["/notes", "Karte"]])
        assert command("undo", GERMAN, ORIGINAL) == [KEY, True]
        assert page.evaluate("inspectFixture()") == before
    finally:
        context.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        chromium = pw.chromium.launch(executable_path=os.getenv("CHROMIUM", "/usr/bin/chromium"))
        try:
            scenario(chromium)
            scenario(chromium, heading=True)
            for case in ("restore", "earlier", "changed"):
                scenario(chromium, layout=case)
            scenario(chromium, "document.querySelector('a').setAttribute('href','/changed')")
            scenario(chromium, """() => {
              const text = document.querySelector('a').firstChild;
              text.replaceWith(text.cloneNode());
            }""")
        finally:
            chromium.close()
