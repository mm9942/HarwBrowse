# Active goal · installable, verified HarwBrowse

**Standalone test package only. Full-version acceptance remains open.** The 0.7 standalone APK was assembled before the ARM64 binding and v10 edits. It must not be described as built from unmodified 4ca9c2d6. To inspect the corresponding source subset, apply [standalone-0.7.patch](standalone-0.7.patch) to a fresh checkout of 4ca9c2d6fce99e4dcb6ea2492733616ddb03b84d and omit harwInputs. The patch is a reconstruction of the changes between the first build and source checkpoint, checked with git apply --check. No binary reproducibility assertion.

## Post-0.7 source changes pending the exclusive build slot

The following changes are not in the standalone download. The native tab overview adds per-session pins, category labels, frequency and recent selection sort, explicit order and individual close. A manual rank overrides pin and sort until explicitly cleared. Search matches title, displayed origin and category. Quick grouping uses the hostname for display only, preserving the complete security origin on each card. Neither selection counts nor user labels enter saved origin lists, chat or model requests. Full-screen translation and chat remove the underlying WebView from the active composition. Chat and translation callbacks recheck live eligibility before submission. Source review only. TabOrderTest and EntryTest.sessionTabManager await execution. No new APK claim.

The historical standalone patch applies only at the documented 4ca9c2d6 checkpoint. The shared build slot is free from this team's side. No compiler or test may start without an explicit slot grant and the persistent lock.

## Package receipt

- HarwBrowse-0.7-standalone-debug.apk · 23031526 bytes · SHA-256 `d100cbe2fdac3dd7b2a3b545871a0f3fa1a3d9cfccaf88e7c4ad2b3130663f93` · private test artifact.
- apksigner verified one APK v2 signer. aapt returned dev.harwbrowse code 7, 0.7-integration, target build SDK 35. DEX scan found SelectionActivity, WebData, SavedItems and WebStorageCompat. It confirmed absence of the Harw LocalPreview binding. Packaged Chromium fixture test passed. No installation, device interaction, login, paid inference or host claim.
- First Gradle invocation completed assembleDebug, then timed out before test completion. Prior successes (30 tests on 0.6) do not count for this build. All 0.7 JVM/Robolectric cases below describe test intent until a passing report exists.
- The source checkpoint with ARM64 integration and v10 PiP is newer than the standalone artifact. Two different ARM64 approaches, generated Kotlin and SDK-precompiled binding JAR, reached compileDebugKotlin and timed out after 1200 seconds each on the shared machine. No completed ABI APK or device execution. No identical compile rerun. Next allocate a contention-free Android build slot, run the changed ARM64 graph, require new reports and tests/arm64_package.py, then verify on an authorized ARM64 Android lab device.
- SDK team bundle arm64-local-preview.zip SHA-256 `fde10faf8a5c8929a744d775972d272297c310bc61bf58cbe7b4775994114bcc` independently verified. Both generated Kotlin and ELF matched the Gradle input hashes. Host production remains unsupported.

# HarwBrowse 0.7 · private ARM64 integration

Base b668d9cdb362244ef377c2de2bdad5cb1dc45ac9. Historical milestones below remain scoped to their respective versions.

## Additional host check and resource handoff

The isolated Linux x86_64 JVM check in tests/PreviewSmoke.kt completed with exit 0 using the SDK-generated Kotlin JAR, JNA 5.17.0 desktop JAR, SDK 35 android.jar stubs, coroutines 1.7.3 and the Linux libharw_app_adapter_ffi.so. It exercised the actual optional BrowserPreview adapter, denied unapproved open, checked pending, rejected changed text, verified review and observation, cancellation and close. This does not verify the ARM64 APK or Android runtime.

The earlier unguarded commands are finished. Future builds and tests on the shared environment each require Alice's explicit slot and the same persistent exclusive lock. Preserve caches. The next requested slot is a single ARM64 assembleDebug, with no test task in that invocation. The recipe below separates the historical local task graph by slot.

## Source and proof boundaries

