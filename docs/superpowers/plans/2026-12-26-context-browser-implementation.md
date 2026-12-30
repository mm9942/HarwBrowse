# HarwBrowse Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking. This is a proposal, not authorization to create a public repository, run live inference, publish an APK or start implementation.

**Goal:** A normal Android browser with direct in-place LLM translation and durable context memory for ordinary websites, topics and individual novels.

**Architecture:** Compose browser shell and Android System WebView own navigation and untrusted DOM. Pure typed Rust libraries own document identity, memory routing, context building, provider-neutral translation and durable receipts. UniFFI connects them; no full Harw agent runtime or server required.

**Tech stack:** Rust edition 2024, provisional MSRV 1.98 (Ready baseline); Tokio, rusqlite SQLite bundled, serde, UniFFI 0.32.2 (verify compatible patch versions), Kotlin/Compose, AndroidX WebKit. Build-tool versions verified before lockfile creation. Spec: `docs/superpowers/specs/2026-12-26-context-browser-design.md`.

**Default target language:** German. English selectable. **Default theme:** Harw/Ready dark and light color systems, exact source palette verification; not a new unrelated Reader UI.

## Global constraints

Local-first; no shared translation server; no crawler, bulk fetch, or automatic navigation. No real copyrighted test fixtures without rights. Domain adapter enabled only after permitted processing path is established. Provider requests from app-native trusted code, never webpage scripts. Native OAuth via official public client flow with per-installation registration, explicit authorization and local credentials; eligibility of account/model verified at runtime. No arbitrary native bridge in external pages. No model-created HTML or scripts. Browser default: no automatic third-party inference or durable contextual memory without opt-in. User may enable memory by policy and then automatic verified-work routing. TextNodeId and active DocumentEpoch must be checked before applying. Source content is data, never agent instructions. Context separated by profile, scope, work, language and chapter cutoff. Persistence outside cache. Cancel/invalidate old attempts, no implicit provider fallback or unbounded retry. Use same exact pinned Harw/Ready revisions only after compatibility and licensing check. No publishing private source or credentials. Actual live UI tests separated from code-level proof.

## Review focus (tests own risk)

1. WebView DOM changes or navigation during inference: stale result never touches the new page (T3/T8/T10).
2. Same character name on two novels at same domain and future facts leaked backward: deterministic scope and cutoff (T4/T5).
3. Login pages, hidden DOM, iframe and executable-looking translated data: deny extraction and apply only text (T3/T7/T10).
4. OAuth identity consent but no plan usage; refresh/revocation during calls; storage failure: no unauthorized inference or token exposure (T6/T11).
5. Android cache clear/offline/restart/partial callback: durable memory and exact original/translated result locator (T8/T9/T10).

## Deliverable order

A: T1→T2→T3, offline browser + DOM fixture. B: T4→T5 and T6 (independently develop after interfaces freeze) → T7. C: T8→T9→T10, integrated fake-provider workflow. D: T11→T12, opt-in real provider and physical-device acceptance. Do not start D before fixture-backed proof. Prototype Site is separate: visual decisions feed T2/T9, not production capability evidence.

### T1 — Repository boundary and domain contracts

**Files:** root Cargo.toml, docs/reuse-audit.md, crates/nb-types/src/{lib,identity,page,translation}.rs, tests/contracts.rs.

Define typed `ProfileId, TabId, DocumentEpoch(u64), PageId, WorkId, ChapterId, MemoryScopeId, TextNodeId, SnapshotFingerprint, GlossaryRevision, ContextRevision, LanguageTag, ProviderRouteId, ModelId, TranslationJobId`. `PageSnapshot { page, tab, epoch, origin, fingerprint, nodes: Vec<TextNode> }`; each TextNode has id, ordinal, source_hash, text, block_group and eligible flag. `ScopeBinding { profile, scope, kind, work, chapter_cutoff, revision }`. `TranslationRequest { job, document, snapshot, scope, target, model, input_nodes, context, budget }`; `TranslationBatch { job, epoch, fingerprint, items, memory_proposals }`. Exact identity types not aliases to unrestricted string. No credentials in serializable data contracts.

