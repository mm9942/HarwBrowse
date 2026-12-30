# Native browser credentials

HarwBrowse delegates credentials to Android and the chosen credential provider,
never to an LLM, Harwness, a website script bridge or browser memory. Android
owns the user choice (e.g. Proton Pass, Google Password Manager or another
installed provider). The Browser menu, searchable settings and privacy settings
lead to one Passkeys and Autofill screen with real framework capability status.
The Android settings action opens a system-only resolved account settings
activity (with system settings fallback), without a URL, provider identifier,
package enrollment, credential or account data. OEMs may require finding
the password/passkey setting inside Android. The platform status does not
claim a particular password manager has approved this browser.

## Default-on, document-scoped native support

On an eligible normal, foreground, successfully committed HTTPS page with a
verified certificate, Autofill and passkeys are independently enabled by
default. Each has a persistent opt-out in the browser settings. Private and
fixture pages do not receive this authority. Missing platform support does not
implicitly enable another credential route.

- Autofill: native WebView virtual form structures and native `autofill()` are
  forwarded only for the current document to Android's selected service.
  WebView supplies frame/domain metadata; HarwBrowse never constructs synthetic
  form origins or inspects credential values. A provider can warn or refuse an
  unrecognized browser. The user selects an actual credential in Android.
- Passkeys: on API 34+ and supported WebView, enable WebAuthn browser mode.
  The platform and credential provider retain origin/RP and package/signature
  checks. The browser does not emulate WebAuthn, extract private keys, borrow
  another browser identity or bypass a provider's privileged caller list.
- Navigation, detachment, explicit opt-out and disposal revoke document
  activation and the previous Android autofill session. A native credential
  selection UI may temporarily obscure the activity; a late fill on a hidden
  window or different document is not admitted. Translation suspends native
  credential support before IR capture, and does not receive form data.

## Normal website sessions

The normal WebView profile owns first-party cookies and site storage. Cookie
acceptance is on by default and the explicit opt-out persists. The application
queues a coalesced off-main-thread `CookieManager.flush()` after completed
normal-page navigation and Activity stop, and flushes an explicit normal-cookie
clear before reporting completion. It does not read or reissue cookie values,
alter HttpOnly/SameSite, extend expiry or bypass server revocation. A server may
expire a session-only cookie; immediate process termination prior to durability
can also lose recent data. Private profiles use separate native stores and are
retired independently of normal-profile durability.

## Provider qualification is separate

Android's [privileged app guidance](https://developer.android.com/identity/sign-in/privileged-apps)
requires credential provider authorization when a browser acts for a website;
Google Password Manager requires its own approval. [Proton Pass setup](https://proton.me/support/pass-setup-android)
and [passkey documentation](https://proton.me/support/pass-use-passkeys)
explain the system provider choice. HarwBrowse cannot grant itself that provider
approval. Do not mark this as confirmed Proton/Google compatibility until a
real device tests the actual signed package `dev.harwbrowse` with selected
provider, explicit login, refusal, cancellation and cross-origin navigation.
Provider approval must use HarwBrowse's own release certificate, not a copied
browser identity. Default browser URL handling and provider registration are
separate integration/qualification tasks.

As of 28 December 2026, the signed package `dev.harwbrowse` and release
certificate fingerprint `89:41:65:0B:5E:CC:53:C7:FE:BD:73:AE:28:13:E3:4B:18:6F:4A:A1:91:55:1A:CD:F1:15:A2:0C:1B:2C:56:ED` were absent
from [Google's privileged browser list](https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json)
and Proton's [main bundled list](https://github.com/protonpass/android-pass/blob/main/pass/browser-allowlist/impl/src/main/res/raw/passkey_privileged_browsers_allowlist.json)
and [F-Droid resource](https://github.com/protonpass/android-pass/blob/main/app/src/fdroid/res/raw/passkey_privileged_browsers_allowlist.json).
The certificate fingerprint is public metadata, never a private signing key.
No provider admission application has been submitted. Google's
[request form](https://developer.android.com/identity/sign-in/privileged-apps)
requires a downloadable signed app, organization contact details, privacy policy
and terms, and accurate privacy/security practices. A separate Proton review
must use its actual provider requirements. An application is not approval.

Before claiming compatibility, verify separately on a signed physical build:
1. Normal cookie-backed login survives a relaunch with a still-valid persistent
   cookie, and explicit clearing / expiry / revocation remains effective.
2. Android settings route reaches password/passkey provider selection or clearly
   displays the general settings fallback; verify password autofill with
   Proton and Google independently.
3. Actual website passkey registration and authentication using each approved
   provider, plus refusal/cancel/cross-origin cases and both opt-out switches.
4. Private profile isolation and no credential data in translation IR or chat.

Source-only regression evidence at `e58227f355c7268036f121095cc71af548ef16d3`:
79 targeted Kotlin/Robolectric tests (including native broker state and
preference round trips, normal cookie policy, privacy/history and chat).
This is not a physical WebView cookie persistence or passkey ceremony test
and was not included in the already delivered Beta 24 APK.

## Historical implementation evidence

44 focused Kotlin unit tests passed (11 credential broker, 19 article policy, 8 isolated-world and 6 visible-plan). No physical device credential or actual provider admission is claimed.


The previous settings route displayed a generic blocked feature although
the broker was already wired, and launched the provider-enrollment intent
without its required package URI. That enrollment intent is for apps that
provide credentials, not browser consumers. See
[AOSP Settings constants](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r2/core/java/android/provider/Settings.java)
and
[AOSP Settings intent routing](https://android.googlesource.com/platform/packages/apps/Settings/+/25d8e56c538/AndroidManifest.xml).
The new route deliberately opens general account settings and only an
OS/system handler; no direct selection or unsupported provider claim.

Stabilization evidence: Compose navigation through the actual searchable settings
failed before the change because the actionable Android row did not exist.
After the source fix the real route passes, alongside system-action fallback,
credential broker and WebView lifecycle regressions. The combined 40 focused
Kotlin/Robolectric tests (12 suites) also cover persistent output-language
selection. No device password-manager or passkey exchange was performed.
