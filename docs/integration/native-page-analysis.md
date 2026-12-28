# Browser page analysis with the common mobile SDK

This source targets Harwness `8d18f3bcb29883c14c863a9ee6cb4685dd9cfa14` and the
[app adapter contract](https://github.com/mm9942/Harwness/blob/8d18f3bcb29883c14c863a9ee6cb4685dd9cfa14/mobile/APP-ADAPTER.md).
It is independent of the earlier per-role prototype. Apply this commit alone to
Browser `e58227f355c7268036f121095cc71af548ef16d3` or a compatible descendant.
Before compiling the matching SDK variant, include the account owner's
`externalResponse` extension with the optional `analysisRole: PlanAnalysisRole?`
parameter immediately before the trailing admission callback.

## Activation

The current common SDK pin predates these UniFFI types. Both builds without a
common SDK and builds with the old checked export select the unavailable stub.
The existing digest, source allowlist and revision checks are unchanged.

1. Regenerate and independently verify the common Android SDK. Update the normal
   Browser export pins. Keep `analysisSourceRevision` aligned with the exact
   reviewed native source. Only that verified export selects
   `src/withPageAnalysisSdk`.
2. Compile and verify the new binding surface with the UI gate closed. From
   `android/` the focused commands for the integration owner are

   ```sh
   gradle :app:testDebugUnitTest --tests dev.harwbrowse.ReviewedPageAnalysisTest
   gradle -PharwCommonAppSdk="$SDK_DIR" :app:compileDebugKotlin :app:testDebugUnitTest --tests dev.harwbrowse.ReviewedPageAnalysisTest --tests dev.harwbrowse.ReviewedDocumentDispatchTest --tests dev.harwbrowse.ExternalDocumentBatchesTest
   ```

3. After binding verification, explicitly enable `HarwPageAnalysis.available`
   only in the matching SDK source set. Coordinate the settings capability
   projection separately. No settings capabilities or account policies are
   changed by this patch. Verify with synthetic data on a supported device
   before allowing real provider traffic.

## Manual workflow

The page sheet starts with all additional roles off. Automatic site dispatch
can only reach the existing document permit. Selecting any role replaces the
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

Native generation checks apply within each issued permit. The preview and
actual document reviews expose route and budget fields, without a cross-permit
generation identifier. The host compares those fields and rechecks assignments
and the Browser account revision throughout. A replacement and restoration of
the same local binding between separate permits cannot be distinguished from
the public review fields alone.
