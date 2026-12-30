# HarwBrowse stabilization backlog — integrated release gate

Status: 27 December 2026. **No APK after an isolated fix.** The next release candidate must be based on a coherent, verified integrated source tree. Source increments may be committed independently, without a new version bump, signing or distribution. Targeted green checks are not a release acceptance decision.

## Evidence boundary

* Beta 16: physical feedback showed a missing isolated WebView channel/no eligible text and a system WebView crash dialog. Subsequent synthetic checks do not prove the crash gone.
* Beta 17: on a physical phone, the Harwness provider translated two visible hero text slots. Navigation, controls and article/list content remained untranslated. The source was viewport/excerpt scoped. A separate account-provider screen showed account model discovery but the common function chooser did not contain those models.
* Beta 18: source added loaded-document capture but split fixed-size batches, exposing a misleading maximum of 32 model calls. A recording explicitly identifying the installed version as 0.1-beta.18 reproduced source-grant cancellation three times on loaded pages, with normal browser history disabled and empty after restart. A separate earlier recording showed a reload-related WebView failure; the exact installed version in that recording was not established.
* Beta 19: source `467c06d032f50aabf3556830c9a9e966e36f3d61`, native Harwness pin `29e6b9a5cba793c2c56b9f128783fa0416d19267`. 18 pure-IR checks, 3 serialized synthetic TCP checks (80 text slots in one model request), a real headless Chromium synthetic 87-slot inventory/apply/undo, 108 focused Android tests, signed ARM64 package. **No Beta 19 physical-device acceptance established.**
* Post-Beta 19: shared address dock and unified menu at `55db5ef3a4af16cf712bbb4201603d6ad017f545`, 33 focused Android tests passed after restoring the accessibility contract for the relocated search preferences. No APK/device proof for this increment.

No recordings, private account identifiers, credentials, private URLs or source page content belong in this public ledger.

## Dependency-ordered work

| ID | Priority / dependency | User journey / defect | Current evidence and necessary work | Acceptance test |
|---|---|---|---|---|
| B01 | P0, foundation | Loaded WebView, stable source authority; translation cancels when a page changes or viewport shifts | Beta 19 inventory is independent of viewport but a changing admitted literal can still revoke the entire grant. Trace each transition and reason (capture, consent, bind, dispatch, fresh read, validate, apply, restore). Distinguish genuine text/location/identity changes from unrelated animation, ads, layout-only changes and offscreen geometry. Never weaken the binding for a changed target. | Synthetic document with nested nav, long article, unrelated rotating banner, inserted list, stable source moved by layout; one pass applies the complete eligible stable scope; changes to actual admitted text, navigation, origin, model role, or source identity refuse stale apply. |
| B02 | P0, B01 | User presses Translate once on a normal webpage and stays on it | Keep WebView as renderer, semantic typed IR snapshot, compact model payload, native exact budget planner, typed response/patch only. No webpage fetch/crawler or unrestricted agent tool calls. No fixed 16-slot split. Count model calls from actual plan, distinguish estimated token budget from measured usage. Explicit coverage omissions and no silent partial success. | Instrument synthetic TCP model and source server independently: zero extra source requests for translation, one provider request for an ordinary page, model-budget-only split for larger page, no automatic retries; all eligible literals patched atomically and original restored, links/control behavior untouched. |
| B03 | P0, B01/B02 | Same provider/model selection for Chat, Translation, Terminology, Continuity and Verification | Local shared native roles work for translation/chat. External owner/account catalog and model assignments need real integration, not a second selector or fictitious model list. Exact opaque owner and model reference, permission/expiry/revision recheck at execution. Official eligible account/Responses route only; no fallback to direct API or ambient ChatGPT conversations. | Local and approved external account source catalogue, five independently persisted roles, revoke/reconnect/expiry invalidates stale grants, no network on mismatch, direct provider and owner route tests. Real external sign-in and translation remain separate acceptance steps. |
| B04 | P0, B01/B02 | WebView navigation, reload, process loss | Renderer retirement was hardened; actual phone crash origin not proven. Audit reload same URL, reload during preparation/execution, back/forward, tab switch, process death, activity recreation, credential lease and callbacks. Do not prescribe uninstalling WebView security updates. | Real WebView lifecycle instrumentation, fault-injected renderer loss, repeated same-URL reload, stale callback rejected, no crash loop or duplicate navigation, exact tab and private boundaries retained. |
| B05 | P1, data foundation | Browser history survives restart; favorites and chat history behave visibly | Existing browser origin history defaults off and is session-only/manual storage. Implement explicit normal-profile persistent recording toggle, encrypted bounded origin history with visit count/time, safe restore, pause, independent removal/clear. Keep existing no-path/query/token privacy contract; private profiles never record. Existing encrypted favorites/chat included in Beta 19, device verification outstanding. | Restart after visits, recording toggle survives, disable stops recording without discarding history, deletion cannot be resurrected by asynchronous load or legacy store, corrupt/unreadable state not overwritten, favorite star changes immediately on successful persistence, selected chat restores only completed messages. |
| B06 | P1, B03 | Password autofill and passkeys (system selection including compatible providers) | Explicit origin-scoped WebView credential grants exist. Actual Proton Pass/Google provider eligibility, browser app identity, platform support not verified. Do not bypass Android/provider eligibility checks. | Android instrumentation with chosen compatible provider, correct origin, explicit grant/revoke, no credential data in translation IR, browser does not claim support where provider denies. |
| B07 | P1, B04/B05 | Address dock, tab overview, fullscreen and camera cutout | Shared native address shell source committed. One row, separate equal-height count, settings/menu gap, paired navigation in menu; no forced actual focus. Prior cutout and reload icon fixes need integrated verification. | Layout and semantics tests in normal/editing states, narrow/wide and landscape, safe cutout/insets, IME focus dismissal, no duplicate toolbar, tabs/manage/favorites/history/refresh/privacy/search all discoverable and functioning. Compare against agreed layout on device. |
| B08 | P1, B02/B03 | Translation settings understandable: auto source detection, output-only language choice, accurate provider status | Ensure provider catalog and role assignments are shared; do not claim language/provider availability unsupported by the actual model. Distinct from assistant/crawler access; normal, user-triggered loaded-page translation has a bounded grant. | Role assignment persists, target language chosen independently, source not forced, route errors distinguish missing connection, expired owner, invalid source, provider error and actual stale document. |
| B09 | P1, B05/B07 | Native history/favorites/session UI and privacy controls not cluttered | Deduplicate settings, clear site data and privacy state scope; explicit private-profile boundary. Preserve requested modern spacing, colors and full-screen behavior. | Integrated navigation journeys, no dead buttons, no inaccessible control, private data excluded from history/search/AI lanes, actions clearly confirmed and errors actionable. |

