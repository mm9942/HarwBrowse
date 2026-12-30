# Harw Translation Routing Language (HTRL/1)

Private draft against 00345e5 and integration 74754d0. Android owns the active tab,
navigation, generation revocation, snapshot compiler, live references and renderer.
Only a translation controller may request text. No browser port on a provider.
Mock operates only inside a dedicated network-blocked, app-authored document.
External HTTPS WebViews never receive this script. No origin string enables it.

## Closed local types
Rule = [fixed CSS predicate, Role, Scope]. First matching ancestor predicate wins
in table order after exclusions. No input grammar for executable code.
Role = menu | button | navigation | footnote | heading | prose | label.
Scope = SiteUi | VerifiedWork | Article. Only fixture article is a known work. Outside the fixture,
VerifiedWork requires a trusted identity binding or stays temporary without retrieval.
Block = nearest rendered non-inline ancestor identity. Inline = zero-based ordinal
within block. Labels limited to 48 UTF-16 units. Unknown long fragments omitted.

Fence = {tab:string, epoch:string, generation:uint, revision:uint}.
Epoch is unique per loaded document. Revision advances on observed page changes,
generation on each intent or invalidation. Local target = (tab,epoch,id).
Route = {id:string,role:Role,scope:Scope,block:string,inline:uint,
source:string,hash:hex64,active:original|de,flow:MockOnly}.
Hash = SHA256 of exact original UTF-8. WeakMap IDs survive recapture of same object.
Plan = {version:"HTRL/1",fence:Fence,routes:Route[]} with private parallel handles.
No handles, hashes, URL, DOM attributes, cookies, user inputs or policy keys exported.
Maximum 256 nodes and 4096 UTF-16 units each. Split by scope and block before
provider. Wire per synchronous call = ordered array
of exact {id:"n"+decimalIndex,text:string} objects in both directions. IDs reset
per call. Every slot protected, including link labels. Same count and id at
each index, nonblank plain text up to 4096 UTF-16 units. The immutable plan
binds slots to original hashes and object handles. Live equality uses exact
original string comparison. No HTML parsing. A valid sequence cannot prove
label semantics. The /map and /notes golden test checks that separately.
Integration wraps as outputs with empty proposals. Production must bind every
call to attempt, batch and fence and reject unknown fields before projection.

Apply synchronously preflights every reference, identity, live source, role,
group, language and fence before first nodeValue write. Restore checks exact
rendered values and same objects. STALE (generation, mutation, layout, navigation),
LIMIT, INVALID (shape, missing or surplus, size), EMPTY and STATE abort strict apply without
writes. batch returns Partial with failed blocks on invalid values and applies
other complete blocks. Global stale aborts all. A rejected block stays original. Mutation after rendering fails closed on restore. Reopen demo to reset.
A tab switch invalidates pending plans. Mock Android host serializes actions and
switches while a toggle runs. A destroyed WebView is never reused.

## Proposed handoff
Map epoch to DocumentEpoch and generation to translationGeneration. Native core
adds snapshotDigest over ordered source routes and revision, planDigest including
language, and ReadKey per scope. Use integration v1 Binding, Dependencies, consent
epoch and attempt ID unchanged. Empty memory now. Memory owns cutoff and CAS,
integration owns alias validation, grants, cancellation and transaction receipts.
Android checks receipt and live handles again. Can Memory bind notes at their
reference cutoff? Can integration retain ordered inline aliases per block?

## General presentation boundary (main ed9b15f)
Read-only source verification at Harwness ed1c1b50, harw-browser/src:
observation.rs BrowserObservation.document_identity maps to local epoch within
tab/context, ids.rs BrowserObservationRevision to revision. Keep ObservedElement
role and BoundingBox as classification hints only. accessible_name may include
private information and stays local. Reuse page_bridge.rs version and bounded
untrusted-data policy conceptually. No Rust import, BiDi, Firefox or tool runtime.
The DOM adapter owns scan, rule resolution and weak references. slots.js is a
pure ordered projection/validation prototype. Extract into a shared typed Rust
compiler after golden parity tests. DOM remains an independent render port.
Future adapter inputs are typed TurnItems/session events or observed document
targets. Emit versioned group deltas with session/component IDs, base revision
and cursor. Reducer rejects cross-session, stale, out-of-order and duplicate
writes, requests resync on gaps. Replay from checkpoint with focus and scroll
keyed by stable IDs. Compose, Ratatui and Web negotiate message, text, list,
table, status, graph and selection support or sanitized plain text. Actions are
approval-bound dispatcher intents only. Browser dialect admits text alone.

Android accepts Memory SiteUi, tagged Empty, structured cutoff, feature gates
and original UTF-8 byte ranges subject to native bounds checks. No feature
enabled in mock. Local fixture uses article as synthetic verified chapter,
generic paragraphs as Article. External ownership unresolved means Empty.
Map role names to integration NavBar/Menu/Button/ShortLabel, Heading/Footnote
and ChapterProse or ArticleProse. Confirm ordered arrays and explicit batch
identity with integration before asynchronous transport.

