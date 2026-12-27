# HarwBrowse 0.8 UI review gate

Source only. No APK approval. Base f09a289a16b3ff86a84890641752240170de48eb. Compare v10 design atlas (archived design reference) against the native branch. Site aae7585dfdf9057e45146d74650222368fc460a0. The two private S26 images of 0.7 establish the rejected baseline only. Never commit the images, reference data, screenshots with real URLs, credentials or SDK binaries.

| Frames | Source in android/app/src/main/java/dev/harwbrowse | Acceptance still required |
|---|---|---|
| 1 | BrowserHome, MainActivity, Favorites. Empty first run, 3-column bookmark tiles with local initials, session groups and opt-in repeats. | Inspect empty and populated grid, collapsed sections, spacing and group thumbnails. Local initials and group glyphs are fallbacks. |
| 2–4 | BottomChrome, BrowserIcons, MainActivity. One compact row, 48 dp slots, full editor, launcher, scroll and modal handling. | Verify host legibility, back, focus, motion, outside taps, safe insets and 64/120/142/226 dp pill allocations. Committed origin remains visible above external pages. No synthetic catalog or unauthorized memory route. |
| 5–8 | QuickTabProjection, QuickTabSwitcher, TabOverview. Creation-order domain groups, active child, favicon fallback, sleep with origin-only warning, pin, search, category and manual order. | Check 3 loaded siblings and one sleeping, +2, individual close and restore. Manager now groups by website or custom category and limits moves to the same group and pin tier. Verify the new TabOrderTest cases and inspect previews. Topic and work identities are not inferred. No external page screenshots. |
| 9 | BrowserSettingsScreen, SavedItems, Favorites, BrowserPolicy, WebData. Search, routes, confirmation, existing denial gates. | Verify cancel, storage readback and large fonts. Per-site controls, private isolation and verified credentials remain open. |
| 10–12 | Session, ChatWorkspace, ChatLayer, manifest. Shared chat, separate composer, confirm before single-message send, panel, bubble and eight hit regions. | Drag each edge/corner 24 dp and header, assert opposite edges stable, fade and no residual grips. Check keyboard, rotation, draft, background tab switch and collapse. No automatic attachment. Explicit page attachments still unavailable. |

## Evidence required before delivery

EntryTest and ChromeParityTest changed, unexecuted. Keep ResourceGateTest and security regressions. For each frame privately record source SHA, Android/WebView versions, density, font scale, insets and geometry. Compare side by side at 320, 390, 412 and 500 dp, short landscape and large S26 settings. Reject deviations above 2 dp at default scale except documented Android hit areas. Reject overlaps, clipping, double scroll, hidden controls or exposure of private data. No runtime or native capture exists for this revision yet. No release on source review alone.

Each compile or test needs its own coordinated exclusive slot with the shared persistent lock. Review source first. Then compile once with fresh 16 KiB staging, run tests separately, check all packaged ELF segments, ZIP offsets, DEX, licenses and signing. Record APK hash and size only after verification.

## Dependencies

- SDK 2990f91fcee9c2f6f68ed013c7a0bca3e73c9c28 local preview only. Archive cc066a2e12df913866846f7c18426ce4d3cfc1aea20cc7760e940f8c1cafce61, ELF 9e2c0a3a765c823fc9dd989556ff5b26abd4fcb777282b9f251f9a762e3d6e77, Kotlin 1d1483cdbe39d2fc0fcb381e416d0da8888f38ce4b735031aa34040cb5a162e1 inspected. Four AArch64 load segments aligned 0x4000. JNA and packaged app proof pending.
- Android 96c69988, compiler and host 36f1a6c7, RendererLab 26b78149. External browsing stays WebView. Manual selection and literal-only local fixture are separate. Progressive authorized external page transformation and production host execution remain gated.
- BrowserPolicy b0cbe6f8, Security 8b77c40b, Arti bfe2d51d. Retain SSL abort, HTTPS restriction, direct onion denial and JS controls. No DNS, Tor, VPN, PQ or general private browsing guarantee.
- Memory c8a601c3, Ready 05ab9aa9, private jobs bcc92342. No host authority, job execution or global lookup. Reader coverage needs authenticated membership, including gaps. Completion cannot advance reader disclosure.

Goal remains open until native UI, standalone browser, scoped translation, secure provider and storage, verified authorized host paths and artifact gates have evidence. No automatic inference or user-device installation.

## Private shell capture procedure

After explicit review and a separate locked test slot, set HARWBROWSE_CAPTURE_REVISION to the verified 40-character checkout SHA for the Gradle test invocation. Restrict that invocation to dev.harwbrowse.PrivateShellCaptureTest. The optional source set android/private-capture is excluded from normal tests and APKs. Use only a fresh isolated test profile. Results stay under the test working directory in build/private-v10/<revision>/<viewport>-<font scale>. A preexisting output directory fails closed. Do not commit screenshots or upload them publicly.

