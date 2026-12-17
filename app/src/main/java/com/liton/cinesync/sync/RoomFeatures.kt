package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.ConnectionStatus
import kotlinx.serialization.Serializable
import java.net.URI

const val CHAT_TEXT_LIMIT = 2_000
const val QUEUE_LIMIT = 50
val CHAT_REACTIONS = listOf("❤️", "😂", "👍", "😮", "😢", "🔥")

data class ChatReply(val id: String, val text: String, val name: String)
data class ChatNotice(val id: String, val name: String, val text: String)

@Serializable
data class QueueItem(val id: String, val url: String, val title: String, val addedBy: String)

/** Delivery acknowledgement is monotonic, including snapshots arriving after retries. */
fun ChatDelivery.advanceTo(next: ChatDelivery): ChatDelivery = when {
    this == ChatDelivery.SEEN || next == ChatDelivery.SEEN -> ChatDelivery.SEEN
    this == ChatDelivery.DELIVERED || next == ChatDelivery.DELIVERED -> ChatDelivery.DELIVERED
    this == ChatDelivery.SENT && next in setOf(ChatDelivery.SENDING, ChatDelivery.FAILED) -> this
    else -> next
}

fun validVideoUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    value.length <= 4096 && uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank()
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
