# Shared Harwness provider and local translation SDK

Browser settings consume the common Android provider SDK instead of
maintaining another model catalogue. The SDK hands off the actual Harwness
provider files, encrypted Android Keystore slots, model discovery and
role-specific assignments to the Rust/UniFFI implementation.

- Native Rust source: Harwness PR #242, `a054392b9d76f2d5ad68950c41d0febf45bf1e0c` (explicit automatic source-language inference; exact target script and locale).
- Shared Kotlin settings, Keystore and local translation consumer:
  `15576e642500e6c699301278b0ab77ab9b119d54` in the same PR. The revised shared
  settings presentation is pinned at `87280c0549f03a5c3072151e51aed1f059620640`. Export stripping:
  `2f2ad21c0b9dbc9d0ce5647a8f98d6e28ae3032b`.
- ARM64 API 28 Android library built with NDK r28c; bindings generated from
  that exact library, then unneeded static symbols stripped. All 2,861 defined
  dynamic exports and executable .text bytes match before/after stripping. ELF
  LOAD alignment 16 KiB.
- Consumer inputs reviewed by path and SHA-256 in `android/app/build.gradle.kts`.
  Do not simply accept changes to package digests without reviewing the source.
- Build the common export in a clean Harwness checkout using
  `mobile/scripts/build-common-app-sdk OUTPUT_DIR JNA_5.17.0_AAR`.
  The reviewed source-based build can produce different bytes on other hosts;
  record and review the new digests when intentionally updating the artifact.
- Pass `-PharwCommonAppSdk=/path/to/verified/export` to Gradle. Do not mix it
  with the legacy `harwInputs` optional debug SDK.

## Native live-renderer IR (Beta 17)

Harwness PR #242 `15e1a82364431fbfd01290e8896930c994eb1c5c` adds
`harw-frontend-ir::live` and the real UniFFI `LocalPagePermit` consumer. Its
exact official common ARM64 export (all manifest files verified) has native
SHA-256 `f145946e650f1b6e72c993426a90415cbc5ee93269a1130e11fae3c700f56324`
and Kotlin binding SHA-256 `3628878e5bba715d5564391e1fb7e512308aa329f1b2eeedcd7bacde431301c2`.
The old detached literal SDK remains available to other consumers; this Browser
uses the native live compiler instead.

1. WebView still performs real HTML/CSS/JavaScript layout and navigation.
2. The origin-pinned isolated DOM adapter lowers visible, eligible literals
   into `RenderIr`: surface, navigation, epoch/revision, ordered slot IDs,
   protected group IDs, semantic role, and exact original text. Unrelated
   forms/iframes do not block a whole page; form fields, hidden/private
   subtrees, frames, credential activity and active modal dialogs are excluded.
3. Harwness lowers to `harw_frontend_ir::live::Plan`, retaining source digests
   and native IDs locally. Its model language contains semantic roles, local
   protected-group ordinals and literal text, never DOM IDs, selectors, URLs,
   executable code or credentials. A foreground-page scope is ephemeral and
   cannot read or write persistent memory. The reviewed viewport remains bounded
   (up to 16 slots and 4096 characters); the app does not fetch another page.
4. Exact selected provider/model, explicit approval and fresh document probe
   precede dispatch. The Rust compiler validates the candidate and projects it
   back to ordered typed slot patches. Android verifies slot/group/role identity
   and the isolated renderer verifies before-images and visibility again before
   applying reversible CharacterData updates. No new HTML or JavaScript is
   produced by the model. Unrelated carousel changes do not invalidate exact
   captured groups; targeted mutation and stale document revisions do.

Evidence: the real headless Chromium synthetic HTTPS fixture failed on the old whole-document guard and now captures six ordered navigation/heading/prose slots, preserves links, applies and restores text, tolerates unrelated carousel mutation and rejects a changed protected source. The Harwness crate passed 15 tests, the actual synthetic TCP provider/native IR test passed (one request, strict ordered compiled patches and stale revision rejection), and 89 focused Android Kotlin/Robolectric tests passed with the exact new SDK. The reload flow catches preparation/native exceptions and handles `onRenderProcessGone` without closing the browser; the renderer crash test verifies tab retirement. No real account or paid model call or physical device acceptance is claimed.

The ordinary source adapter, typed renderer dialect, native SDK consumer and
actual WebView patching are separate boundaries. This does not claim that
Harwness is now a general browser engine or that all TUI/chat frontends consume
this live dialect. Normal chapter navigation, real model inference on the
owner's S26, and full-page continuity remain device acceptance gates.

## Visible local API translation