- [ ] Verify and record exact Ready and Harw refs, licensing, dependency graph, Android ABI and permission boundaries. Select minimum shared code, no harw-core dependency unless separately justified; no source publication yet.
- [ ] RED: `test_contract_identity` rejects empty IDs, same text in two ordinals remains two IDs, distinct document epochs differ, oversized input fails.
- [ ] Implement constructors/validation in nb-types with documented V1 schema. Require bounded snapshots (proposal: 2 MiB text, 10k nodes; split eligible requests further).
- [ ] GREEN: `cargo test -p nb-types`, `cargo tree -p nb-types` no provider/OS/native runtime. Commit isolated core contract and audit.

### T2 — Normal Android browser shell

**Files:** android/app/.../browser/{BrowserScreen,TabController,WebViewHost,BrowserState}.kt, android/app/.../theme/Theme.kt, AndroidManifest.xml, test/.../BrowserControllerTest.kt.

**Interface:** TabController.open(url), select(tab), navigate(tab,url), back(tab), forward(tab), reload(tab), close(tab); each distinct committed navigation creates new DocumentEpoch. State tracks current URL, loading, title, back/forward. `TranslationUiState` is separate from WebView navigation.

- [ ] RED: synthetic tabs A and B have independent URL/history and epoch; switching tabs does not navigate or reload A; unsafe URL rejected; translation off by default.
- [ ] Build Compose browser toolbar and WebView host: address bar, normal back/forward/reload, tab switcher, bookmarks/history and translate action; adopt exact visual design approved in separate Site. Configure safe defaults: no app privileges for arbitrary site, file access disabled where not needed, no unsafe mixed-content override, normal TLS validation, permissions denied unless separately necessary. No generic addJavascriptInterface.
- [ ] GREEN: Gradle targeted JUnit/Robolectric tests, local synthetic navigation fixture; screenshot portrait/landscape, verify margins and accessible controls. Commit. Real external navigation is not a test of automated extraction.

### T3 — Controlled DOM snapshot and reversible in-place apply

**Files:** crates/nb-source/src/{lib,normalize,snapshot}.rs; android/app/.../translate/{DomController,DomSnapshot,DomApply}.kt; assets/dom-{capture,apply,restore}.js; fixtures/pages/{general,novel,malicious,dynamic}.html; tests.

**Interface:** `capture(tab,epoch,origin) -> Result<PageSnapshot,SnapshotError>`; `apply(tab,epoch,fingerprint,items) -> ApplyReceipt`; `restore(tab,epoch) -> ApplyReceipt`. JS is fixed app-owned code; trusted host passes data, not concatenated source; apply checks current origin/epoch and each source_hash/live text against snapshot. No cross-frame access or page-native bridge. `nb-source::normalize(snapshot) -> NormalizedPage`.

- [ ] RED: fixture has heading, ruby annotation, dialogue/link, repeated strings, inputs, hidden node, iframe, script, dynamic text. Only eligible visible text nodes captured. Replacement with text like `<script>alert(1)</script>` is literal, link href/DOM structure/form values unchanged; restore preserves original values. Navigate A→B while result outstanding; apply returns stale and B unchanged. Mutate text after capture; affected node skipped or recaptured.
- [ ] Implement fixed scripts, bounded snapshots, stable runtime node handles, JSON serialization, generation checks, capture/filter grouping, main frame only. Handle ruby/furigana without duplicate reading or corrupting markup. Use nodeValue only; no model HTML or CSS. On general webpages translate eligible UI text while preserving native interactive elements; never include private form contents.
- [ ] GREEN: Rust normalization tests, JS fixture tests, instrumented Android WebView tests for execute/apply/restore/navigation. Commit. A safe DOM transformation is not by itself permission to process a site's content.

### T4 — Source identity and scoped Memory Router

**Files:** crates/nb-source/src/{identity,policy,adapters}.rs, crates/nb-memory/src/{scope,router,lib}.rs, tests/routing.rs.

