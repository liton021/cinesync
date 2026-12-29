package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.PartnerInfo
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomRole
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.sync.signaling.SavedRoomState
import com.liton.cinesync.ui.LocalRoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoomPersistenceTest {
    private class Player : PlayerHost {
        val loads = mutableListOf<String>()
        val commands = mutableListOf<PlayerCommand>()
        override fun load(url: String) { loads += url }
        override fun send(command: PlayerCommand) { commands += command }
    }
    private class Relay : RoomTransport by LocalRoomTransport() {
        val inbox = MutableSharedFlow<RoomEvent>()
        var saved: SavedRoomState? = null
        val saves = mutableListOf<SavedRoomState>()
        override val partner = MutableStateFlow<PartnerInfo?>(null)
        override var roomRole: RoomRole? = null
        override fun events() = inbox
        override suspend fun loadRoomState() = saved
        override fun saveRoomState(state: SavedRoomState) { saved = state; saves += state }
    }

    private val saved = SavedRoomState("https://example.com/movie", 600_000L, 1_800_000L, paused = false)

    @Test fun emptyRoomRestoresItsLinkAndTimePausedAfterMetadataArrives() = runTest {
        val player = Player()
        val relay = Relay().apply { saved = this@RoomPersistenceTest.saved }
        val engine = SyncEngine(player, relay, backgroundScope, now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF")
        assertEquals(listOf(saved.url), player.loads)
        assertEquals(600_000L, engine.state.value.localPlayer.positionMs)
        assertTrue(engine.state.value.localPlayer.paused)
        engine.setPlayerState(PlayerState(hooked = true))
        assertTrue(player.commands.isEmpty())
        engine.setPlayerState(PlayerState(hooked = true, durationMs = saved.durationMs, paused = false))
        assertEquals(PlayerCommand.SeekTo(600_000L, false), player.commands.last())
        engine.checkpoint()
        assertTrue(relay.saves.isEmpty())
        advanceTimeBy(1_100)
        engine.setPlayerState(PlayerState(hooked = true, durationMs = saved.durationMs))
        assertEquals(2, player.commands.size)
        engine.setPlayerState(PlayerState(hooked = true, durationMs = saved.durationMs, positionMs = 600_000L))
        engine.checkpoint()
        assertEquals(600_000L, relay.saved?.positionMs)
        assertEquals(true, relay.saved?.paused)
    }

    @Test fun controlsPeriodicCheckpointAndLeavingKeepTheLastActualPosition() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player(), relay, backgroundScope, now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF")
        engine.loadUrl(saved.url)
        assertEquals(saved.url, relay.saved?.url)
        engine.setPlayerState(PlayerState(hooked = true, positionMs = 60_000, durationMs = saved.durationMs))
        engine.onLocalSeek(300_000L, resume = true)
        assertEquals(300_000L, relay.saved?.positionMs)
        assertEquals(false, relay.saved?.paused)
        runCurrent()
        advanceTimeBy(4_900)
        engine.setPlayerState(PlayerState(hooked = true, positionMs = 304_900, durationMs = saved.durationMs, paused = false))
        advanceTimeBy(101)
        assertEquals(305_000L, relay.saved?.positionMs)
        engine.onLocalPause(305_100L)
        engine.leave()
        assertEquals(305_100L, relay.saved?.positionMs)
        assertEquals(true, relay.saved?.paused)
    }

    @Test fun returningCreatorAdoptsTheActiveGuestsLiveStateInsteadOfResettingThem() = runTest {
        val player = Player()
        val relay = Relay().apply {
            saved = this@RoomPersistenceTest.saved
            roomRole = RoomRole.Host
            partner.value = PartnerInfo("guest", "Sam", RoomRole.Guest)
        }
        val engine = SyncEngine(player, relay, backgroundScope, "host", now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF")
        assertEquals(RoomRole.Host, engine.state.value.roomRole)
        runCurrent()
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "state", from = "guest", type = MessageType.STATE, roomTs = 0L,
            payload = Payload(url = saved.url, pos = 800_000L, playing = true))))
        runCurrent()
        assertEquals(PlayerCommand.SeekTo(800_000L, true), player.commands.last())
        assertFalse(engine.state.value.localPlayer.paused)
        assertTrue(relay.saves.isEmpty())
    }

    @Test fun aLiveReplyAndAUserControlSupersedeAnUnfinishedRestore() = runTest {
        val player = Player()
        val relay = Relay().apply { saved = this@RoomPersistenceTest.saved }
        val engine = SyncEngine(player, relay, backgroundScope, "guest", now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF")
        runCurrent()
        engine.setPlayerState(PlayerState(hooked = true, durationMs = saved.durationMs))
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "state", from = "host", type = MessageType.STATE, roomTs = 0L,
            payload = Payload(url = saved.url, pos = 720_000L, playing = true))))
        runCurrent()
        assertEquals(PlayerCommand.SeekTo(720_000L, true), player.commands.last())
        engine.onLocalPause(720_000L)
        advanceTimeBy(2_000)
        engine.setPlayerState(PlayerState(hooked = true, positionMs = 720_000L, durationMs = saved.durationMs))
        assertEquals(PlayerCommand.Pause, player.commands.last())
        assertTrue(engine.state.value.localPlayer.paused)
    }

    @Test fun openingAnotherRoomNeverReusesThePreviousRoomsRestore() = runTest {
        val player = Player()
        val relay = Relay().apply { saved = this@RoomPersistenceTest.saved }
        val engine = SyncEngine(player, relay, backgroundScope, now = { 0L })
        engine.joinRoom("ABCDEF")
        engine.leave()
        relay.saved = null
        engine.createRoom("GHJKMN")
        engine.setPlayerState(PlayerState(hooked = true, durationMs = 100_000L))
        assertNull(engine.state.value.contentUrl)
        assertTrue(player.commands.isEmpty())
    }

    @Test fun notificationEntryNeverAutoplaysSavedOrLivePlaybackUntilPlayIsChosen() = runTest {
        val player = Player()
        val relay = Relay().apply {
            saved = this@RoomPersistenceTest.saved
            partner.value = PartnerInfo("host", "Sam", RoomRole.Host)
        }
        val engine = SyncEngine(player, relay, backgroundScope, "guest", now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF", startPaused = true)
        runCurrent()
        assertTrue(engine.state.value.manualResume)
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "live", from = "host", type = MessageType.STATE, roomTs = 0L,
            payload = Payload(url = saved.url, pos = 800_000L, playing = true))))
        engine.setPlayerState(PlayerState(hooked = true, paused = false, durationMs = saved.durationMs))
        assertEquals(PlayerCommand.Pause, player.commands.last())
        assertTrue(engine.state.value.manualResume)
        engine.setPlayerState(PlayerState(hooked = true, paused = true, durationMs = saved.durationMs))
        engine.togglePlayback()
        assertFalse(engine.state.value.manualResume)
        assertTrue(player.commands.any { it is PlayerCommand.PlayAt })
    }
}