## Release decision

1. Confirm all P0 source paths are wired; no disabled or cosmetic model selector represented as working. Complete P1 journeys and identify any genuine unsupported platform capability honestly.
2. Run targeted regressions while working; only one test/build/compile invocation per environment, owned by the root build agent. Do not follow live logs. No repeated signing or version increments.
3. At an exact integrated source and native SDK pin: run native unit/integration, Chromium synthetic fixtures, Android unit/Robolectric and actual WebView instrumentation if available. Verify the whole user journey across components rather than adding unrelated green counts.
4. Only then create **one** coherent signed install-ready candidate with verified provenance and signer. Report unverified physical/provider cases separately; do not claim acceptance from host/synthetic tests.
5. Collect actual device acceptance on the exact candidate (translation on a loaded authorized page, dynamic content, reload/back, settings, persistent histories, provider choice, credentials). Never ask for repetitive installs merely to diagnose a small local patch.


### Address-shell verification

The shared normal/editing contour now keeps only the address, site/settings
button and menu; the tab count is a separate equal-height control. Back and
forward live in the menu's first row. Creating a new tab remains reachable
from the menu and the tab switcher; it no longer competes for address width.
The normal mode is visually highlighted without opening the keyboard, and
the input receives actual focus only on editing. No release version changed.

25 focused Kotlin/Robolectric tests (five suites) passed at the exact shared
SDK pin, including the normal/editing geometry on 320/390/412/500 dp and
800x360 dp, same-row alignment and gaps, credential settings journey, IME
submission refusal, actual menu-to-new-tab navigation, tab count and overview,
and three cutout-inset union regressions. Real S26 density/IME/camera-cutout
acceptance remains unverified.

### Private profile and data controls

Private settings and menus no longer offer normal-profile history, favorites,
AI, credential or saved-layout routes. The same guard also applies to direct
settings navigation. A typed local tab search is scoped to the currently
active profile; the unfiltered switcher is an explicit user-controlled way
to switch between profiles. Private mode does not display normal dormant
tabs or the normal chat; a retired or missing private data scope cannot
fall back to the normal profile. Global history/favorite deletion is guarded
against a stale private-profile transition.

Cookie and site-storage settings are now a bounded full settings screen.
The confirmation screen carries only the frozen deletion request; cancel
preserves the host input and prior scroll position. A too-long replacement
clears the previously armed host instead of acting on stale data. The old
unbounded dialog reproduced a host Robolectric layout/heap failure; this
change is not a claim about a physical Android crash. The actual searchable
settings -> data controls -> invalid/replaced host -> exact confirmation ->
cancel -> close path passes on the host. Thirteen focused tests (four suites)
including profile policy, data clearing, this UI journey and protected WebView
navigation on IME submission passed with the same SDK pin. No new APK.

