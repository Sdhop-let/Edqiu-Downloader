package com.ed.edqiu.downloader

import java.net.URI

/** Log-safe representation: retain scheme/host/path for diagnosis; discard userinfo, query and fragment. */
internal fun safeMediaUrlForLog(value: String): String = runCatching {
    val uri = URI(value)
    val scheme = uri.scheme ?: return@runCatching "<invalid-url>"
    val host = uri.host ?: return@runCatching "<invalid-url>"
    URI(scheme, null, host, uri.port, uri.path, null, null).toASCIIString().take(240)
}.getOrElse { "<invalid-url>" }
