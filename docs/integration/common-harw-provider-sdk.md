# Shared Harwness provider and local translation SDK

Browser settings consume the common Android provider SDK instead of
maintaining another model catalogue. The SDK hands off the actual Harwness
provider files, encrypted Android Keystore slots, model discovery and
role-specific assignments to the Rust/UniFFI implementation.

- Native Rust source: Harwness PR #242, `473d8d9c49ed3555b4ff3cf51d31198d64522d29`.
- Shared Kotlin settings, Keystore and local translation consumer:
  `15576e642500e6c699301278b0ab77ab9b119d54` in the same PR. The revised shared
  settings presentation is pinned at `87280c0549f03a5c3072151e51aed1f059620640`. Export stripping:
  `2f2ad21c0b9dbc9d0ce5647a8f98d6e28ae3032b`.
- ARM64 API 28 Android library built with NDK r28c; bindings generated from
  that exact library, then unneeded static symbols stripped. All 2,861 defined
  dynamic exports and executable .text bytes match before/after stripping. ELF
  LOAD alignment 16 KiB.
- Consumer inputs reviewed by path and SHA-256 in `android/app/build.gradle.kts`.
  Do not simply accept changes to package digests without reviewing the source.
- Build the common export in a clean Harwness checkout using
  `mobile/scripts/build-common-app-sdk OUTPUT_DIR JNA_5.17.0_AAR`.
  The reviewed source-based build can produce different bytes on other hosts;
  record and review the new digests when intentionally updating the artifact.
- Pass `-PharwCommonAppSdk=/path/to/verified/export` to Gradle. Do not mix it
  with the legacy `harwInputs` optional debug SDK.

## Visible local API translation

Choose an exact locally configured provider and model for Translation in the
shared model settings. Harwness is the default explicit page route; the selected
provider and model are shown in the page translation panel. Other account routes
are separate, opt-in choices in settings. Missing or unavailable assignments
show a blocking explanation, never an implicit fallback. The first native action confirms that the visible
public text may be captured. The second reviews the exact excerpt and
destination, then submits once through Harwness. The app preserves the original
source and uses its existing isolated-world foreground probing, ordered alias
mapping, guarded DOM application and undo. No network request is made just
by reading or preparing the excerpt. A changed route, credential, page,
viewport or cancelled permit is rejected; no automatic retry.

The shared Rust literal compiler and actual Harwness HTTP backend handle the
request and strict response parsing; Kotlin only adapts the native result to
the already captured text slots. Remote host/default/UIA and OAuth routes do
not silently fall back to this local route. Existing protected-domain,
private-profile, URL, WebView and public-content gates remain in force.

## Evidence and limits

- Beta 11 provider editor and page route design compiled against the same native
  ABI; 26 focused browser unit tests passed (ArticleApprovalTest 19,
  VisiblePagePlanTest 5, TranslationConsentTest 2). The native inference code
  is unchanged.

- Native host synthetic TCP test: two ordered literals, the exact selected
  model and destination-bound fixture key, provider usage, no second execution,
  rejection after role removal, cancellation or credential replacement.
- ARM64 Android native compile and binding generation succeeded; ELF exports
  for prepare/execute are present.
- Browser Kotlin compile plus 7 focused tests (VisiblePagePlanTest 5,
  TranslationConsentTest 2) against the new native ABI succeeded.
- Beta 10 (version code 20) ARM64 signed release APK assembled: 82,585,914
  bytes, SHA-256 `597a35992c20352ed6710d498798a34995d23e141eeeafb05a57acf26df2285c`.
  Android package and existing release certificate verified; every native
  library is stored at a 16 KiB boundary and has 16 KiB ELF LOAD alignment.

The model settings are local to the app's Android sandbox. They do not read
the Harw app's private credentials or grant remote UIA access. The native
fixture is not proof of on-device Keystore operation, real paid provider
account inference, physical WebView capture/application, authenticated remote
owner enrollment, or Tor/VPN transport. Those require separate verification.