|Owner and pinned input|Android implementation and verification|Outstanding acceptance|
|---|---|---|
|Android 96c699883763f9724f1e17ab9bc9455f03365090 and design v9 156775beddc057e5df6aba11832893f621f9a772|Home → encrypted tab start addresses. Preview lists up to eight committed HTTPS origins including duplicates. Manual tap opens one new tab with current policy. No load on startup or preview. Unit tests reject paths, queries and direct onion.|Not a full session restore. Reopening is ordinary network navigation, existing cookies may be sent. No WebView state, title, path or form data in this vault. Test process death, accessibility and tab limit on device.|
|Design Site appgprj_6b3004932da48191aad2a36bbdf151c6 v10|Retained eight hit regions and header dragging with a rounded muted outline and a transient pink indicator on the active resize region. Chat → Entwurf saves one explicit draft in normal profile. Separate encrypted copy, manual read into preview, new conversation only. No automatic send, history, model or key copy.|Verify the v10 highlight on hardware, including cancellation and window changes. Verify Keystore, tap targets, keyboard and rotation. Typed draft may contain sensitive text. Deleting a conversation does not erase a separately saved draft.|
|BrowserPolicy b0cbe6f8a4b4a13102c83e95a76d8a23c9ba06f5|Settings → Cookies und Website-Daten. CookieManager.setAcceptCookie and acceptCookie, hasCookies only, independent cookie removal callback. Third-party blocked per WebView. AndroidX WebKit 1.13.0 DELETE_BROWSING_DATA gate before combined deletion. Explicit confirmation and completion state. No getOrigins inference or cookie values.|Not exact-origin deletion. Concurrent writes possible. Combined callback covers network cache, cookies and JS-readable storage, no independent verification of non-cookie stores. Device proof pending.|
|Compiler 1cbdca44ccce4a15a9d0f12070e652ab028fb672 and Security 8b77c40bb020929a6023e3e516df3e6b95e302d9|Android PROCESS_TEXT input only. Separate activity, bounded plain text, no browser or chat permissions, explicit preview, user-supplied model and temporary key, consent, fixed OpenAI destination, no result returned. No injection or automatic extraction. In-app manual text entry remains available.|Caller and source unverified. Only use where rights and site rules allow. Device menu availability, keyboard, lifecycle, external inference and live in-page apply unverified.|
|Memory/Jobs bcc9234222fc425a9b508846c005aee396892fae and Ready handoff 05ab9aa91b87b148a1ea7c8d024afbfd5e1aaae3|Target piece 4, confirmed sets empty, {1}, {1,3}. Exact membership checked independently of job completion through 3. No scalar conversion or universal recall.|No authenticated reader registry, durable job, real background processing or automatic chapter access.|
|Harw SDK 2990f91fcee9c2f6f68ed013c7a0bca3e73c9c28 harw-app-adapter/ANDROID.md|Compared Git blobs of core lib, translation, private_job, ffi/src/lib.rs, ffi/Cargo.toml, Cargo.lock and uniffi.toml. Local preview only. At first explicit check verify packaged ARM64 hashes before UniFFI. Reviewed fixed literal only, revoke and close.|No Android runtime success asserted. Host authority, Binder, registration, translation, pairing, persistence and provider proof still absent. The optional Linux structural bridge remains at 36b4eb31.|
|Arti bfe2d51d670bcfbcf823213440af811089e1af6a|No new network authority. Direct onion guards retained. No background crawl or automatic inference.|Tor, VPN, private profiles, DNS protection, passkeys and agent tools remain unavailable.|