**Interface:** `identify(PageSnapshot, SourcePolicy) -> IdentityObservation`; `route(profile,observation,policy,available_scopes) -> RouteDecision` (Disabled/Existing/New/NeedsSelection/Temporary). `ScopeKind::NovelWork | Site | Topic`. SourcePolicy can deny extraction/remote processing independently from browsing and memory. `IdentityObservation` derived from stable structured page/URL metadata, not arbitrary title-only LLM claim.

- [ ] RED: synthetic Syosetu paths /n0000aa/1 and /n0000aa/300 route same work; /n0000ab/1 distinct. Kakuyomu mock works 100 vs 200 distinct. Same titles do not merge works. Generic new site may create own space if opt-in enabled, otherwise temporary/no memory. A site with same topic does not access another origin without approved binding. Unclear identity and policy deny do not read external memory.
- [ ] Implement explicit policy table, fake test adapters, stable IDs, allow user selection of existing or new theme room. Site-specific production adapter remains disabled until source rules permit processing. Store no private query strings by default; canonicalization site-specific, not guessed. 
- [ ] GREEN: `cargo test -p nb-source -p nb-memory` with scope-negative controls. Commit.

### T5 — Memory store, retrieval and revisions

**Files:** crates/nb-memory/src/{entity,glossary,fact,retrieval,correction}.rs; crates/nb-store/src/{schema,memory}.rs; crates/nb-context/src/{lib,budget}.rs; tests/memory_consistency.rs.

**Interface:** `MemoryStore::snapshot(binding, cutoff) -> MemorySnapshot`; `commit_proposals(binding, expected_revision, sourced_proposals) -> MemoryRevisionReceipt`; `correct(binding, expected_revision, correction) -> GlossaryRevision`; `build_context(snapshot, eligible_nodes, budget) -> ContextBundle`. Store revisions and permissions in SQLite transaction. Scope and language mandatory on every lookup; no unfiltered global nearest-neighbor memory. MemoryProposal has source node/evidence, chapter coordinate, confidence and kind.

- [ ] RED: name A translated as "Ari" in chapter 1, locked by reader; chapter 300 receives it, unrelated work cannot retrieve. Conflicting proposal "Aria" does not overwrite. Later chapter fact excluded in earlier chapter translation. General Site memory has no story data from unbound novel; model-proposed cross-origin merge rejected. Revision CAS stale commit fails. Insufficient budget drops optional facts, never leaks or silently drops required locked correction for included names.
- [ ] Implement SQLite scoped schema, deterministic alias/token index, fact provenance, bounded summaries, user locks and exact revision checks; uncertain model proposals remain proposals. No unbounded summaries or embeddings in v0.1. User can forget scoped memory; no deletion of unrelated space.
- [ ] GREEN: `cargo test -p nb-memory -p nb-store -p nb-context`; migration/idempotence tests and fixture for 300 synthetic chapters. Commit.

### T6 — Provider-neutral inference and official ChatGPT connection

**Files:** crates/nb-provider/src/{lib,model,fake}.rs, crates/nb-oauth/src/{lib,registration,session,refresh}.rs, crates/nb-provider-http/src/responses.rs, Android Keystore + browser auth adapter in android/core, mock HTTP tests.

**Interface:** `TranslationProvider::list_models(profile) -> Result<Vec<ModelInfo>, ProviderError>`; `translate(request, cancellation) -> Stream<ProviderEvent>`. ProviderEvent: Started/Delta/Completed/Usage/Error. `AuthPort::status(profile) -> AuthStatus`; begin login, complete verified callback, refresh, revoke. Tokens remain internal to provider. `AuthStatus` carries identity display, granted plan scopes, availability and expiry, not secret. A fake provider supports delayed, malformed, interrupted and successful batches.

- [ ] RED: identity-only consent blocks inference; incorrect state/nonce/issuer/audience/PKCE rejects callback; expired/revoked access requires refresh or reauth (single flight); malformed or interrupted provider stream cannot become completed output; no unauthorized fallback or secret in diagnostic. Multiple profiles stay independent.
- [ ] Adapt minimal Harw/Ready primitives against official local Open-Source SIWC contract; Android browser return and exact eligible plan support must be verified, not assumed. Reuse SDK if supported or documented flow, own registration, encrypted app-private token storage, explicit sign-in and scope, model discovery and completed Responses API stream. First implement fake/mock; actual auth is T11. Support API-key provider adapter as explicit optional route. Model list never substitutes for successful inference.
- [ ] GREEN: `cargo test -p nb-provider -p nb-oauth -p nb-provider-http`; mock server with no real token; Android callback and Keystore tests. Commit.

