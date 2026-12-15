package com.liton.cinesync.sync.signaling

import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.sync.SyncMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ERROR }

sealed interface RoomEvent {
    data class Message(val message: SyncMessage) : RoomEvent
    data class ChatHistory(val messages: List<SyncMessage>) : RoomEvent
    data class PartnerPresence(val present: Boolean) : RoomEvent
    data class Status(val status: ConnectionStatus, val detail: String? = null) : RoomEvent
    data class Failed(val reason: String) : RoomEvent
}

sealed interface RoomRole { data object Host : RoomRole; data object Guest : RoomRole }

/**
 * Transport abstraction. v1 ships a local in-memory implementation that works
 * over the same Wi-Fi/hotspot via a small HTTP relay on the host device, and the
 * interface is shaped so a firebase/webrtc implementation drops in unchanged.
 */
interface RoomTransport {
    val status: StateFlow<ConnectionStatus>
    val partner: StateFlow<PartnerInfo?>

    suspend fun openAsHost(code: String): Result<Unit>
    suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit>
    suspend fun send(message: SyncMessage)
    fun events(): Flow<RoomEvent>
    fun close()
}

data class PartnerInfo(
    val id: String,
    val name: String,
    val role: RoomRole,
    val state: PlayerState = PlayerState(),
)