References: [CookieManager](https://developer.android.com/reference/android/webkit/CookieManager), [WebStorageCompat](https://developer.android.com/reference/androidx/webkit/WebStorageCompat), [PROCESS_TEXT](https://developer.android.com/reference/android/content/Intent#ACTION_PROCESS_TEXT).

## Reproduce

Use the exact matched artifacts from the SDK pin. Set HARW_SDK to the directory containing deps and harw-app-adapter, HARW_INPUTS to a fresh absolute path. From android:

    sh stage-arm64.sh
    # Separate slots required on the shared environment, one command per authorization.
    LOCK=/workspace/scratch/8bfe06eac54e/harw-build-exclusive.lock
    flock -n -x "$LOCK" gradle --offline -PharwInputs="$HARW_INPUTS" -Pkotlin.compiler.execution.strategy=in-process --no-daemon --max-workers=1 :app:assembleDebug
    flock -n -x "$LOCK" gradle --offline -PharwInputs="$HARW_INPUTS" -Pkotlin.compiler.execution.strategy=in-process --no-daemon --max-workers=1 :app:testDebugUnitTest
    flock -n -x "$LOCK" python tests/arm64_package.py
    CHROMIUM=/path/to/chromium flock -n -x "$LOCK" python tests/apk_routes.py
    flock -n -x "$LOCK" apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk

Gradle 8.9, SDK 35, Build Tools 34.0.0 and 0.4 baseline dependencies plus AndroidX WebKit 1.13.0, pinned JNA 5.17.0 AAR under Apache-2.0 with JNA and Apache license texts, generated UniFFI Kotlin with the matching SDK team precompiled sdk-kotlin.jar (e8055a2de282a8d7fc22faca3fdd83e5c476673a9c6af2815df6fe22b22f93a2) and arm64-v8a libharw_app_adapter_ffi.so. Debug binary hashes may vary after rebuilding the SDK. Review new provenance before replacing pins. Omitting harwInputs selects a separate source fallback without native preview.

# Android 0.6 integration checkpoint

Based on 31ad0744542369f1ec1b40cb56dd17bcf4f3071d. Private debug only. Earlier sections record earlier builds and are superseded below where behavior changed.

## Delivery evidence

HarwBrowse-0.6-integration-debug.apk · 22785124 bytes · SHA-256 `cf74686282a5b655bc0c50f77bc2082844d2ac9a36707a23199712f573d3fdc7`. Private test artifact. One verified APK v2 signer. Same isolated SDK 35 / Build Tools 34.0.0 and Gradle recipe below. 30 JVM/Robolectric tests with zero failures, errors or skips. Packaged Chromium fixture pass with /tmp/chromium. Two Linux Rust tests passed and non-test rlib compiled. No Android emulator package or /dev/kvm available. No real device, API request, external text, server, or installation used.

## Native entry points and remaining work

- Browser → Einstellungen → JavaScript für neue Tabs. The persisted option configures WebSettings before first load on startup and new tabs. Existing tabs keep their own settings. Demo creation is disabled with scripts off. Injection and evaluation have separate guards. Robolectric checks the disabled entry after recreation. Actual execution, service workers, per-origin policy and browser-wide isolation still require device evidence. The option itself is ordinary app preferences, not secret data.
- Browser → Einstellungen → Verlauf. Recording starts off each activity. Only confirmed main-frame HTTPS origins enter a deduplicated 256-entry session list. Home permits explicit merge from device, snapshot replacement, independent deletion and session clearing. No automatic history persistence, path, query or page title capture. These controls do not erase Chromium cookies or caches.
- Browser → + Demo → select Titel, Absatz or Fußnote. Edit the approved EN→DE literals, confirm and apply. Reopen Browser → Original to restore. Only the bundled authored fixture is eligible. No provider, API charge or book acquisition. Native selection is bound to the fixture version, tab and epoch. The page rechecks source runs, protected emphasis and live node bindings before text writes. The packaged fixture test covers mismatched tab and epoch, menu exclusion, malformed literals, mutation, exact restoration and untouched form values. This is local human editing with preset translations. No live site processing or inference is claimed.
- Each group has its own optional device copy. AndroidKeyStore AES-GCM alias, file and authenticated context are separate for favorites, history and each versioned example group. No plaintext fallback. Delete attempts file and key independently. Device key loss, crash recovery, deletion, UI gestures and lifecycle still need real Android tests. No general durable novel memory, credential store or profile isolation is asserted.
- Host boundary [36b4eb31](https://github.com/mm9942/Harwness/blob/36b4eb31b8104a763b8a7a1ba20c1f9d9de89552/harw-app-adapter/host/README.md). Core lib, private_job, translation and FFI sources compared equal to 1416faa8. The pinned optional Rust bridge compiles synthetic submit only under cfg(test). Production explicitly returns Unsupported. No host crate exported, no authority based on app flags. The host must authenticate caller/grant handles and implement Translate. Kotlin bindings still require compatible JNA Cleaner and an Android ABI. Next prove Android storage lifecycle and real host channel independently. Tor, VPN, passkeys, automatic website processing and persistent Jobs remain blocked.

# Android 0.5 integration checkpoint

Private debug build, based on 861449db781798015282c1d80aa37d28b821363d. No device, live API, personal text, real site processing, Harw peer or Tor experiment. No installation. Earlier 0.4 ledger follows for provenance.

## Verified artifact

HarwBrowse-0.5-integration-debug.apk · 22735428 bytes · SHA-256 `1d1482638020d41a34e80575307ac119d5415db2663994aacffa1aeef971bb82`. One APK v2 debug signer verified. 26 JVM/Robolectric tests passed, zero failures, errors or skips. Packaged fixture Chromium checks passed with /tmp/chromium. Same Gradle and SDK versions and commands below. Private test artifact.

|Component|Evidence|Open gate|
|---|---|---|
|ChatLayer + Session|Robolectric enters full chat, changes conversations, opens panel, collapses, restores and returns to website with unchanged draft. Geometry unit tests cover 8 handles and header drag bounds.|Device gesture hit areas, IME/focus, activity recreation, scroll, rotation and saved geometry unverified. Edge grips are 16–20 dp. Geometry resets with constraints. No durable chat or context attachment.|
|Favorites|Home → explicit load, replace or delete a snapshot of exact HTTPS origins. AndroidKeyStore AES-256-GCM, no-backup AtomicFile, read-back check, no plaintext fallback. Unit tests reject URL paths, userinfo, queries, HTTP and onion.|Device key loss, corruption, interruption and deletion tests pending. Only favorites. Session and device copies are separate. WebView storage unaffected.|
|ManualTranslation|Browser → Text übersetzen. Separate model ID, German default or English, volatile OpenAI key configured under UIA → API. One explicit direct request per consent. Stub checks input and instructions, no chat context. No automatic retry.|Manual text only. Endpoint receives plaintext. No page selection, credential filtering, live paid call, custom endpoint or companion. Do not send secrets. Existing fixture translation remains offline.|
|PrivateJob.kt|Local admission subset and test-only synthetic host. No scheduler. J1 structural identity and epoch, J2 split disclosure and eight-candidate cap, J3 reservation/retry/unknown status, J4 ordered synthetic roles and receipt reuse, J5 expiry/key ID separation, J6 source/host denial.|Partial checks only. No encrypted checkpoint or intent, key destruction, multi-volume authority proof, durable operation reconciliation, real concurrency quotas, out-of-order recovery or background execution. Kotlin records are internal test projections, never SDK wire objects.|
|Rust bridge|Pinned SDK private_job types, check_stage, committed_piece, submit_reviewed and StageResult.validate. Synthetic test checks missing host, wrong source class, stale epoch, split UTF-8 and selected group through real trait.|Trusted source owner must authenticate hashes, rights, exact order, grants and live evidence. No job authority, Android ABI, persistent job host or real transport.|
|Optional BrowserPreview|Source-only adapter for openLocalPreview and LocalPreview start/observe/review/cancel/revoke. FFI source unchanged from cb7ee493 to 1416faa8.|Excluded from Android source sets. No matching generated Kotlin, JNA or ABI test. No job dispatch via this preview.|

## Pinned agreements and reproducibility

- Ready 05ab9aa91b87b148a1ea7c8d024afbfd5e1aaae3 docs/coordination/ready-translation-handoff.md. Reader owns extraction and rendering. Never infer reading progress from job completion.
- Private Translation Job V1 bcc9234222fc425a9b508846c005aee396892fae docs/coordination/private-translation-job-v1.md. Harw Jobs only. No background crawl, no general recall and no use of third-party novel text in fixtures.
- Harwness 1416faa8d678855dcf06c41ee31998a553f8ca0f harw-app-adapter/src/{lib,translation,private_job}.rs and ffi/src/lib.rs. The SDK exposes jobs in Rust only. The optional bridge depends on the pinned private Git source. Tested directly using the three connector-read source files in sdk/src and rustc 1.98.1 on Linux, without Cargo resolution or an Android link.

    rustc --edition 2024 --crate-name harw_app_adapter --crate-type rlib sdk/src/lib.rs -o libharw_app_adapter.rlib
    rustc --edition 2024 --test bridge/src/lib.rs --extern harw_app_adapter=libharw_app_adapter.rlib -o bridge-test
    ./bridge-test

Next verify Android Keystore lifecycle and PiP gestures on an authorized emulator, then consume SDK-generated Android bindings once supplied and separately prove an encrypted, owner-bound Jobs implementation before enabling work. No permissions or capability are inferred from preview success.

# Android 0.4 integration checkpoint

Private debug build. No device approval, no release. Integration base 5e82c369f71e82ba8a7a7d5f95b2c26337ba8b6e.
The local Gradle inputs, main/test sources, assets and both fixture runners were compared by Git blob ID with that base before editing. The subsequent Android freeze was documentation only.

## GitHub heads at handoff review

- main `ed9b15f2d35998bada9294c837a18c3676f84d5b`
- planning/harwness-integration `36f1a6c7dd4f0b12de9d93b224843e3457a8a7a6`
- planning/arti-privacy `bfe2d51d670bcfbcf823213440af811089e1af6a`
- docs/design-site-v9-handoff `156775beddc057e5df6aba11832893f621f9a772`
- planning/scoped-memory `c8a601c3b505e263c7c6646b05a79cca333b6b53`
- feature/full-version-integration `5e82c369f71e82ba8a7a7d5f95b2c26337ba8b6e`
- spike/ladybird-android `37e8056c56e8546b83d66415300117965a157c4f`
- planning/browser-security-architecture `8b77c40bb020929a6023e3e516df3e6b95e302d9`
- feature/android-browser `96c699883763f9724f1e17ab9bc9455f03365090`

## Integration and acceptance

Paths below refer to the corresponding owner head above. Partial means an open acceptance gate.

|Owner and source|Implemented here|Gate remaining|
|---|---|---|
|Android, docs/coordination/android-03-full-integration.md|Native HTTPS WebViews, native origin label, hard SSL cancel, direct onion resource and worker rejection retained. API 35 Robolectric entry tests.|Instrument WebView redirects, workers, focus, history, scroll, rotation, process death, background and DNS before making route claims.|
|Design, docs/design/site-v9-handoff.md, Sites 29355778c32cc20ae795952e6330320ba4e11e91|Dark tokens, bottom launcher, blank Home and + Tab, session origin favorites, left search and newest-created tab per exact origin with expansion. Grouping defaults on and can be disabled.|Full responsive dock, live safe previews, manual order, pin, frequency, saved tabs, sleeping lifecycle and accessibility checks.|
|Chat, same design|Separate full-screen destination from dock and tab list. Session conversations and drafts survive view switches. One explicit prompt only. No page, history or browser attachment transfer.|No durable restoration, eight-handle PiP, bubble or context grants. Validate keyboard, rotation and focus on device.|
|Standalone, Session.kt, https://platform.openai.com/docs/api-reference/responses/create|Fixed HTTPS OpenAI Responses POST, redirects off, single-turn model selected explicitly, store false, bounded output. Synthetic adapter only tested. Key in volatile session, never bundled. No automatic retry.|No paid call, device credential handling, retention or end-to-end network attestation. Use synthetic input only for QA. Keystore, provider policy, cancellation and customizable endpoint pending. No ChatGPT login.|
|Compiler, 1cbdca44ccce4a15a9d0f12070e652ab028fb672 docs/coordination/frontend-compiler-v1.md and renderer-contract-v1.md|SurfaceCompiler observes navigation without translation. Existing authored fixture mounts original first. Contracts.kt adds tested ordered, one-use group admission with dependency and binding fences.|Local RenderTree is status only. JS route aliases are fixture-local, never accepted as shared v1 authority. Admission is an internal subset, not wire v1. Wire a trusted adapter with live DOM checks and synchronous text commit before external processing.|
|Memory, docs/coordination/memory-full-version-handoff.md and f8cfdb59d5a7a95d4027c0b985f303b9cbeeeb04 memory-contract.md|In-memory correction and scoped tombstone primitive with CAS, edition/order/source and chapter/paragraph fence. Target is a binding dimension separate from scope. No browser dependency in store.|No production store connection, retrieval, authority proof, encrypted transactions, cache receipts or export. Ready can supply authorized edition/spine ordering and slot identity separately. No inferred related-book joins.|
|Harw, docs/coordination/full-version-adapter-crosswalk-v1.md|Chat API independent of offline translation preview. No simulated settings converted to credentials. German authored demo only.|Require TranslationProfileV1 and TranslationAttemptV2, model resolution stamp and projection permit. Request > profile > explicit revision link > explicit UIA. Invalid choice stops. Provider route, network route and fixture RouteKey remain distinct. TranslateExact and translation settings RPC missing. English, live translation and companion pending.|
|BrowserPolicy, b0cbe6f8a4b4a13102c83e95a76d8a23c9ba06f5 docs/coordination/browser-policy-v1.md|Settings expose existing unsupported features. HTTPS only, mixed content off. JS active. No external extraction.|Per-origin effective controls, JS-off recreation, credential APIs, permission receipts, data deletion, storage isolation and extension host pending. WebView may persist ordinary site data.|
|Arti, docs/coordination/arti-full-version-handoff-v1.md|No Tor, VPN, exit control or private mode selectable.|All G1–G6 and 24 acceptance cases pending. No DNS, UDP or anonymity assurance.|
|Security, docs/planning/browser-security-architecture/full-version-handoff.md|P0 gates retained. Direct chat does not provide external AI search, tools, grants or actions.|22-case review pending. No PQ assertion for public WebView. No agent or remote bridge.|
|RendererLab 26b78149527cdca26a65c05439b9c046eabc6978 docs/coordination/compiler-adapter.md|Chromium owns live layout, navigation and TLS.|No lab, TUI, Ladybird, Ready or privileged Harw dependency. Shared Rust deployment pending native toolchain and ABI approval.|

## Reproduce

From android with JDK 17, Gradle 8.9, Android SDK 35 and Build Tools 34.0.0, prefilled dependency cache:

    gradle --offline -Pkotlin.compiler.execution.strategy=in-process --no-daemon --max-workers=2 :app:assembleDebug :app:testDebugUnitTest
    CHROMIUM=/path/to/chromium python tests/apk_routes.py
    apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk

AGP 8.7.3, Kotlin and Compose plugin 2.0.21, activity-compose 1.10.0, Compose BOM 2024.12.01 with Material3 and Foundation. Tests use Robolectric 4.14.1, Compose UI test JUnit4 and JUnit 4.13.2. Debug signature and ZIP metadata can vary per build.

## Verified artifact

HarwBrowse-0.4-integration-debug.apk, 22822764 bytes, SHA-256 `24b6f8cc1d2af75319a03716edc7dd12728c27ba65b937f2fb8ae01f2e450389`. One signer, APK v2 verified. 18 JVM/Robolectric tests, no failures or skips. Packaged fixture runner passed with /tmp/chromium after the system launcher lacked its executable. No device, live API, real page translation, Tor or server test. BUILD-VERIFICATION.md records the older 0.3 baseline.
