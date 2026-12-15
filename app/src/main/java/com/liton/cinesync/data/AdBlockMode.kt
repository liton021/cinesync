package com.liton.cinesync.data

/**
 * How much ad/tracker filtering Cinesync applies to its WebViews.
 *
 * The modes are deliberately additive: [BUILT_IN] filters on-device against a
 * bundled host list, [DNS] resolves through AdGuard DNS-over-HTTPS, and [BOTH]
 * does the two together. Nothing here changes the phone's system DNS.
 */
enum class AdBlockMode(val id: String, val label: String, val blurb: String) {

    OFF(
        id = "off",
        label = "Off",
        blurb = "Load pages without filtering.",
    ),

    BUILT_IN(
        id = "builtin",
        label = "Built-in",
        blurb = "Block known ad and tracker domains on this device.",
    ),

    DNS(
        id = "dns",
        label = "DNS",
        blurb = "Send lookups to AdGuard DNS over HTTPS.",
    ),

    BOTH(
        id = "both",
        label = "Both",
        blurb = "Use the built-in list and AdGuard DNS.",
    );

    /** True when the bundled host list should be consulted for subresource loads. */
    val filtersBuiltIn: Boolean get() = this == BUILT_IN || this == BOTH

    /** True when the loopback DoH proxy should be pointed at by the WebViews. */
    val usesDoh: Boolean get() = this == DNS || this == BOTH

    companion object {
        fun fromId(id: String?): AdBlockMode =
            entries.firstOrNull { it.id == id } ?: OFF
    }
}
