package com.liton.cinesync.push

/** Versioned data-only payload; no URLs, playback commands or arbitrary intents. */
internal data class PushEvent(
    val room: String, val kind: String, val event: String, val sender: String,
    val name: String, val body: String, val at: Long,
) {
    companion object {
        fun parse(data: Map<String, String>, channel: String, now: Long): PushEvent? {
            if (data["v"] != "1" || data["channel"] != channel) return null
            val room = data["room"]?.takeIf { it.matches(Regex("[A-Z0-9]{4,8}")) } ?: return null
            val kind = data["kind"]?.takeIf { it == "chat" || it == "invite" } ?: return null
            val event = data["event"]?.takeIf { it.startsWith("$kind:") && it.length in 8..256 } ?: return null
            val sender = data["sender"]?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) } ?: return null
            val at = data["at"]?.toLongOrNull() ?: return null
            if (at > now + 60_000L || at < now - if (kind == "invite") 3_600_000L else 86_400_000L) return null
            val body = data["body"]?.take(500)?.takeIf { it.isNotBlank() } ?: return null
            return PushEvent(room, kind, event, sender, data["name"]?.take(40)?.ifBlank { "Partner" } ?: "Partner", body, at)
        }
    }
}
