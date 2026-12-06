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

/**
 * v0.1.0 transport: single-device loopback.
 *
 * It opens/closes a room and keeps the SyncEngine and UI fully exercisable, but
 * it does NOT carry messages to another phone. Cross-device sync needs a relay
 * the two devices can both reach; that lands in v0.2.0 (see docs/ROADMAP.md).
 *
 * Deliberately not faked: no synthetic "partner connected" state, so the UI tells
 * the truth about being alone in the room.
 */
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
        // No peer in v0.1.0. Local playback still works; nothing to transmit.
    }

    override fun events(): Flow<RoomEvent> = emptyFlow()

    override fun close() {
        _status.value = ConnectionStatus.DISCONNECTED
        _partner.value = null
    }
}
