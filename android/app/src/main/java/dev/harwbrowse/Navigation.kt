package dev.harwbrowse

import java.net.URI
import java.util.Locale

// Syntax only. Never resolve a hostname here. Reject ambiguous input before
// handing it to Chromium, including escaped and non-ASCII authorities.
internal fun directOrigin(value: String): String? = runCatching {
    val uri = URI(value)
    require(uri.scheme.equals("https", true))
    val authority = requireNotNull(uri.rawAuthority)
    require(authority.all { it.code in 33..126 && it !in "%@\\" })
    val host = requireNotNull(uri.host).lowercase(Locale.ROOT)
    val name = host.trimEnd('.')
    require(name.isNotEmpty() && name != "onion" && !name.endsWith(".onion"))
    require(uri.port == -1 || uri.port in 1..65535)
    val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
    "https://$host$port"
}.getOrNull()

internal fun allowsNavigation(demo: Boolean, value: String): Boolean =
    if (demo) value.startsWith("https://fixture.invalid/#") && directOrigin(value) == "https://fixture.invalid"
    else directOrigin(value) != null

internal fun permitsResource(demo: Boolean, value: String): Boolean =
    value.startsWith("data:", true) || value.startsWith("blob:", true) ||
        (!demo && directOrigin(value) != null)
