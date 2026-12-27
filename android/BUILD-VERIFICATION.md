# 0.3-mock / versionCode 3

assembleDebug and testDebugUnitTest exit 0. Fourteen tests, zero skipped,
failed or errored. Previous ten plus three pure route cases and a Robolectric
resource/worker callback case. APK asset Chromium tests passed, v2 signature
verified. Private 22678044 byte debug APK SHA-256
ec09bdce4af2fcac38f152463c3a352782e5d567d27e8b34211845a037474f8d.
0.2 remains unchanged in its separately named file and private Library entry.

Direct app navigation, back/forward candidates and reload use a no-DNS HTTPS
syntax policy. Raw Unicode and escaped authorities are conservatively denied
including ordinary Unicode domain input. Use canonical ASCII IDN for supported
hosts. Reject onion and descendants including terminal dots, case and ports.
WebView navigation, observed resource and process-wide worker callbacks add
defense in depth. Missing worker controller under Robolectric now leaves external
loads disabled. Tests only use strings and synthetic callbacks. No onion traffic.
No real WebView/device validation, DNS measurements or general no-leak guarantee.
WebView does not expose every redirect, POST, worker, speculative load, socket
or DNS lookup. See [WebViewClient](https://developer.android.com/reference/android/webkit/WebViewClient)
and [ServiceWorkerController](https://developer.android.com/reference/android/webkit/ServiceWorkerController).
Do not use for onion or sensitive sessions.

## BrowserPolicyV1 at b0cbe6f8

The native origin label reflects matching main-frame commit callbacks, clears
on start/error and is independent of the editable address. It is not proof of
requesting origin, transport or a permission. Treat a missing top/requesting
origin pair as Denied. The settings catalogue is read-only for unavailable
capabilities. No verified Evidence, applied EffectReceipt, site rule or grant
is implied. A NetworkLease must independently gate future protected networking,
and cannot replace a disclosure Permit. No Tor, VPN or privileged login.
No renderer-loss recovery or device verification yet.

## Site v8 deferred chat acceptance

The current mock dialog has no persistent conversation or attachments. Future
full-screen chat tab must share one state owner with draggable in-app panel and
bottom-bar bubble, never two icons or Android system PiP composer. Test explicit
A selection, draft and conversation through detach, collapse, switch to synthetic
B and reopen. Require A attribution or policy revocation with removal, no B text
and no preview in another profile. Direct chat dialog test remains unresolved.

# 0.2-mock / versionCode 2

Gradle 8.9 assembleDebug and testDebugUnitTest exited 0 with the same pinned tools
and command below. 10 XML tests passed with no skips (4 navigation, 3 profile,
2 rendering and 1 MainActivity Robolectric API 35 test). EntryTest opens the
bottom controls, selects an own model and verifies it survives recreation with
a changed chat preference. It seeds that preference through storage. Direct
interaction with the chat dialog reached AppNotIdleException under Robolectric
twice, including manual clock advancement. Chat dialog operation is unverified.
No device or emulator WebView run. Chromium checks passed for source and APK
assets including original compilation, reuse of unchanged slots and Feder text.
Private debug APK 22622816 bytes, v2 signature verified, SHA-256
31c42ff8101295e0cefdd469201c21b76dcf73ac9a033cdbf33ba4c2207230da.

# Historical 0.1-mock debug build

The SDK Manager installed platforms;android-35 revision 2 and build-tools;34.0.0
after explicit approval of android-sdk-license for those two packages only.
Official commandlinetools-linux-11479570_latest.zip verified against Google
repository metadata, local SHA-256
9673a4b9bdfc49a26022b047af0b8a91da74ed951ffd7dbe04181bce36980e6d.

With the pinned tools below, from android:

    timeout 300 gradle -Pkotlin.compiler.execution.strategy=in-process --no-daemon --max-workers=2 --console=plain :app:assembleDebug :app:testDebugUnitTest
    python tests/apk_routes.py

Gradle exit 0 in 1m46s after qualifying the mutable tab title in WebView callbacks.
NavigationTest XML reports four tests, zero failures, errors or skips. Chromium
checks passed both directly and using the three byte-matched assets extracted
from the APK. Set CHROMIUM to the Chromium executable and install Python Playwright.
No Android emulator or physical-device test. No WebView runtime acceptance yet.

Private local artifact app/build/outputs/apk/debug/app-debug.apk, 22407284 bytes.
aapt confirms dev.harwbrowse 0.1-mock, debug enabled. apksigner verifies v2.
SHA-256 7b498d0f16e61538949ba5804e24c28aafa4d95dc68a4eb527a139531b9895f7
identifies this build only. No APK or signing key in source control.

## Historical first attempt at b11cdeee

Private project-local toolchain under harwbrowse-android/.toolchain, outside
android. No global install. Gradle user home, Android user home and SDK root
are local. System Java 21 runtime lacked javac. Verified SHA-256 before use:

- Temurin JDK 17.0.21.1+2 Linux x64, OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz
  0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4
  (Adoptium API package checksum and official temurin17-binaries release)
- https://downloads.gradle.org/distributions/gradle-8.9-bin.zip
  d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab
  (services.gradle.org distribution checksum)

Required SDK archives from Google repository2-3.xml, SHA-1 metadata only,
not installed or locally verified:

- platform-35_r02.zip 0bb560a90a7a2cbd0dd8348224d518b638fe7949
- build-tools_r34-linux.zip d6d58e0c6925a9e4d9a541e84cd1f405c2f9d2a9

From android with Gradle 8.9 on PATH and JAVA_HOME set to the JDK:

    timeout 300 gradle --no-daemon --max-workers=2 --console=plain :app:assembleDebug :app:testDebugUnitTest

Initial plugin resolution failure resolved by using the current per-process
HTTPS proxy port and system Java CA store. Final exit 1 after 2m19s.
Android Gradle Plugin 8.7.3 could not resolve dependencies of
:app:compileDebugJavaWithJavac because the SDK license was not accepted
for build-tools;34.0.0 and platforms;android-35. No license accepted on
the user's behalf. Resume with an authorized SDK containing these packages.
No Kotlin compilation, APK, device run or Android test result. There are
no JVM test sources in this revision, so NO-SOURCE would not prove correctness.
Existing synthetic Chromium checks remain separate.
