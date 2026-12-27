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

## Document-scoped activation

On a normal, foreground, successfully committed HTTPS page with a verified
certificate, the user explicitly enables either Autofill or Passkeys from the
browser menu. Private and fixture pages do not receive this authority. The
broker rechecks the exact origin and one-shot native action. An activation is
not a credential request or permission to authenticate a particular RP.

- Autofill: native WebView virtual form structures and native `autofill()` are
  forwarded only for the activated document to Android's selected service.
  WebView supplies its frame/domain metadata; HarwBrowse never constructs
  synthetic form origins or inspects the credential values. A provider may
  warn or refuse an unrecognized browser. The user taps the relevant field.
- Passkeys: on API 34+ and supported WebView, enable WebAuthn browser mode.
  The platform and credential provider retain origin/RP and package/signature
  checks. The browser does not emulate WebAuthn, extract private keys, borrow
  another browser identity or bypass a provider's privileged caller list.
- Navigation, tab detachment, explicit revocation and disposal clear the
  activation; native Android provider UI may temporarily pause the Activity
  without losing that same-document activation. New navigation never inherits
  it. Translation is suspended while a credential route is active; enabling
  credential support retires the translation bridge. A new review is required
  after credentials are revoked and the document is reopened.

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
separate future integration/qualification tasks.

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
