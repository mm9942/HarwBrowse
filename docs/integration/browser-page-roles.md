# Manual page role workflow

This is an integration contract. There is no production PageRoleAdapter yet. The existing browser capabilities, chat flow, site rules and document translation path are unchanged.

## Browser integration

1. In HarwLocalPagePlan.capture, after the isolated renderer returns the reviewed frame, prepare a PageRoleWorkflow only for an explicit manual multi-role request. Keep the same frame object. Bind foreground to the live visit, current grant, original target, deadline, normal profile and exact bridge. Close the workflow on invalidation. Use the existing translation-only path for site rules.
2. Copy the user's requested roles before any asynchronous work. Fail preparation if any requested role lacks a live route. A saved assignment, a preview-only account or the existence of a native library alone cannot establish readiness.
3. Show the frozen PageWorkflowReview with source preview, target, each role, provider, user-facing account label, model, endpoint, disclosure, planned requests, byte bounds and local output reservations. Show aggregate totals and billing path. The opaque account reference stays internal. Local acceptance bounds cannot guarantee provider charges. Never attach an earlier chat, memory, URL or another chapter.
4. Pass the same review instance to confirm from the explicit confirmation action. Supply the existing bridge.verifyDocument and bridge.applyDocument callbacks and the existing stage observer. The workflow calls dispatchReviewedDocument itself. Do not dispatch or apply again. A failed or uncertain request ends the run. A new run requires a new review.

## SDK boundary

PageRoleAdapter.resolve reads a live capability projection. For an external assignment require the exact verified account alias, allowed model slug, valid plan grant and current catalogue. For a local assignment require the exact configured route and destination-bound credential. Change the binding revision on any relevant replacement, including switching away and back. Keep the revision stable across ordinary one-shot transport leases. Disable unsupported routes and never substitute Chat, host defaults or a different billing path.

PageRoleAdapter.quote must plan without sending data or acquiring a transport lease. Use the actual native document planner for Translation. Quote a conservative input ceiling for Verification because the candidate does not exist yet. This contract limits the manual workflow to 32 requests and 65,536 reserved output tokens total, with at most 192 KiB of encoded input per role. A changed request count or larger disclosure requires a new review.

PageRoleAdapter.open obtains one native permit at a time. Wrap an existing HarwDocumentPermit in TranslationRolePermit. For the other roles, bind the native permit to the exact role assignment and generation, reviewed source, target and optional candidate. Compare the native review with the requested input before returning. Keep OAuth credentials in the browser owner. Enforce usage bounds, currentness, cancellation and exactly-once batch consumption within the adapter and native permit. Release any permit whose handoff is cancelled.

| Stage | Input | Accepted result |
| --- | --- | --- |
| Terminology | Reviewed source | Transient term suggestions linked to local slots |
| Continuity | Reviewed source | Transient relationship suggestions linked to local slots |
| Translation | Reviewed source | Complete compiler-validated ordered candidate |
| Verification | Reviewed source and candidate | Explicit acceptance or rejection |

The first two stages are advisory. Their findings remain local and appear only after successful application. They never authorize memory writes or cross-provider forwarding. The verifier cannot rewrite the candidate. Native adapters must validate schemas and map evidence to existing local slots without exporting renderer IDs. Malformed results and failed verification stop the workflow before application.

## Remaining integration gates

The SDK needs the role-specific permit and planning surface, a concrete withSharedProviderSdk adapter, updated verified SDK inputs and a fail-closed no-SDK path. The browser still needs a manual review surface and lifecycle wiring. Keep the three auxiliary capabilities unavailable until those paths are implemented and verified. PageRoleWorkflowTest uses synthetic permits only.
