# HarwBrowse Android · Browser, Privacy and Security v1

Implementation map against fd66eabe and the Harw presentation contracts at
1cbdca44. This is a staged design. Only the first column describes current code.
No production security, anonymity or credential compatibility certification.

| Domain | Android 0.2 mock | System WebView next gate | RendererLab or other engine |
|---|---|---|---|
| Page | Live HTTPS WebView, user controls, external SurfaceOnly | commit-aware address, renderer-loss recovery, capability probes | embed only after origin, sandbox and WPT parity |
| Compiler | VisibleSlots only in local demo | same, no live capture without separate approval | typed graph deltas on owned fixtures |
| Login | No custom integration | OS picker, verified browser privileges and provider matrix | require independently verified origin binding |
| Storage | shared default engine store, local preview preferences | isolated profiles and verified clear receipts | separate partition implementation and tests |
| Routing | ordinary OS network only | deny unsupported routes, prove isolation before enablement | owned synthetic transport only |
| Extensions | none | narrow signed declarative rules only | separately evaluate a standards-capable host |
| Settings | model dialog and simulated UIA | complete typed catalogue with support explanations | consume same capability contract |

Critical gaps now: Navigation.kt accepts HTTPS syntax including onion hostnames.
Do not use this build for onion or sensitive sessions. It has no onion DNS guard,
no private profile, no permanent trusted origin strip and no per-site JS control.
JavaScript runs in normal WebViews. File/content access and mixed content are
disabled. External pages have no native bridge. The demo enables its own JS and
blocks network. A successful debug build proves none of the future gates.

## Ownership and threat model

Protect credentials, session cookies, navigation and DNS metadata, page text,
extension grants, account links, memory and screen contents. Treat sites,
iframes, URL intents, downloads, peer suggestions, model output, plugins and
replayed callbacks as hostile. The user controls privileged browser chrome.
A compromised OS or engine is outside application enforcement. Require patched
engines, record supported versions and explain this residual risk.

~~~text
user -> native settings / origin UI -> policy resolver -> engine session -> network gate
                                         |                 |                |
                                         |                 |              OS route
                                         |                 +-> profile storage
                                         +-> OS credential picker <-> verified RP
engine surface -> Website IR -> retain surface -> Chromium layout and events
owned eligible slots -> optional text pass -> fenced literal commit
approved export -> translation controller -> provider owner / Harw companion
native actions -> browser controller OR separately approved Harw dispatcher
~~~

Dependency direction: UI consumes SettingsStore and CapabilityRegistry. Policy
resolver consumes snapshots only. SessionCoordinator owns engine, route and
storage adapters. Credential broker requires live session proof and OS result.
Compiler receives sanitized observations without controller handles. Extensions
receive a closed rule evaluator only. Browser maintenance uses app lifecycle
and durable idempotent jobs where necessary. Harw jobs remain under existing
role/grant and Workbench control. No second inference scheduler or elevation
by model, connection, presentation event, click inside content or group label.

| Abuse | Required defense | Negative acceptance |
|---|---|---|
| Fake address, lookalike or redirect | trusted origin indicator independent of collapsed controls, show scheme, canonical host, port and inspectable ASCII IDN | redirect during prompt revokes grant, page cannot paint browser indicator |
| Hidden iframe or form exfiltration | deny sensitive regions before IR, no page bridge or JS credential shims | synthetic OTP, card, autofill and private frame absent from logs, slots and exports |
| Late model, old profile or peer | exact lease, generation, policy and grant recheck | navigation, cancellation or logout drops return |
| Compromised extension update | signatures, bounded grammar, narrowed grants | modified package and added host remain disabled |
| Crash during erase or VPN loss | durable deletion fence or network kill switch | no stale resurrection, direct fallback or false success |
| Shared device leakage | purge previews, recents, clipboard and notifications by policy | restart and backup inspection show no private records |

## Settings and browser operations

Bottom reveal opens browser controls. Settings opens a dedicated navigable
screen, separate from quick tabs and the full library. Quick groups default on
and can be disabled without deleting groups. Full overview remains accessible.
Loaded cards first, then saved rows. Explicit restore only. No tabs opened by
relaunching settings. Manual pins, names and order override suggestions.