## Harw Presentation / Android ports v1 (proposal)

For review with Harwness and optional LibWeb implementers against main ed9b15f
and planning/harwness-integration 801a820. Shared dialect TranslationRoutingV1
maps to HTRL/1. Host binds BrowserEnginePort to the chosen surface. The Android
spike compiles only native translation status text from a typed source and
renders it via Compose. RenderTree holds stable RenderTarget and monotonically
versioned text. Reject wrong target, schema and superseded revisions. Invalidate
on lifecycle changes. Chromium retains HTML/CSS/JS, origin, isolation, DOM,
accessibility, input, navigation history and layout. No model gains engine access.

Next adapters: pass constraints, density, viewport and clipped bounds to layout,
return revision-tagged geometry and scroll anchor on reflow. Route hit testing,
selection, focus, IME and accessibility back through the mounted native target.
Drop stale feedback. Paint and compositor consume platform primitives only.
External pages require engine surfaces or a verified engine display list. No
Ladybird dependency. Optional independent HTML engine would need staged WPT
coverage for parsing, shaping, CSS, scripting, input and isolation. No second
job scheduler. Memory and grants are outside all rendering interfaces.

## Translation profile v1 (offline preview)

Explicit override > selected browser profile > explicitly bound companion
setting > explicitly selected UIA. Absence means Ask. No inferred preference.
An unavailable or stale selected route blocks. Remote and UIA in this UI are
explicit references. A one-shot choice is never persisted. Model names Klar
and Feder are synthetic fixture variants, effort and transport are descriptive
only. Local/cloud selection affects UIA mode only. No production route, usage,
secrets or network. The confirmation can be cancelled before the synchronous
mock dispatch. Pending settings close without writes. Simulated remote updates
use local revision CAS and explicit approval. A peer change is a dialog-local
conflict exercise, never a connection.

Proposed web_translation_model is independent of chat and memory profileId.
Live activation requires reviewed host catalogue, typed availability, authenticated
peer/session/connection generation, expected revision and distinct read/write
grants. Bind exact profile revision, destination, cost and source approval to
each attempt. Recheck before dispatch and publication, support cancellation
and unknown usage. Keep credentials in existing host/provider modules. Never
forward browser cookies. ChatGPT Sign-In and API/endpoint setup are unavailable
in this build pending supported integration. No silent fallback or new authority.

## Alignment with shared contracts 1cbdca44 (authoritative over local shorthand)

Read frontend-compiler-v1.md, renderer-contract-v1.md and harw-integration-contract.md
at that revision. This branch implements projections only, no wire compatibility claim.

* Website / SurfaceOnly: native attachment, page start and finish feed SurfaceCompiler.
  EngineSlot preserves surface identity across revisions. Begin advances local epoch.
  RetainEngineSurface is the only external lowering. Native callbacks cannot prove
  a DocumentLease, iframe identity or a live parser graph. No external text rights.
* Website / VisibleSlots: the network-blocked demo mounts the original before any
  translation request. Local WeakMap IDs and private bindings, ordered block edges
  and source signatures retain identical slots. Mutation coalescing rescans the
  bounded visible set, recompiles changed blocks and reuses clean objects/hashes.
  Text pass revalidates identity, source, grouping and global fence. Only literal
  values change. Chromium reflows and dispatches events. Changes during a translated
  view conservatively invalidate restore and require demo reload. No per-group
  continuation leases, full CSSOM/event dependencies, cursor replay or EngineGraph.
  Model change selects the next invocation, existing results are not rewritten.
* App / NativeView: StatusRenderer implements Literal only. Compose owns clipping,
  scroll, density, layout, focus, selection, IME, accessibility and paint. No
  negotiated FrameKey, display-list access, hit-test bridge or custom compositor.
  BrowserEnginePort is a trusted navigation subset. Cross-engine open/lease,
  prepared commits and revoke remain unimplemented. Reject unsupported capabilities.
* TranslationProfileV1: UIA means ExplicitDefaultUia, OWN means synthetic Own;
  REMOTE is LinkedSetting, never an implicit fallback. Browser references and
  one-shot selections are local. Only synthetic provider names, simulated effort
  and revision exist. No ResolutionStamp, ProjectionPermit, TranslationAttemptV2,
  receipt, RPC, account or live capabilities. Block every production operation.
  Actual Harw must own web_translation_model and authenticate each hop. Stable
  executionDigest belongs to result identity only. Keep RouteKey memory-only.
  Confirm effective effort and disclosure before any future authorized preview.

Next fixtures must prove independent segment generations, deletes and moves,
frame loss, stable selection, stale geometry rejection and conflict replay.
A backend exposing engine graph deltas can lower verified display lists only
after capability and frame negotiation. RendererLab and optional LibWeb can
consume the same deltas without changing Android's authority model.
