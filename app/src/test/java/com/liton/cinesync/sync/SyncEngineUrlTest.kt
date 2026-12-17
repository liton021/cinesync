package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.sync.signaling.PartnerInfo
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The link-sync guarantee: a page picked on one phone becomes room content on
 * the other phone, whether it is picked while that phone is watching or before
 * it ever joined.
 */
class SyncEngineUrlTest {

    private class FakePlayer : PlayerHost {
        // The engine writes from its own dispatcher while the test reads.
        val commands = CopyOnWriteArrayList<PlayerCommand>()
        val loads = CopyOnWriteArrayList<String>()
        override fun send(command: PlayerCommand) { commands += command }
        override fun load(url: String) { loads += url }
        fun lastSeek(): PlayerCommand.SeekTo? = commands.filterIsInstance<PlayerCommand.SeekTo>().lastOrNull()
    }

    private class FakeTransport : RoomTransport {
        private val _status = MutableStateFlow(ConnectionStatus.CONNECTED)
        override val status: StateFlow<ConnectionStatus> = _status.asStateFlow()
        private val _partner = MutableStateFlow<PartnerInfo?>(null)
        override val partner: StateFlow<PartnerInfo?> = _partner.asStateFlow()
        // Replay, not a plain buffer: the engine subscribes after create/join
        // returns, and a message delivered in between must not be dropped.
        private val events = MutableSharedFlow<RoomEvent>(replay = 64)
        override suspend fun openAsHost(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit> = Result.success(Unit)
        override suspend fun send(message: SyncMessage) { sent += message }
        override fun events(): Flow<RoomEvent> = events.asSharedFlow()
        override fun close() { _status.value = ConnectionStatus.DISCONNECTED }

        // Written from the engine's dispatcher, read from the test thread.
        val sent = java.util.Collections.synchronizedList(mutableListOf<SyncMessage>())
        suspend fun deliver(message: SyncMessage) { events.emit(RoomEvent.Message(message)) }
    }

    private fun message(
        from: String,
        type: MessageType,
        payload: Payload = Payload(),
        id: String = "m",
    ) = SyncMessage(id = id, from = from, type = type, roomTs = 0L, payload = payload)

    private fun urlMessage(payloadUrl: String, from: String = "partner") =
        message(from, MessageType.URL, Payload(url = payloadUrl))

    private class Rig {
        val player = FakePlayer()
        val transport = FakeTransport()
        val scope = CoroutineScope(Dispatchers.Default)
        val engine = SyncEngine(
            player = player,
            transport = transport,
            scope = scope,
            participantId = "me",
            displayName = "Me",
            now = { 0L },
        )
    }

    /** Waits for a value produced by a concurrent collector. */
    private suspend fun <T> eventually(probe: () -> T?): T {
        val deadline = System.currentTimeMillis() + 5_000
        var last: T? = null
        while (System.currentTimeMillis() < deadline) {
            last = probe()
            if (last != null) return last
            delay(20)
        }
        throw AssertionError("timed out waiting; last was $last")
    }

    @Test
    fun remoteUrlBecomesRoomContentAndLoadsIt() = runBlocking {
        val rig = Rig()
        rig.engine.createRoom("ABCDEF")
        rig.transport.deliver(urlMessage("https://example.com/watch?v=1"))

        eventually { rig.engine.state.value.contentUrl }
        assertEquals("https://example.com/watch?v=1", rig.engine.state.value.contentUrl)
        assertEquals(listOf("https://example.com/watch?v=1"), rig.player.loads)
        assertEquals("Partner opened a video", eventually { rig.engine.state.value.actionHint })
    }

    @Test
    fun unvalidatedRemoteUrlIsIgnored() = runBlocking {
        val rig = Rig()
        rig.engine.createRoom("ABCDEF")
        rig.transport.deliver(urlMessage("javascript:alert(1)"))

        // Let the collector run; nothing should load.
        delay(300)
        assertNull(rig.engine.state.value.contentUrl)
        assertTrue(rig.player.loads.isEmpty())
    }

    @Test
    fun stateReplyCarriesUrlForLateJoiner() = runBlocking {
        val rig = Rig()
        rig.engine.joinRoom("ABCDEF")
        assertNull(rig.engine.state.value.contentUrl)

        rig.transport.deliver(
            message(
                "partner",
                MessageType.STATE,
                Payload(pos = 60_000, playing = true, url = "https://late.example/v"),
                id = "state",
            )
        )
        eventually { rig.player.lastSeek() }
        assertEquals("https://late.example/v", rig.engine.state.value.contentUrl)
        assertEquals(listOf("https://late.example/v"), rig.player.loads)
        assertEquals(60_000L, rig.player.lastSeek()?.positionMs)
        assertTrue(rig.player.lastSeek()?.resumePlaying == true)
    }

    @Test
    fun helloPushesStateIncludingUrl() = runBlocking {
        val rig = Rig()
        rig.engine.createRoom("ABCDEF")
        rig.engine.loadUrl("https://host.example/movie")
        assertEquals("https://host.example/movie", rig.engine.state.value.contentUrl)
        rig.engine.setPlayerState(PlayerState(hooked = true, positionMs = 0L))

        // A partner joins later: the host pushes its own state on HELLO.
        rig.transport.deliver(message("partner", MessageType.HELLO, Payload(name = "Guest"), id = "hello"))
        eventually { rig.transport.sent.firstOrNull { it.type == MessageType.STATE } }
        val pushed = rig.transport.sent.last { it.type == MessageType.STATE }
        assertEquals("https://host.example/movie", pushed.payload.url)
        assertEquals(0L, pushed.payload.pos)

        // A repeat of the page already showing never reloads it.
        val loadsBefore = rig.player.loads.size
        rig.transport.deliver(
            message(
                "partner",
                MessageType.STATE,
                Payload(pos = 0, playing = false, url = "https://host.example/movie"),
                id = "same",
            )
        )
        delay(300)
        assertEquals(loadsBefore, rig.player.loads.size)
    }

    @Test
    fun localPickDoesNotReadAsPartnerToast() = runBlocking {
        val rig = Rig()
        rig.engine.createRoom("ABCDEF")
        rig.engine.loadUrl("https://mine.example/v")
        assertEquals("https://mine.example/v", rig.engine.state.value.contentUrl)
        assertNull(rig.engine.state.value.toast)
    }
}