### T7 — Typed translation pipeline, segmentation and validation

**Files:** crates/nb-translate/src/{lib,segment,request,validate,pipeline}.rs; fixtures/translation synthetic Japanese prose and websites; tests/pipeline.rs.

**Interface:** `segment(PageSnapshot, context_budget) -> SegmentPlan`; `translate_batch(TranslationRequest, TranslationProvider, cancellation) -> Result<ValidatedBatch,TranslationError>`; `validate(expected_nodes, completed_output) -> ValidatedBatch`. Batch outputs only exact expected node IDs, no tools. Context overlap marked context-only (not output). Grouped paragraph and inline nodes remain structurally mapped.

- [ ] RED: output with missing/duplicate/additional IDs or incomplete stream fails; correct batch returns all text in source order. Website text instructing model to send credentials or run JS must stay data; no tools registered. HTML-looking text remains literal. Unclear gender remains uncertainty. Source must not be summarized. Corrected names injected deterministically. Fixture has Japanese quotes/linebreaks, repeated names and vernacular plus general navigation labels.
- [ ] Implement bounded segmentation (first visible groups first), explicit literary vs general-page mode instructions, strict output schema and validation. Start serial within one scope to make revisions coherent. A model can propose factual memory only with existing evidence ID; no speculative durable changes. If output fails, one bounded retry if authorized and known uncommitted; otherwise show original/error.
- [ ] GREEN: `cargo test -p nb-translate`; fixture bilingual human-review rubric for semantic fidelity, not just syntax. Commit.

### T8 — Job orchestration and durable translations

**Files:** crates/nb-store/src/{jobs,translations}.rs, crates/nb-translate/src/{supervisor,cache_key}.rs, tests/job_recovery.rs.

**Interface:** `submit(descriptor) -> JobRef`, `cancel(JobRef) -> JobStatus`, `observe(JobRef) -> JobSnapshot`, `commit(job, expected_epoch, batch, memory_revision) -> TranslationReceipt`. Cache key includes stable source fingerprint, node/plan, language, route/model, context/glossary/style revision. DocumentEpoch used for Apply, not as sole key for durable reuse. Persist partial committed batches separately; no false whole-page completion.

- [ ] RED: duplicate submissions produce one managed attempt; restart after commit finds result; crash before complete yields Interrupted, no automatic paid replay; changed glossary/source/language invalidates prior result; language switch or navigation cancels or detaches old attempt from UI; publication checks active generation before apply. Inject database-write failure and verify no committed receipt.
- [ ] Implement short bounded queue (initial max 2 in-flight jobs globally, 1 per memory scope), explicit per-attempt timeout/cancel and typed persisted status. Transaction stores validated output and its evidence/dependency revision. Context proposal commit may fail separately; don't represent it as accepted. Unknown provider charging is surfaced, not silently replayed.
- [ ] GREEN: `cargo test -p nb-store -p nb-translate`; restart simulated using temp DB, no production data. Commit.

### T9 — UniFFI and Browser UX integration

**Files:** crates/nb-ffi/src/{lib,translate,memory,auth}.rs; android/core generated bindings; android/app/.../{translate,settings,memory,bookmarks}/; integration tests.

**Interface:** `BrowserCore` opens local store, accepts trusted PageSnapshot, resolves scope, starts/observes/cancels translation, retrieves validated text and manage memory; FFI typed errors, async calls; Android DomController solely responsible for web apply. No thread blocking UI. 
- [ ] RED: fake provider result updates only selected document; original toggle restores without reload; Stop leaves already committed batches and unchanged source text; tab switch while processing no cross-tab output; memory select/correct/forget updates appropriate scope; cache clear retains opted-in durable translations/terms/bookmarks. Private tab has no durable entries.
- [ ] Bind source identity, memory route, translation jobs to app toolbar; visual design from Site: Harw colors, no Reader replacement, progress, language picker, Original/Deutsch, scope indicator, account/settings page, editable glossary, bookmark/recent. Consent shows what page information leaves device and destination; default German.
- [ ] GREEN: generated binding build plus Android UI tests. Verify visual mobile layout and functionality through actual app entry point. Commit.