Choose an exact locally configured provider and model for Translation in the
shared model settings. Harwness is the default explicit page route; the selected
provider and model are shown in the page translation panel. Other account routes
are separate, opt-in choices in settings. Missing or unavailable assignments
show a blocking explanation, never an implicit fallback. The first native action confirms that the visible
public text may be captured. The second reviews the exact excerpt and
destination, then submits once through Harwness. The app preserves the original
source and uses its existing isolated-world foreground probing, ordered alias
mapping, guarded DOM application and undo. No network request is made just
by reading or preparing the excerpt. A changed route, credential, page,
viewport or cancelled permit is rejected; no automatic retry.

The shared Rust literal compiler and actual Harwness HTTP backend handle the
request and strict response parsing; Kotlin only adapts the native result to
the already captured text slots. Remote host/default/UIA and OAuth routes do
not silently fall back to this local route. Private-profile, URL, WebView and
public-content gates remain in force.

## Reader translation versus agent access

A passive isolated bridge can prepare on an eligible committed HTTPS document;
it does not read DOM text or authorize any transmission during navigation.
A separate, short-lived foreground reader lease permits only the explicitly
reviewed visible excerpt, once, through the Harwness-provider or ChatGPT plan
path. Legacy direct/offscreen and delegated agent routes remain denied on
Syosetu/Kakuyomu; they cannot borrow a foreground lease. No background crawl,
chapter fetch, persistent source/translation export, or agent authority is
created by the reader action. The existing provider and exact-text disclosure
remains mandatory. The UI also warns about relevant site rules; users must
only submit material they are permitted to translate. This does not claim
operator endorsement or that any particular site's terms grant permission.
See [Syosetu developer guidance](https://syosetu.com/helpcenter/helppage/helppageid/183/)
and [Kakuyomu terms](https://kakuyomu.jp/legal/tos).

## Target language

Choose only the desired output language. The searchable catalogue includes ISO
linguistic codes, platform-supported languages and explicit script/region
variants including `zh-Hans`, `zh-Hant`, and `pt-BR`. A choice is bound to the
exact BCP-47 tag in the request, consent, translation-memory scope, and native
review. The source is `und`: infer the language of each literal in the already
reviewed translation request, not in a separate detection request. Existing
German/English saved preferences remain readable. Changing a target revokes
prior review; the model cannot choose the destination or mutate markup.

The catalogue is not a claim that every provider/model can translate every
listed language with equal quality. The existing text-only WebView write
does not change global page direction or language. RTL presentation and
accessibility on a physical device remain separate verification tasks.

## Evidence and limits

- Beta 15: the isolated-world bootstrap now registers at document start and uses only the feature that actually covers isolated injection, message listener and reply proxy. It accepts an exact origin/main-frame/nonce handshake even when the native URL has not caught up yet. DOM commands/model access still require the exact committed document, current navigation revision, and reviewed foreground grant. The panel distinguishes missing WebView capability, an unconfirmed foreground page, a pending handshake and an unprepared document. A user may explicitly reopen an eligible HTTPS document with a new GET; no request is replayed automatically and no model call is made. A synthetic JS execution fixture proved the handshake does not walk the DOM at document start and rejects different URLs and subframes. Focused Kotlin tests: 53/53 for isolated-world, DOM, document lifecycle, foreground plan and approval. The actual S26 renderer handshake is not yet verified.
- OAuth: validate time claims at token verification, not before network exchange; compute response lifetime from actual receipt. Retain all signature, issuer, audience, client, scope and nonce requirements. Separate phase-only status after token response, envelope, signing keys and access token; never display or log tokens. 49/49 focused tests passed on the combined Beta 15 code, including an independently RSA-signed fixture with a not-before time after request start, expiry rejection and wrong-audience rejection. Actual sign-in verification on a device remains open.

- Beta 14: fixed the upper physical display safe-area boundary in immersive mode. Safe drawing insets are unioned with the actual display cutout (maximum per edge, not addition); fullscreen hides system bars but never drops the physical top inset. Three regression tests failed on the old behavior and all passed after the fix, alongside 25 foreground translation/approval tests (28 total). Physical S26 rendering remains to be checked.

- Beta 13: 37 focused tests passed (VisiblePagePlan 6, ArticleApproval 19, TranslationConsent 2, PageTermCheck 5, PageAllowance 5). Red test demonstrated the central grant validator accepted legacy capture on a protected origin; a second red test identified public numeric episode paths being mistaken for sensitive text. The green tests permit the exact foreground routes and ordinary numeric chapter IDs while rejecting delegated/offscreen routes, private/credential paths, cross-origin grants and opaque strings. The actual literal filter remains unchanged. No live website content was fetched or transmitted and no device/model inference result is claimed.

- Beta 12 targeted Browser suite: 57 tests passed including the mixed-script reducer fixture (Chinese Simplified/Traditional and Arabic with an embedded Latin name and number, target-switch rejection, exact ordered apply/undo); the full unit suite timed out, so full-suite success is not claimed. Native host red (missing automatic detection instruction) and green (real TCP synthetic Japanese/French literals, `und` → `es`, exact JSON and single-use review) verified. The clean ARM64 common SDK export at `a054392b9d76f2d5ad68950c41d0febf45bf1e0c` passed its manifest check. Native SHA-256 `6b91bd09d3e0461025bdea6dc6fe14d1aaf592f7e8f0edb41907aa7d496d8451`; UniFFI binding unchanged, ELF alignment 16 KiB.

- Beta 11 provider editor and page route design compiled against the same native
  ABI; 26 focused browser unit tests passed (ArticleApprovalTest 19,
  VisiblePagePlanTest 5, TranslationConsentTest 2). The native inference code
  is unchanged.

- Native host synthetic TCP test: two ordered literals, the exact selected
  model and destination-bound fixture key, provider usage, no second execution,
  rejection after role removal, cancellation or credential replacement.
- ARM64 Android native compile and binding generation succeeded; ELF exports
  for prepare/execute are present.
- Browser Kotlin compile plus 7 focused tests (VisiblePagePlanTest 5,
  TranslationConsentTest 2) against the new native ABI succeeded.
- Beta 10 (version code 20) ARM64 signed release APK assembled: 82,585,914
  bytes, SHA-256 `597a35992c20352ed6710d498798a34995d23e141eeeafb05a57acf26df2285c`.
  Android package and existing release certificate verified; every native
  library is stored at a 16 KiB boundary and has 16 KiB ELF LOAD alignment.

The model settings are local to the app's Android sandbox. They do not read
the Harw app's private credentials or grant remote UIA access. The native
fixture is not proof of on-device Keystore operation, real paid provider
account inference, physical WebView capture/application, authenticated remote
owner enrollment, or Tor/VPN transport. Those require separate verification.

### Integrated stabilization checkpoint (no new APK)

The common native SDK source is pinned to Harwness `1c70f915392ff0d184f37e5ca141953384076e24`. Reviewed document work shows the actual planned request count and bounded parallelism. Native task progress exposes pending/running/validated/retired and immutable original ordinal ranges; no per-node calls, invented progress percentages or additional source-site fetches. Phase-specific failure notices distinguish capture, preparation, reviewed authority, dispatch/result, validation and renderer application; cancellation does not retry.

A same-URL navigation receives a unique isolated world and message channel. Retiring one navigation immediately revokes local authority and defers native hook removal to the UI queue; it cannot unregister another navigation's channel. Renderer death clears local credential and search leases, pending callbacks and translation permits before best-effort detach/destroy. Native navigation commands suppress synchronous re-entry and report preparation failure without replaying reload.

Verification at the exact SDK pin: 168 focused Kotlin/Robolectric tests (24 suites, no failures/errors/skips), including reentrant reload, failed preparation without replay, repeated renderer loss and late navigation, and navigation-unique isolated channel. Four real headless Chromium synthetic suites pass, including the 87-slot inventory, line-broken prose, tolerated cosmetic changes, stale protected text rejection, exact patch and restore. Harwness native synthetic TCP proves two parallel model requests without reordering the final patch, not physical-device or live-account inference. No device crash reproduction or Android instrumentation acceptance yet. No application version change or release APK.

The browser stores only the catalog-backed output-language code in app-private
preferences, separate from account/provider configuration and from site data.
A fresh page or activity instance retains the output language; input stays
`und` and is detected by the model. Invalid or malformed saved values use
German, never become instructions; a catalog entry is a choice, not a
guarantee that a selected model supports that language at equal quality.
The tests cover Chinese script variants and Japanese, malformed storage,
profile import and separation from provider/model data.

Privacy and ABI stabilization: private tabs cannot access normal saved history,
favorites, memory, AI or credential routes. Site-data deletion binds the exact
validated host at confirmation. The bounded settings screen avoids the host
layout failure reproduced with the previous unbounded dialog (13 focused tests).
The shared native provider now probes the Android JNA/native ABI off the UI
thread and explicitly reports unavailable on JVM hosts without that ABI. It
never simulates inference or discards configured accounts. The first monolithic
host suite had six native-loader failures (388 tests); a subsequent monolithic
run timed out after 360 seconds. Fresh isolated processes passed 9 tests for ABI,
chrome and credential settings, 1 chat-panel test, and 8 entry tests. These
are targeted host regressions, not a complete integrated or on-device pass.

Integrated host regression partition: all 76 compiled test classes were run
in fresh serial JVM invocations (68 classes / 365 tests, 3 classes / 6 tests,
and 5 previously isolated classes / 18 tests; total 389 passed, zero failures).
The single monolithic process still has a documented timeout. All four real
synthetic Chromium fixtures passed; the flow and inventory fixtures now count
requests and assert zero additional origin requests during capture, check,
apply, undo and stale validation after the original page has loaded. The tests
use intercepted fictional origins, not real provider or physical-device access.
