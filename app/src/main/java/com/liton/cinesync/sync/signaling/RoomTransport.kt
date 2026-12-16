package com.liton.cinesync.sync.signaling

import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.sync.SyncMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ERROR }

/** Playback state kept per room so an empty room can be resumed later. */
@Serializable
data class SavedRoomState(
    val url: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val paused: Boolean = true,
    val rate: Float = 1f,
    val updatedAtMs: Long = 0L,
)

sealed interface RoomEvent {
    data class Message(val message: SyncMessage) : RoomEvent
    data class ChatHistory(
        val messages: List<SyncMessage>,
        val delivery: Map<String, ChatDelivery> = emptyMap(),
    ) : RoomEvent
    data class ChatStatus(val messageId: String, val delivery: ChatDelivery) : RoomEvent
    data class PartnerPresence(val present: Boolean) : RoomEvent
    data class Status(val status: ConnectionStatus, val detail: String? = null) : RoomEvent
    data class Failed(val reason: String) : RoomEvent
}

sealed interface RoomRole { data object Host : RoomRole; data object Guest : RoomRole }

/** Room relay, with a single-device fallback for builds without Firebase config. */
interface RoomTransport {
    val status: StateFlow<ConnectionStatus>
    val partner: StateFlow<PartnerInfo?>
    val roomRole: RoomRole? get() = null

    suspend fun openAsHost(code: String): Result<Unit>
    suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit>
    suspend fun send(message: SyncMessage)

    /** Returns true once the relay has persisted the chat message. */
    suspend fun sendChat(message: SyncMessage): Boolean {
        send(message)
        return true
    }

    /** Last saved playback state for the room, if any. */
    suspend fun loadRoomState(): SavedRoomState? = null

    /** Persists playback state immediately; the relay may queue the write. */
    fun saveRoomState(state: SavedRoomState) {}

    fun events(): Flow<RoomEvent>
    fun close()
}

data class PartnerInfo(
    val id: String,
    val name: String,
    val role: RoomRole,
    val state: PlayerState = PlayerState(),
)