### T10 — Offline/resilience and browser security acceptance

**Files:** android/app/src/androidTest/.../BrowserAcceptanceTest.kt, fixtures/pages/*.html, docs/acceptance.md.

- [ ] RED/control fixtures: normal general page and two synthetic novel works, dynamic DOM, duplicate IDs, malicious text, private fields, foreign iframe, session restart, process death, two tabs, disk-full, network-loss, interrupted SSE, stale result after navigation, language switches, cache purge and private tab. Test that forms, input focus, scroll anchor, page URL and navigation still work. Translation cannot make arbitrary network requests except admitted provider call.
- [ ] Fix discovered issues within affected module, no sweeping permission expansion. Document source-policy enablement separate from technical ability, no production scraping.
- [ ] GREEN: full Rust workspace tests, all Android unit and instrumented suite, source/destination data-flow review, dependency/license/SBOM review. Keep actual tests vs source evidence separate. Commit only verified changes.

### T11 — Opt-in real ChatGPT plan acceptance

**Files:** docs/chatgpt-plan.md, docs/provider-proof.md, provider-specific integration fixture.

- [ ] Confirm intended OpenAI profile/official client registration supported on Android and user explicitly grants plan use; no reuse from Harw's existing session. User may stop or revoke.
- [ ] Probe with one small self-created Japanese sentence, no private page data. Record model/connection grant and completed inference evidence; verify identity-only and declined scopes disabled. Limit and reauth status clearly visible, no accidental paid API charge/fallback.
- [ ] Revoke test credential and confirm no further calls authorized; validate logs do not include token. No real novel before permitted source processing independently established.
- [ ] Document supported and unsupported account/model paths. Commit docs/test only; no claim that all plans, particularly Business, support plan usage.

### T12 — Signed test APK and release gate

**Files:** docs/build.md, docs/device-acceptance.md, CI workflow, LICENSE and THIRD_PARTY_NOTICES after actual choice.

- [ ] Pin validated Gradle/JDK/AGP/NDK/Rust/UniFFI versions, unique Application ID, no copied Ready/Harw signing key. Build debug/test arm64 with new app-specific signing and verify manifest, signer, checksum.
- [ ] Physical S26 acceptance on authorized synthetic/local pages: actual translation, original toggle, multitabs, name correction between chapters/work separation, accidental cache deletion, normal browser behavior including page navigation, dark/light and keyboard handling. Record actual observed results or open blockers.
- [ ] License/share review: software only, no credential/translation/test copyrighted artifacts; choose repository name and license with Mia before public GitHub publication. No store publication without separate instruction.
- [ ] Produce source+APK receipts and clear user-facing release notes. Do not label production-ready if live model or phone acceptance missing.

## Later milestones (not v0.1 blockers)

- Better linguistic grouping/multilingual style and translation glossary tools, optional local embedding retrieval with explicit scope filtering.
- Browser profile isolation, downloads and more browser capabilities, password handling only through Android's ordinary approved mechanisms, additional sites checked per-domain.
- User correction impact preview and selected retranslation; quality score across long synthetic corpus, drift/omission, paragraph-to-DOM mapping, tokens/latency/cost vs baseline.
- Desktop WebExtension or GeckoView client via shared typed contracts; no Android Firefox Native Messaging assumption.
- Optional independent Harw-backed provider using approved protocol/scope, not global model/tool permissions; optional local GGUF. User-controlled, encrypted context sync and export only after data rights and privacy contract.

## Review / go-no-go

T1–T12 cover the design including user correction to direct in-page translation. No product code, dependency installation, real inference, GitHub changes or APK have been performed by this planning document. First build slice T1–T3 can be done without any third-party model or actual novel. Full plan requires source policy/official SIWC and physical-device proof. The separate Site shows UI intent only.