| Screen | Controls and intended feedback |
|---|---|
| Start and appearance | blank or approved start URL on explicit Home, theme, zoom, text scale, contrast, reduced motion, quick groups |
| Tabs and library | live count, recents retention, grouping and sorting, pin, rename, unload, restore, bookmarks |
| Translation | default German, Original, destination, effort, preview, usage, stop, grant expiry and unavailable reason |
| Memory and chat | per-work opt-in, inspect/forget, export consent, separate UIA selection and pairing revoke |
| Passwords and autofill | current OS capability, provider settings handoff, passkey support per site, no secret viewer |
| Site data and history | first/third-party policy, exceptions, site sizes where supported, search, sort and deletion preview |
| Privacy | retention, fingerprints, profiles, clipboard, backups, preview, telemetry off and export controls |
| Privacy Security | HTTPS, certificate state, Safe Browsing disclosure, JS, site permissions, isolation and route health |
| Extensions | verified packages, effective hosts, update diff, revoke, unsupported capabilities |

~~~text
Key<T> = Home | Appearance | QuickGroups | Retention | Language | ProfileRef |
         ChatRef | MemoryPolicy | Autofill | Passkeys | CookiePolicy |
         Permission(kind) | PrivacyLevel | NetworkRoute | ExtensionGrant
Scope = Global | Profile(id) | Site(profile, exactOrigin) | Document(lease)
Support = Ready(proof, version) | NeedsUserAction(reason) | Unsupported(reason)
Setting<T> = (key, scope, requested, effective, support, lock, revision, owner)
Change<T> = (key, scope, expectedRevision, requested, explicitApproval)
Effect = Applied(revision, effective) | NeedsReload | NeedsRestart |
         Blocked(reason) | Conflict(current) | Partial(done, pending) | Unsupported
~~~

Read capabilities at launch, WebView update, profile change and resume. Never
present a requested preference as effective until callback and verification.
CAS revisions reject stale edits, show both values, require explicit retry.
OS and engine ceilings > locked profile restrictions > scoped exceptions >
profile defaults > global defaults. Site exceptions can narrow, or explicitly
relax unlocked defaults within ceilings. Unknown, expired or conflicting
permissions deny. Prompt shows requesting and top-level origins, reason, duration
and active route. Allow once binds profile, frame, document epoch, action and
expiry. Recheck on use, revoke on navigation, account switch, background as
appropriate, permission changes and renderer death. No wildcard grants.

Standard, Enhanced and Strict are independent of Direct, Tor or verified VPN.
Enhanced suppresses retained previews and cross-site storage where enforceable.
Strict locks JS, extensions, external inference and background egress off by
default. Require distinct destination approval where a policy permits export.
If a requested combination cannot be enforced, block activation and explain.

## Credential and site authority

