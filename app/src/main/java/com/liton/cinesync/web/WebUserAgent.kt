package com.liton.cinesync.web

private val WEBVIEW_MARKER = Regex(""";\s*wv(?=[);])""")
private val LEGACY_VERSION = Regex("""\s*Version/4\.0(?=\s|$)""")
private val EXTRA_SPACE = Regex("""\s{2,}""")

/**
 * Android WebView advertises "wv" and "Version/4.0" by default, which some
 * mobile video sites reject as an unsupported browser. Keep the installed
 * Chromium version and device details, but present the standard Chrome mobile
 * User-Agent shape those sites expect.
 */
internal fun cleanWebUserAgent(defaultUserAgent: String): String =
    defaultUserAgent
        .replace(WEBVIEW_MARKER, "")
        .replace(LEGACY_VERSION, "")
        .replace(EXTRA_SPACE, " ")
        .trim()
