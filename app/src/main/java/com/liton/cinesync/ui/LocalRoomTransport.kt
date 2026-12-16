package com.liton.cinesync.ui

import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.sync.signaling.PartnerInfo
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Single-device fallback; never claims that a chat reached a server or partner. */
class LocalRoomTransport : RoomTransport {

    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    override val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _partner = MutableStateFlow<PartnerInfo?>(null)
    override val partner: StateFlow<PartnerInfo?> = _partner.asStateFlow()

    override suspend fun openAsHost(code: String): Result<Unit> {
        _status.value = ConnectionStatus.CONNECTED
        return Result.success(Unit)
    }

    override suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit> {
        _status.value = ConnectionStatus.CONNECTED
        return Result.success(Unit)
    }

    override suspend fun send(message: SyncMessage) {
        // A relay is not configured in this build.
    }

    override suspend fun sendChat(message: SyncMessage): Boolean = false

    override fun events(): Flow<RoomEvent> = emptyFlow()

    override fun close() {
        _status.value = ConnectionStatus.DISCONNECTED
        _partner.value = null
    }
}