This captures synthetic Compose states through MainActivity with Robolectric native graphics. Record empty home, URL editor, quick tabs, rail, menu, preferences, full chat, floating chat and bubble. Inspect images before counting a frame. Blank renders, wrong dimensions and font scale mismatches are invalid. Compare separately with atlas frames at matching safe insets. This does not cover real Chromium, keyboard interaction, a physical S26 or live provider grants. ChatPanelEntryTest covers a 24 dp header move and all eight reversible drags with invariant opposite sides. Both harnesses await execution.

## Source response to the independent design review (archived reference)

Follow-up to 9bc4da95. Each row below is source only. No build, native capture, visual approval or device result.

| Frames | Revised implementation | Required proof |
|---|---|---|
| 1–3, 12 | MainActivity, BottomChrome, ChatLayer share the inset-safe overlay and measure dock occupancy. Web content retains its height. Idle bubble and launcher share the bottom band. Home remains expanded on Back. | Compare WebView bounds across hidden, idle and expanded. Check first touch, keyboard and enlarged text. |
| 4 | BottomChrome adds staged rise, bottom-first scroll, 16 dp clearance, visible denied memory route and explicit text-only label. | Check More on short landscape. Only the local fixture may apply reviewed literals in place. |
| 5–8 | QuickTabProjection keys expansion to host. QuickTabSwitcher identifies a collapsed active sibling. TabOverview uses the same privacy fallback and filters sleeping origins. Singleton chat entry in both views counts once and has its own close action. | Check active A, newer B and C, close C and verify A remains visible. No external page pixels captured. Favicon, initial or neutral glyph only. Topic and work identity, durable ordering and rich group previews remain open. |
| 9 | BrowserSettingsScreen and MainActivity add nested navigation, a functional frequent-destination toggle, permission, memory and protection status. | Check exact blocking text. No claim of per-site JS, verified Tor, VPN or private mode. |
| 10–12 | ChatWorkspace has a welcome state, status, integrated composer, groups and explicit settings. ChatLayer uses viewport dimensions, constrained geometry and preset accessibility actions. | Exercise EntryTest and ChatPanelEntryTest, including chat switch and draft continuity. Attachments remain blocked. Verify minimum size, IME and corner overlaps. |

ManualTranslation no longer accepts Session. Chat and translation have independent in-memory credentials. SelectionActivity creates a fresh translation state. Consent is bound to the current revision and consumed before asynchronous dispatch. TranslationConsentTest uses an in-process synthetic sender. No paid calls authorized. No custom endpoint, persistent credential or host execution implied.

## Extended frame coverage after 32e6742e

The opt-in PrivateShellCaptureTest now targets all twelve atlas states. It enters reserved book.invalid addresses through the dock under Robolectric and supplies a synthetic commit callback to a recording WebView shadow. This covers UI state only. Frames 2–4 still require separate real WebView and local-page evidence. The harness rejects uniform captures and records compact fallback separately from panel evidence. It exercises favorite creation, sleeping one of four tabs, selecting the oldest sibling, closing the newest with expansion retained, and opening the chat from settings navigation. No captures have run on this revision.

TabOverview supports separate session-only theme, work and custom labels. Labels are searched and grouped independently. No label is an authoritative work identifier, access grant or translation context. BrowserHome stacks up to three local tab identities in each group. Rich external page captures remain disabled. Persistent metadata and device parity are still open.

## Opt-in normal-profile tab arrangement

TabLayout.kt and SavedItems.kt add a distinct AndroidKeyStore-backed local vault for an explicit copy of 1–8 loaded HTTPS origins, pin tier, current ordering and user-entered category/topic/work labels. The prior origin-only vault remains independently accessible. The copy excludes URLs with paths, page titles, screenshots, chat, browser IDs, credentials, history, permissions and memory grants. Labels are free text and may themselves be sensitive. No automatic save or startup opening.

Source review only. TabLayoutTest covers duplicate hosts, exclusions, ordering and all-or-nothing validation. On a lab device, save under Settings → Tabs und Gruppierung, restart, preview without network, append the whole list to sleeping tabs, open exactly one and verify no grant transfer. Confirm malformed or inaccessible storage fails closed and a full sleeping list refuses partial import. Erase the device copy and key independently from the session, origin-only copy and drafts. No claim of hardware security or verified deletion without a device receipt. Opening an individual entry navigates only to its HTTPS origin. A manually rearranged live session is not overwritten by restoring another saved list.

## Private candidate follow-up

Source changes after acceptance of the 32e6742e structure. MainActivity keeps Hidden across pointer-down, with upward scroll or top recovery required for return. The QuickTabSwitcher marks the actual active child and labels the newest sibling independently. ChatLayer and ChatWorkspace offer the same Compact, Auto and Large presets through the panel conversation list and accessibility actions.

PrivateShellCaptureTest requests a local authored document in a recording WebView with network loads disabled. Checks include configured width, height and font scale, unchanged WebView location and dimensions under dock expansion, alignment of the bubble beside the launcher and above the dock, the oldest active sibling and the three visible size actions. A shadow may omit page pixels. Treat missing page imagery as outstanding Chromium evidence, never as a successful website comparison. No captures or tests executed for this source yet. Private candidate only.
