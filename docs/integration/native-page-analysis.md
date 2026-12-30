# Browser page analysis with the common mobile SDK

This source targets Harwness `9d50ebd7d483ccbb0961ae1572aa42803419b124` and the
[app adapter contract](https://github.com/mm9942/Harwness/blob/9d50ebd7d483ccbb0961ae1572aa42803419b124/mobile/APP-ADAPTER.md).
It is independent of the earlier per-role prototype. Apply this commit alone to
Browser `e58227f355c7268036f121095cc71af548ef16d3` or a compatible descendant.
Before compiling the matching SDK variant, include the account owner's
`externalResponse` extension with the optional `analysisRole: PlanAnalysisRole?`
parameter immediately before the trailing admission callback.

## Activation

Only the digest-pinned common SDK, regenerated from the exact Harwness
revision above, selects the analysis source set. Builds without it use the
unavailable stub. The native role-fence regression and Kotlin workflow tests
must pass; this is not physical-device acceptance or proof of a real account
response. Incremental Kotlin compilation can retain old source roots after an
SDK export directory switch; use a full non-incremental compile for the pinned
export.

## Manual workflow

The page sheet loads configured extra roles and selects them for review. If a configured role is unavailable, the user must explicitly deselect it or fix the configuration. The existing automatic site rule pauses whenever extra roles are configured or cannot be checked; it cannot authorize these extra calls. Selecting any role replaces the
unsent ordinary permit after a successful local quote. The user then sees
the exact text, ranges, recipients, models, masked account suffixes, hint
destination, request total, JSON byte budget and output ceiling. There is no
site-rule grant for the combined route. A failed quote stops the operation.

* One foreground session requests analysis and exactly one document transport.
  External analysis is granted only for a selected external role. The local
  resolver can report ExternalOwnerRequired for an external choice. The app
  checks its saved tuple against the current ChatGPT account and model catalogue.
* Terminology and continuity share a single ordered permit. Each external
  role contributes one route even when it spans several requests. Calls run
  serially. Each external row has its own live lease and one native receipt.
  Only the native JSON and instruction go to the existing Responses owner with
  a null document count. The reviewed partition maps to the owner's typed
  Terminology, Continuity or Verification schema. Existing document batches
  retain the values schema. Native validation remains mandatory.
* The verified renderer frame retains its original ordinals. Ranges include
  complete heading, prose and footnote groups. UI and navigation gaps split
  ranges. An unrepresentable plan fails before dispatch. The host caps the
  aggregate at 32 requests, 384 KiB JSON and 65,536 reserved output tokens.
  The native limits of eight requests per analysis permit and 12 KiB per
  analysis request still apply. Provider framing is additional. ChatGPT
  output caps are checked after generation.
* The same session previews the document with the still-open pre-analysis
  permit. Native code reserves 2,048 hint bytes per document batch. After
  finish the same handle is consumed once for document preparation. No
  evidence is serialized, persisted or fed back by the Browser.
* Verification requires a complete patch. The initial quote uses a local
  identity patch solely to resolve the route and output ceiling, cancels that
  unsent probe and reserves 12 KiB per check. The real candidate gets a new
  permit, exact recipient and budget checks, and a second manual review.
  Oversized candidates, changed routes, non-OK verdicts and stale sources
  discard the entire patch. Earlier calls may already have incurred charges.
* Browser probes the isolated renderer before each handoff and after external
  replies. Synchronous owner admission rechecks the active foreground frame
  on Main and the native receipt on IO. Session revocation interrupts the live
  lease and cancels outstanding native permits. Only the existing document
  fence can apply the final complete patch. There is no repair or retry.

Native role generations are captured once before the quote in the
same adapter session and checked on IO before and after the provider handoffs,
new permits, source validation and final patch. Restoring an old assignment
after an intermediate change does not restore authority. The ordinary
document route retains its original source and provider checks. This is a
workflow-wide admission fence, not an external account grant or proof of
real-device delivery.
