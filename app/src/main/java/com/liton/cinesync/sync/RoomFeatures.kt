package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.ConnectionStatus
import kotlinx.serialization.Serializable
import java.net.URI

const val CHAT_TEXT_LIMIT = 2_000
const val QUEUE_LIMIT = 50
val CHAT_REACTIONS = listOf("❤️", "😂", "👍", "😮", "😢", "🔥")
val LIVE_REACTIONS = listOf("❤️", "😂", "😭", "😱", "😍")

data class ChatReply(val id: String, val text: String, val name: String)
data class ChatNotice(val id: String, val name: String, val text: String)
data class LiveReaction(val id: String, val emoji: String, val mine: Boolean, val heart: Boolean)
data class AutoNextCountdown(val item: QueueItem, val secondsLeft: Int)

val CHAT_STICKERS = linkedMapOf(
    "popcorn" to "🍿 Movie time!", "love" to "🥰 Love this", "laugh" to "😂 Can't stop!",
    "cry" to "😭 Pass a tissue", "wow" to "🤯 Plot twist!", "heartbreak" to "💔 My heart…",
)

@Serializable
data class QueueItem(val id: String, val url: String, val title: String, val addedBy: String)

/** Choose from the room's shared queue so both phones see the same list. */
fun randomQueueItem(items: List<QueueItem>, random: kotlin.random.Random = kotlin.random.Random.Default): QueueItem? =
    items.takeIf { it.isNotEmpty() }?.let { it[random.nextInt(it.size)] }

/** Delivery acknowledgement is monotonic, including snapshots arriving after retries. */
fun ChatDelivery.advanceTo(next: ChatDelivery): ChatDelivery = when {
    this == ChatDelivery.SEEN || next == ChatDelivery.SEEN -> ChatDelivery.SEEN
    this == ChatDelivery.DELIVERED || next == ChatDelivery.DELIVERED -> ChatDelivery.DELIVERED
    this == ChatDelivery.SENT && next in setOf(ChatDelivery.SENDING, ChatDelivery.FAILED) -> this
    else -> next
}

fun validVideoUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    value.length <= 4096 && uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null
}.getOrDefault(false)

fun roomConnectionLabel(status: ConnectionStatus, networkAvailable: Boolean, present: Boolean, name: String?): String = when {
    !networkAvailable -> "Your phone is offline"
    status == ConnectionStatus.ERROR -> "Room connection failed"
    status == ConnectionStatus.CONNECTING -> "Connecting to room…"
    status == ConnectionStatus.RECONNECTING -> "Reconnecting to room…"
    status == ConnectionStatus.DISCONNECTED -> "Room disconnected"
    present -> "Connected to ${name ?: "partner"}"
    name != null -> "$name is away"
    else -> "Connected · Waiting for partner"
}

/** Only direct GIF hosts are accepted; they are loaded as images in chat, never as pages. */
fun supportedGifUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    val host = uri.host?.lowercase().orEmpty()
    val path = uri.path?.lowercase().orEmpty()
    value.length <= 1500 && uri.scheme.equals("https", true) && uri.userInfo == null && uri.port == -1 &&
        (path.endsWith(".gif") || path.endsWith(".webp")) &&
        listOf("media.giphy.com", "media0.giphy.com", "media1.giphy.com", "media2.giphy.com",
            "media3.giphy.com", "media4.giphy.com", "i.giphy.com", "media.tenor.com", "c.tenor.com")
            .contains(host)
}.getOrDefault(false)

fun nextQueueItemAfter(items: List<QueueItem>, currentUrl: String?) = items.firstOrNull { it.url != currentUrl }

fun sharedVideoLink(text: String): String? = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    .findAll(text.take(8192)).map { it.value.trimEnd('.', ',', '!', '।') }.firstOrNull(::validVideoUrl)
