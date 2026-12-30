# Android delivery plan and verification ledger

1. Freeze HTRL/1 on authored fixtures. Red/green in Chromium for classification,
privacy exclusions, identical strings, inline links, malformed responses,
mutation, tab and epoch changes, literal output, focus and exact restore.
2. Compose shell with independent live WebViews, bounded tabs, manual HTTPS,
back, forward, refresh, original and German. Dedicated demo cannot navigate
off-device. Ruling: separate demo surface per tab type because external script
is untrusted. Costs a separate blank tab for live browsing. Palette from local
Sora preview, verify against pinned Ready and Harw before visual acceptance.
3. Build from android with JDK 17, SDK 35 and Gradle 8.9 using
`gradle :app:assembleDebug :app:testDebugUnitTest`. Run
`python tests/routes.py` with Playwright and system Chromium. No wrapper yet.
On emulator add WebView instrumentation for repeated switch, history, blocked
schemes, redirects, process death, background, keyboard, scrolling, focus,
TalkBack, rotation, dark/light and tablet widths. Capture screenshots and
check contrast, crash recovery and browser address accuracy before distribution.
4. Add opt-in bookmarks/history, separate private storage, settings, language,
progress/stop, glossary and forget controls after lifecycle tests. Persist approved
receipts outside cache via Rust/UniFFI. Never persist private pages. Verify offline,
quota, interrupted operations and scoped deletion with fake clients.
5. Before any external extraction require per-source permission and isolated
execution, verified origin plus navigation callbacks, SPA and frame tests,
sensitive-page denial, bounded capture and consent. No production source
adapters. Test adversarial pages separately before enabling anything. Gate
provider on agreed contracts, synthetic mock acceptance, dependency/license
audit and separate authorization. No automatic replay, crawling or fallback.
6. Pin wrapper and dependency verification, run Android and Rust test matrix,
inspect manifest, signing and SBOM. Physical acceptance and release need separate
authorization. Current scope ends at steps 1–2 and available build checks.

## Bottom browser controls and tab lifecycle amendment

The current draft starts with one reserved 48 dp reveal target below the page.
Expanded controls, address and tab selection are bottom anchored. Opening Tabs
shows compact left cards over the viewport, current live tabs first. Use actual
titles only in volatile state. This slice uses generic thumbnails on external
pages and a volatile cropped header on the known demo only. Never infer privacy
from a URL. No external screenshots, tab database or persistent visit records yet.

Next Android milestones in order:

1. Compose state reducer Hidden / Controls / Tabs / Editing, back closes overlays
before page history. Test portrait, split-screen, IME, TalkBack, 200% font and
RTL. Keep 48 dp targets and safe insets, wrap actions or scroll within rows.
Verify last line visible while collapsed. Tab keys preserve selection on reorder.
2. Model Live(TabId, WebView, epoch) separately from Saved(TabId, permitted
HTTPS locator, safe title, group, rank, pinned, visits, lastOpened) and
Preview(tabId, epoch, capturePolicy, bitmap?). UI shows loaded cards on left
above grouped saved and unloaded rows. Mark unloaded explicitly. Opening the
drawer or restoring a process reads metadata only. Only explicit Open creates
a WebView and requests the URL. Never replay POST, credentials, translation,
permission grants or pending requests. No restoration of arbitrary state bundles.
3. Hard limit eight live views, adapt downward under memory pressure. Prompt
before discarding changed or uncertain forms. Eviction revokes generation and
releases view after detachment. Cap previews at eight 240x144 ARGB images
(1,105,920 bytes), RAM LRU, purge on navigation/background, no disk by default.
Deny private/incognito, login, form, sensitive or unknown captures and history.
Use isolated ephemeral browser data before offering incognito. Normal browsing
may use WebView cookies. Verify deletion and zero private traces after restart.
4. App-private transactional metadata after opt-in. User pins and manual rank
win over recency/frequency. Show sort toggles, editable names, drag reorder,
manual groups and undo. Optional suggested groups by canonical HTTPS origin
or registrable domain via pinned public suffix data, plus local user topic tags.
Preview and confirm every regroup. No silent moves or model classification.
GroupId never enters ReadKey, grants or work identity. Two novels in one
group must remain distinct. Test IDN, public suffixes, ties, pin persistence,
manual overrides and zero network on drawer open or lazy restore.

## Two-app UIA handoff proposal

The bottom UIA button opens an independent offline mock dialog. No account,
network, storage, page binding or command dispatch. Closing discards the chat.
Browser remains usable without Harw. Apps retain distinct UIDs and stores.

Future negotiated v1 OpenChat / OfferContext / ReturnSuggestion / Cancel.
Local or server UIA selected by user. Prefer explicit verified Harw activity
for opening chat, no payload/secrets in links. Harw alone holds its authorized
Onion session. Optional bound IPC requires user enablement, verified package
and signing identity on both sides, caller UID checks and explicit version
negotiation. Unsupported, missing or revoked sessions fail closed, no fallback.
Harw may return inert text proposals through the calling activity result.
Reject unsolicited deep links, replay, unknown actions and stale recipients.

Each transfer needs a fresh preview and approval for exact visible selection,
recipient, local versus server, purpose and expiry. Bind one-use request ID to
both app identities, session, profile, active document fence and policy epoch.
Recheck before send and return. Revoke on tab, origin, account or consent
change. Deny private pages. No browsing authority, tab lists, history, cookies,
credentials or implicit context. Memory export requires separate approved
ReadKey, cutoff, dependency revisions and minimized hints. No automatic apply
or durable memory write. Test offline standalone, wrong signer, replay,
scope switch, cancellation, stale reply and zero disclosure on opening chat.
Review with integration owner for transport and Memory owner for export policy.