Use OS-managed Autofill settings and provider selection. Keep browser login,
translation-account authorization and companion pairing distinct. No in-app
vault. Offer Android provider settings only when the OS resolves them. Never
read installed-provider secrets. Android 14+ third-party credential origin
delegation additionally requires privileged caller acceptance by the provider.
An owned site with Digital Asset Links does not establish arbitrary-site support.
Check Android version, WebView feature, RP relationship, app identity and provider
allowlist separately. Reject unavailable combinations. See [privileged apps](https://developer.android.com/identity/sign-in/privileged-apps),
[WebView credentials](https://developer.android.com/identity/sign-in/credential-manager-webview)
and [provider role](https://developer.android.com/identity/sign-in/credential-provider).

Start only on user gesture, authenticated secure origin and verified RP ID.
Bind top-level origin, exact calling frame, expected challenge and lease. Deny
ambiguous frames and cross-origin requests until proven. Let the engine and
platform conduct WebAuthn and return assertions solely to the authorized RP.
On redirect, TLS error, timeout, cancellation or stale provider response abort.
Never project passwords, passkeys, assertions, cookies, OTP, payment, form or
account data into IR, model input, memory, cloud, extensions, analytics or logs.
Test a controlled RP across two OS versions, multiple supported providers,
absent provider, user cancellation, wrong RP, expired session and navigation.

HTTPS only by default. Never continue certificate errors. Block mixed content,
third-party cookies and popups by default. Keep Safe Browsing enabled where
available and disclose network dependencies. Show security state and exceptions
in native UI, keep Strict locked. JS global/profile/site changes affect future
documents only after enforcement before script execution. Stop and recreate
sessions when needed. If early redirect or worker execution cannot be gated,
deny that configuration. With JS disabled, no evaluateJavascript translation
or injection. Use a separately authorized native observation capability or
report unavailable. Keep file and content access disabled and no native bridge.
See [bridge risks](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges)
and [file risks](https://developer.android.com/privacy-and-security/risks/webview-unsafe-file-inclusion).

Camera, microphone, location, notifications and clipboard require gesture, site
and OS grants. Deny unrecognized resources. Block autoplay without interaction.
Constrain file selection to explicitly picked scoped URIs. Downloads require
destination, origin, type and size preview, safe filenames and explicit save.
No auto-open, executable launch, broad storage grant or automatic external intent.
Reject unsafe schemes, unexpected redirects and route-changing handoffs.
WebRTC, sockets, workers and process isolation require affirmative capability
tests. Hiding a settings toggle cannot enforce a network restriction.

## Storage and deletion protocol

~~~text
Profile(id, storageNamespace, privacy, routePartition, policyRevision)
Visit(profile, visitId, url, title, visitedUtc, origin, retention)
Bookmark(profile, id, locator, group, rank, pin)
SiteRule(profile, origin, key, expiry, revision)
SavedTab(profile, id, safeLocator, title, group, rank, lastOpened)
Erase(id, profile, categories, originFilter?, halfOpenUtcRange?, fence, steps)
~~~

Keep URL/title local, strip credentials and fragments, avoid storing sensitive
queries by default. History search and ordering by timestamp, site and frequency.
Distinct normal, private, Tor and companion partitions. Require proven independent
engine storage before enabling private mode. No private history, persistent tabs,
preview, grouping, backup, cloud, crash content or exported hints. Close and
destroy all private state on exit and detect incomplete purge before next use.
See [ProfileStore](https://developer.android.com/reference/androidx/webkit/ProfileStore).

Respect engine Secure, HttpOnly, SameSite and partition keys. First-party allow
or block, third-party default deny, exception only at verified scope. Do not
copy cookie values. Report session lifetime and unsupported granularity. See
[CookieManager](https://developer.android.com/reference/android/webkit/CookieManager).
Deletion choices independently cover history, bookmark, download list vs files,
tab restore, preview, HTTP cache, cookies, WebStorage, service workers, HTTP
auth, permissions, translation cache and opted-in memory. Never delete password
manager data. Site deletion may cover a registrable domain beyond one origin.
Preview the actual radius and require confirmation. Never silently widen a
time/site filter. Unsupported categories remain untouched.

Journal intent, fence new writes, detach active sessions and stop workers,
cancel outstanding jobs, transactionally remove selected local rows, invoke
capability-checked engine deletion and await completion. Verify with controlled
reopen and write probes. Record per-category complete, partial, failed or
unsupported. Resume pending steps after crash before restoring affected sessions.
Engine deletion is not atomic. Keep failed scopes fenced until acknowledged or
retried. No claims of secure flash erasure or logout elsewhere. See
[WebStorageCompat](https://developer.android.com/reference/androidx/webkit/WebStorageCompat).

## Network and companion boundaries

1. Authenticated companion Onion is an app-to-app channel bound to a peer,
   session, audience and connection generation. It never sets browser routing.
2. TorBrowserRoute is a future profile-bound browsing path for real onion
   destinations and separately enabled clearnet exits. Resolve onion names
   only inside the Tor route, never through system DNS, Direct or Tor2web.
3. VerifiedHarwVPN requires actual OS enrollment, matching UID and positive
   tunnel coverage. A generic VPN badge proves neither Tor nor peer identity.
   An onion request on a VPN needs verified Tor handling or must fail closed.
4. Direct denotes no Harw proxy override. The OS may still apply a VPN.
   Model, memory and UIA egress are separately disclosed and authorized.

Pinned [Harwness source ed1c1b50](https://github.com/mm9942/Harwness/tree/ed1c1b50b612fe62fea101429b3510fb17dbb168):
harw-onion/Cargo.toml pins Arti 0.48.0 and separates client, vpn-client and
protected-service. src/client/vpn.rs protects unconnected relay sockets.
harw-onion/src/lib.rs separates transport from node enrollment. harw-vpn
embedded-arti and src/vpn/policy.rs constrain TCP/DNS and per-UID policies.
mobile/rust/Cargo.toml makes android-vpn optional. android_vpn_jni.rs checks
route readiness and bridges relay protection. The mobile Android manifest
guards HarwVpnService with BIND_VPN_SERVICE and a capability resource. Reuse
authorized owner state only after runtime proof. No import of VPN authority,
owner credentials or agent transport into the browser. No Harw runtime tested.

NetworkPolicy(profile, process, storagePartition, route, generation, permittedFlows)
moves Disabled → Preparing → Verified → Active → Quarantined → Closed.
Before any resolution or request, block loads, retire sockets and workers,
install a verified deny-by-default gate, check the new route and only then
create the isolated session. Cancel stale callbacks by generation. Revoke,
bootstrap failure, captive portal, network handoff, app resume or lost tunnel
returns to Quarantined until proof is fresh. Never silently retry Direct.
Show route, peer where applicable, current origin and failure reason separately.

[ProxyController](https://developer.android.com/reference/androidx/webkit/ProxyController)
requires feature detection. Override affects all WebViews in its process,
bypasses can connect directly and completion is asynchronous. No per-tab
guarantee. Do not cohost incompatible routes. A URL callback cannot fence
subresources. Require independently verified process/UID and storage separation
or disable protected browsing. [VpnService](https://developer.android.com/reference/android/net/VpnService)
and the [VPN guide](https://developer.android.com/develop/connectivity/vpn)
require OS consent and revocation handling. Account for one active VPN per
user/profile, foreground notification, TUN lifecycle and protected relay sockets.
Never silently replace an existing VPN.

Acceptance uses owned synthetic destinations, local DNS and traffic counters
outside the app, never real onion crawling. Test no direct attempts for IPv4,
IPv6, DNS and encrypted resolvers, HTTP(S), WebSockets, redirects, subresources,
workers, speculative loads, background sync, downloads, WebRTC/UDP, QUIC/HTTP3,
Safe Browsing, crash/restart and proxy bypass. Inject VPN revoke, bootstrap
timeout, connection switch and captive portal. Require zero unexpected packets
before, during and after transitions. Unknown coverage blocks shipping.
Tor transport does not supply browser fingerprint defenses. Fonts, screen,
storage, timing and logged-in identity can link activities. Explain this before
enablement. See [Tor guidance](https://support.torproject.org/tor-browser/security/using-tor-with-other-browsers/)
and [fingerprinting](https://support.torproject.org/tor-browser/features/fingerprinting-protections/).

## Extension boundary

No general Chrome WebExtension host or store compatibility assumed. First
candidate is a closed declarative content-filter port with bounded rules,
signed packages, pinned publisher identity, schema checks, resource budgets,
explicit install and exact host allowlist. Deny remote code and arbitrary
scripts. No private access, credential fields, raw headers, cookies, process
access, tools, model, memory, UIA or companion authority. Keep isolated storage,
CSP and isolated execution worlds as prerequisites for any later execution.
Reject unsigned updates, rollback and unauthorized permission expansion.
Show host/permission diffs, require renewed approval, support immediate revoke,
purge and a metadata-only audit. Validate malformed packages, rule exhaustion,
scope escalation, restart and emergency disable. Evaluate GeckoView against
[Mozilla extension documentation](https://extensionworkshop.com/documentation/develop/)
and an explicit API-by-API compatibility suite before advertising standards support.

## Staged acceptance ledger

| Stage | User journey and release gate | Required evidence |
|---|---|---|
| 0 Normal browsing | open, redirect, inspect exact origin, back, tab, renderer crash. Block unsupported onion intents before resolution and never promise subresource coverage | navigation unit cases, controlled TLS and DNS captures, device video |
| 1 Management | separate Settings and all tabs, toggle groups, change JS, revoke site, delete one site during writes and restart | effective receipts, migration tests, accessibility screenshots and unaffected control rows |
| 2 Credentials | select OS app, register and cancel on owned RP, verify third-party refusal, revoke mid-flow | OS/provider/engine matrix and redacted zero-secret tests |
| 3 Isolation | open identical hosts in separate normal, private and Tor stores, lose network and revoke VPN | device storage inspection, independent packet traces and crash matrix |
| 4 Extensions | install signed fixture, deny extra origin, reject expanded update and remove | package verification and negative capability suite |
| 5 Experimental | compare controlled layout, hit test, focus, selection, IME, clipping and reflow | RendererLab golden fixtures, WPT subsets and sandbox review |

For every stage retain source commit, engine package/version, OS API, device,
policy snapshot, build hashes, completed test results and explicit unmet gates.
No capability becomes Ready solely because an API exists. This plan does not
activate any new privilege or change the verified 0.2 APK.