### Beta 20 device-qualification candidate

The owner requested an installable integrated candidate on 28 December so
physical qualification can proceed. It is based on Browser 61b9a37, with
389 host tests across 76 classes and four real Chromium synthetic fixtures
(including zero new source-origin requests during translation or undo). The
common mobile SDK remains pinned to Harwness 1c70f915 and includes bounded
parallel document batches and progress. Direct/local provider and DOM paths
can be exercised on a device with a configured, authorized model.

The independent Harwness server worker was advanced in c106de42 (19/19 Rust
worker tests, actual localhost provider through encrypted result readback).
It is not bundled as a server into this APK; real remote Gateway owner
registration and deployment, physical S26 WebView behavior, sign-in and
actual provider inference remain separate acceptance checks. No feature or
route may be represented as working merely because this APK is signed.

### Beta 20 physical feedback and integrated correction

The owner reproduced a reload crash and missing session recovery on her S26.
No Android crash trace has been supplied; the actual native cause is unproven.
Explicit reload now revokes and retires the old document and schedules native
hook removal before queuing the next document-start channel and one native
reload. Stale or abandoned queued actions cannot reload another document.
A dead renderer is retired locally immediately; if hosted by Compose, final
removal/destruction runs after its AndroidView onRelease callback instead of
while that view is still owned by the UI. Local Browser-Diagnose provides
Android process exit reason/status/timestamp and WebView version plus normal
manual reload/renderer event metadata, never URLs, traces or private content.

The address dock again has a leading plus (visible but disabled on a blank
tab), inset address text, site/settings and an inner compact menu. The tab
count is still direct; the outside trailing button opens a separate vertical
stack of circular shortcuts. Back/forward stay together in the inner menu.
The two menus do not share an open state, and private actions remain scoped.

Active normal sessions now use a separate encrypted bounded recovery vault,
not the manually approved layout copy. Retain safe HTTPS chapter paths and
selected tab/ordering, labels, pins and script choice; query, fragment,
suspicious login/credential paths, POST data, DOM, WebView bundles and
private/demo tabs are not stored. Only the selected tab can reopen with a
fresh allowed GET; others remain lazy placeholders until selected. A verified
initial read is required before writes. The normal history writer serializes
checkpoint writes and the reload action checkpoints tabs and history before
entering WebView. New empty history vaults start with recording enabled;
previous recording choices are preserved and visible. Existing disabled
recording is not silently overridden. Real Android Keystore/process-crash
acceptance remains to be verified on device.

Beta 21 candidate: 25 focused recovery/reload/privacy/diagnostics/history
checks and 17 isolated Chrome/entry/chat panel tests passed; the four real
Chromium synthetic fixtures passed again, including zero new origin requests
during capture/apply/undo. The Android exit diagnostic is for subsequent
device testing; no physical crash cause or repair is claimed.

### Beta 22 integrated device-qualification candidate

The Beta 21 physical screenshots distinguished a missing isolated document
channel from a rejected model dispatch/response. No on-device crash trace
or live provider response was supplied; the physical cause remains open.
The new build uses one persistent isolated execution world per WebView and
navigation-specific message signals and hashed entrypoints. Successful
handshake no longer removes a live native script hook; cleanup is confined
to retirement. Both exact navigation and authority checks still apply.
The rectangular menu keeps its width, docks to the right, and only the
outer quick-action button receives the accent background.

Harwness common SDK source is exactly
`1d5c6d28ad194082d03ce23bff94b4afabae3493` (clean checkout), native ARM64
SHA-256 `7a141fd2ced76df34a243ca479b6aa21f1a4d4b2b93c7caab08af1014b88603e`.
The SDK export verified all nine input hashes; generated Kotlin ABI and
shared Kotlin source hashes are unchanged. Rust distinguishes fixed
admission, response completion, tool replies, missing usage, output cap,
missing or oversized document response, invalid JSON, count and literals.
No validation was weakened; no retry or extra origin fetch was added.
Browser diagnostics persist only the approved fault category and timestamp,
not arbitrary provider errors, page text or credentials.

The exact integrated pin passed 48 core Android host tests and 19 isolated
Chrome/entry/chat panel tests, with zero failures. Five real synthetic
Chromium fixtures passed, including overlapping generation registration,
page-world non-exposure, exact apply/undo and zero new origin requests.
Harwness additionally passed seven focused native local/external provider
tests and 779 protocol library tests. Physical S26 WebView, configured
account inference, recovery after real process termination and deployed
Gateway enrollment are still independent acceptance gates. A signed APK
is an installable device test candidate, not proof of those gates.
