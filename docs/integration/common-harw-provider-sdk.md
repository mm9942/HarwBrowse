# Shared Harwness provider SDK

Browser settings may consume the common Android provider SDK instead of
maintaining another model catalogue. The SDK hands off the actual Harwness
provider files, encrypted Android Keystore slots, model discovery and
role-specific assignments to the Rust/UniFFI implementation.

- Native Rust source: Harwness PR #242, `d6daad9b7cfd8e0068305553e515734d107b1c01`.
- Shared Kotlin settings and Keystore source: `c8e844ded29874ff8e45ce808b135453c8f6c220` in the same PR.
- ARM64 API 28 Android library built with NDK r28c; bindings generated from
  that exact library, then debug sections stripped.
- Consumer inputs reviewed by path and SHA-256 in `android/app/build.gradle.kts`.
  Do not simply accept changes to package digests without reviewing the source.
- Build the common export in a clean Harwness checkout using
  `mobile/scripts/build-common-app-sdk OUTPUT_DIR JNA_5.17.0_AAR`.
  The reviewed source-based build can produce different bytes on other hosts;
  record and review the new digests when intentionally updating the artifact.
- Pass `-PharwCommonAppSdk=/path/to/verified/export` to Gradle. Do not mix it
  with the legacy `harwInputs` optional debug SDK.

The native provider layer was compiled for ARM64 and the actual Browser Kotlin
consumer compiled against the generated API. Native provider tests used synthetic
loopback endpoints and verified profile separation, discovery persistence,
independent role selection and unavailable/no-fallback behavior. This is not a
proof of on-device Keystore operation, real provider login, inference, or
remote owner enrollment.

The model settings are local to the app's Android sandbox. They do not read the
Harw app's private credentials, grant UIA access, perform a translation, or
establish Tor/VPN transport. Those paths require their own authenticated,
reviewed integration. The existing browser translation path is unchanged.
