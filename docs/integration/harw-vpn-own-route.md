# Harw VPN own-route observation

This is a read-only interface, not a way to start or reconfigure somebody's
VPN. Harw's owner process independently checks the current Android Binder caller,
explicitly configured app rule, signer, package, UID, the actual TUN and
current ready Tor worker, and the freshly resolved applied policy. Responses
are nonce-bound, short-lived observations; they expose neither raw profile
identity nor route commands, credentials or other apps' policies.

The Browser client checks the owner package and current certificate, single
UID/package, Android user and install identity before and after the synchronous
query. No trust-on-first-use or implicit service lookup. A disconnected,
unavailable, stale or denied response does not imply a VPN connection.

The default companion release certificate SHA-256 is
`454a7b9288007b6a4aa01a6b16807b9d2490f3d6358fc6fcf8ad74f8818aa745`.
It was independently checked with Android apksigner on two previous signed
Harw releases: 0.3.15/build 18 and 0.3.19/build 22, package
`dev.harw.mobile`, both verified v2 signatures with the same single signer.
These historical releases are not proof that the new observation service
exists on a particular phone. A replacement signer must be independently
reviewed, not learned from an unverified installed package. The optional
Gradle pin override is intentionally explicit; an empty override disables
owner binding.

The Browser routes and privacy settings may request the app's own route
observation. It expires rather than displaying a stale connected status.
The existing direct HTTPS WebView route is unchanged. **No .onion navigation,
network fail-closed claim, anonymous browsing, VPN start or routing change
is enabled by this diagnostic.** Actual owner APK compilation, installation,
signed service-to-client device handshake and leak-resistant egress
integration remain to be verified.
