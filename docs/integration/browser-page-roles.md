# Manual page role workflow

This is an integration contract. There is no production PageRoleAdapter yet. The existing browser capabilities, chat flow, site rules and document translation path are unchanged.

## Browser integration

1. In HarwLocalPagePlan.capture, after the isolated renderer returns the reviewed frame, prepare a PageRoleWorkflow only for an explicit manual multi-role request. Keep the same frame object. Bind foreground to the live visit, current grant, original target, deadline, normal profile and exact bridge. Close the workflow on invalidation. Use the existing translation-only path for site rules.
2. Copy the user's requested roles before any asynchronous work. Fail preparation if any requested role lacks a live route. A saved assignment, a preview-only account or the existence of a native library alone cannot establish readiness.
3. Show the frozen PageWorkflowReview with source preview, target, each role, provider, user-facing account label, model, endpoint, disclosure, planned requests, byte bounds and local output reservations. Show aggregate totals and billing path. If hintTransfer is present, explicitly disclose each producing role and the exact translation destination receiving the findings, including a cross-provider or cross-account transfer. Show hintBytes as an additional ceiling already included in inputBytes. The confirmation covers this transfer on this page only. The opaque account reference stays internal. Local acceptance bounds cannot guarantee provider charges. Never attach an earlier chat, memory, URL or another chapter.
4. Pass the same review instance to confirm from the explicit confirmation action. Supply the existing bridge.verifyDocument and bridge.applyDocument callbacks and the existing stage observer. The workflow calls dispatchReviewedDocument itself. Do not dispatch or apply again. A failed or uncertain request ends the run. A new run requires a new review.

## SDK boundary

PageRoleAdapter.resolve reads a live capability projection. For an external assignment require the exact verified account alias, allowed model slug, valid plan grant and current catalogue. For a local assignment require the exact configured route and destination-bound credential. Change the binding revision on any relevant replacement, including switching away and back. Keep the revision stable across ordinary one-shot transport leases. Disable unsupported routes and never substitute Chat, host defaults or a different billing path.

PageRoleAdapter.quote must plan without sending data or acquiring a transport lease. Use the actual native document planner for Translation. Quote a conservative input ceiling for Verification because the candidate does not exist yet. This contract limits the manual workflow to 32 requests and 65,536 reserved output tokens total, with at most 192 KiB of encoded input per role. A changed request count or larger disclosure requires a new review.

PageRoleAdapter.open obtains one native permit at a time. Wrap an existing HarwDocumentPermit in TranslationRolePermit only when no hints are requested. For a reviewed hint transfer use HintedTranslationRolePermit, even when extraction returned no hints. For the other roles, bind the native permit to the exact role assignment and generation, reviewed source, target and optional candidate. Compare the native review with the requested input before returning. Keep OAuth credentials in the browser owner. Enforce usage bounds, currentness, cancellation and exactly-once batch consumption within the adapter and native permit. Release any permit whose handoff is cancelled.

| Stage | Input | Accepted result |
| --- | --- | --- |
| Terminology | Reviewed heading and prose slots | Evidence-bound term hints |
| Continuity | Reviewed heading and prose slots | Evidence-bound relationship hints |
| Translation | Full reviewed source and explicitly authorized hints | Complete compiler-validated ordered candidate |
| Verification | Reviewed source and candidate | Explicit acceptance or rejection |

Findings are untrusted data. Only Translation receives the hints. Verification can reject the candidate but cannot rewrite it. Return the findings to the caller only after successful application. Do not save them, feed them to Chat or carry them over to another visit. Malformed results and failed verification stop the workflow before application.

## Proposed native SDK handoff

This is a proposed interface for the native thread. The pinned mobile compiler does not yet accept hints. Its existing local and external document APIs stay unchanged.

```kotlin
// Browser contract in PageRoleWorkflow.kt
suspend fun PageRoleAdapter.quoteWithHints(
    disclosure: PageHintDisclosure, frame: RenderIr, target: Target
): HarwDocumentReview?   // base bytes, with room reserved in every batch
suspend fun PageRoleAdapter.open(input: PageRoleInput): PageRolePermit?
// For Translation with input.hints, return HintedTranslationRolePermit(input, permit).
// HintedDocumentPermit exposes hints, review, encodedHintBytes, cancel and close.
suspend fun HintedDocumentPermit.execute(
    fresh: RenderIr, hints: PageTranslationHints, verify: suspend () -> Boolean
): List<String>
```

Proposed UniFFI additions for both exact local and app-owned external routes follow. Use existing assignment pins and LocalPageFrame. The names below are coordination targets, not generated methods.

```text
PageHintRecord { role: AppFunction, slot: u64, evidence: String, text: String }
HintTransfer { sources: Vec<RoleBinding>, destination: RoleBinding,
               max_items_per_role: u32, max_bytes_per_role: u32 }
RoleBinding { role: AppFunction, choice: AppModelChoice, revision: u64, endpoint: String }
quote_hinted_document(frame, source_locale, target_locale, transfer) -> HintedDocumentQuote
prepare_hinted_document(quote, fresh_frame, hints: Vec<PageHintRecord>) -> HintedDocumentPermit
HintedDocumentPermit.review() -> { document_review, encoded_hint_bytes: u32 }
```

- Quote before dispatch. Pin the immutable source, locales, eligible roles, exact assignment generations, recipient and batch ranges. No token or lease crosses this boundary. Return the encoded base input size for this fixed schedule. Reserve up to 2,048 additional UTF-8 bytes and eight items per producer, 4,096 bytes maximum across the page. Reserve capacity in each batch for the worst case while counting each finding only once in the aggregate. If the planner cannot guarantee the schedule, return unavailable before any model call.
- For each producer, return findings with the exact source substring, its local slot and bounded suggestion. Only heading and prose slots from this frame qualify. Reject foreign or duplicate evidence, controls, unsafe literals and oversized results. The browser counts escaped UTF-8 for evidence and text plus 40 bytes of compact framing per item. The SDK must independently enforce these bounds and validate the quote again before sending.
- Attach each hint once to the batch containing its slot. A compact example is `"hints":[["term",0,"章","Part"]]`. Use `term` or `relation` and a zero-based batch-local ordinal. Never expose a renderer ID, provider assignment, endpoint, role revision, account alias or source URL in model content. Keep hints separate from instructions. Do not rewrite the source frame to inject them.
- The SDK measures the exact incremental encoded bytes across all batches, including separators and framing. The returned document review must report base bytes plus this increment and preserve the quoted count, requests, parallelism, output budget and destination. Seal the exact hints in the one-shot permit. In the browser keep the same PageTranslationHints instance at preparation and execution. Reject a legacy permit, changed assignment, inconsistent accounting or overrun. No silent drop or extra request.
- Execute through the current local or external document transport and compiler. Keep all existing source probes, native acceptance, cancellation and exact atomic patch checks. The external owner retains credentials. A real adapter must validate that generated hints affect the outbound translation payload and never appear in navigation text or persistent memory.

## Remaining integration gates

The SDK needs the role-specific permit and planning surface, a concrete withSharedProviderSdk adapter, updated verified SDK inputs and a fail-closed no-SDK path. The browser still needs a manual review surface and lifecycle wiring. Keep the three auxiliary capabilities unavailable until those paths are implemented and verified. PageRoleWorkflowTest uses synthetic permits only.
