package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.sync.signaling.PartnerInfo
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControlsTest {
    // Two real engines, independent device uptimes and a simulated relay. The
    // WebViews only report when instructed, so taps can outrun a state update.
    private class Phone(test: TestScope, uptimeMs: Long) : PlayerHost, RoomTransport {
        val engine = SyncEngine(this, this, test.backgroundScope, now = { uptimeMs + test.testScheduler.currentTime })
        val commands = mutableListOf<PlayerCommand>()
        val reports = mutableListOf<Payload>()
        override fun send(command: PlayerCommand) { commands += command }
        override fun load(url: String) = Unit

        lateinit var peer: Phone
        var latencyMs = 0L
        var clockReplyDelayMs = 0L
        private val inbox = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 32)
        override val status = MutableStateFlow(ConnectionStatus.CONNECTED)
        override val partner = MutableStateFlow<PartnerInfo?>(null)
        override fun events() = inbox
        override suspend fun openAsHost(code: String) = Result.success(Unit)
        override suspend fun joinAsGuest(code: String, hostAddress: String) = Result.success(Unit)
        override suspend fun send(message: SyncMessage) {
            if (message.type == MessageType.HEARTBEAT) reports += message.payload
            if (message.type == MessageType.CLOCK_REP) delay(clockReplyDelayMs)
            delay(latencyMs)
            peer.inbox.emit(RoomEvent.Message(message))
        }
        override fun close() = Unit
    }

    private class Room(val test: TestScope) {
        val host = Phone(test, 864_000_000L)
        val guest = Phone(test, 3_600_000L)
        val playing = PlayerState(hooked = true, paused = false, positionMs = 120_000L, durationMs = 600_000L)

        suspend fun open() {
            host.peer = guest
            guest.peer = host
            host.engine.createRoom("ABCDEF")
            test.runCurrent()
        }

        suspend fun watchTogether() {
            open()
            guest.engine.joinRoom("ABCDEF")
            test.runCurrent()
            host.engine.loadUrl("https://example.com/movie")
            test.runCurrent()
            host.engine.setPlayerState(playing)
            guest.engine.setPlayerState(playing)
        }
    }

    @Test
    fun sharedBreakAndHeartReachTheOtherScreenWithoutAutoplayOrChat() = runTest {
        val room = Room(this)
        room.watchTogether()
        val host = room.host.engine
        val guest = room.guest.engine
        advanceTimeBy(1_000)
        host.takeBreak(2)
        host.sendReaction("❤️", heart = true)
        runCurrent()
        assertTrue(guest.state.value.liveReactions.single().let { it.heart && !it.mine })
        assertTrue(guest.state.value.chatMessages.isEmpty())
        assertEquals(3_721_000L, guest.state.value.breakUntilMs)
        assertEquals(864_121_000L, host.state.value.breakUntilMs)
        advanceTimeBy(120_001)
        for (engine in listOf(host, guest)) {
            val s = engine.state.value
            assertTrue(s.localPlayer.paused && s.manualResume && s.breakUntilMs == null)
            assertTrue(s.liveReactions.isEmpty())
        }
        guest.togglePlayback(); runCurrent()
        assertTrue(!host.state.value.localPlayer.paused && !host.state.value.manualResume)
        assertEquals(PlayerCommand.PlayAt(120_000), room.host.commands.last())
    }

    @Test
    fun eitherPhoneCanPauseSkipAndResumeMidMovie() = runTest {
        val room = Room(this)
        room.watchTogether()
        val host = room.host
        val guest = room.guest

        guest.engine.togglePlayback()
        runCurrent()
        assertEquals(PlayerCommand.Pause, guest.commands.last())
        assertEquals(PlayerCommand.PauseAt(120_000L), host.commands.last())

        advanceTimeBy(350)
        host.engine.seekBy(10_000L)
        host.engine.seekBy(10_000L)
        runCurrent()
        assertEquals(PlayerCommand.SeekTo(140_000L, false), host.commands.last())
        assertEquals(PlayerCommand.SeekTo(140_000L, false), guest.commands.last())

        advanceTimeBy(350)
        guest.engine.seekBy(-10_000L)
        guest.engine.togglePlayback()
        runCurrent()
        assertEquals(PlayerCommand.SeekTo(130_000L, false), host.commands.dropLast(1).last())
        assertEquals(PlayerCommand.PlayAt(130_000L), host.commands.last())
        assertEquals(guest.engine.state.value.localPlayer, host.engine.state.value.localPlayer)
    }

    @Test
    fun scrubCommitsAnAbsolutePositionAndKeepsBothPlayersPaused() = runTest {
        val room = Room(this)
        room.watchTogether()
        room.host.engine.togglePlayback()
        runCurrent()
        advanceTimeBy(350)
        room.guest.engine.seekTo(410_000L)
        runCurrent()
        for (phone in listOf(room.host, room.guest)) {
            assertEquals(PlayerCommand.SeekTo(410_000L, false), phone.commands.last())
            assertTrue(phone.engine.state.value.localPlayer.paused)
        }
    }

    @Test
    fun aTransientDecoderStallOnEitherScreenNeverPausesTheOtherPhone() = runTest {
        for (hostRotates in listOf(false, true)) {
            val room = Room(this)
            room.watchTogether()
            val rotating = if (hostRotates) room.host else room.guest
            val peer = rotating.peer
            rotating.engine.setPlayerState(room.playing.copy(stalled = true))
            advanceTimeBy(2_100)
            rotating.engine.setPlayerState(room.playing.copy(positionMs = 122_100L))
            peer.engine.setPlayerState(room.playing.copy(positionMs = 122_100L))
            advanceTimeBy(2_000)
            assertTrue(peer.commands.none { it == PlayerCommand.Pause || it is PlayerCommand.PauseAt })
            assertTrue(!peer.engine.state.value.waitingForPartner)
            assertTrue(!peer.engine.state.value.localPlayer.paused)
            room.host.engine.leave()
            room.guest.engine.leave()
        }
    }

    @Test
    fun staggeredWebViewSamplesAndABriefPagePauseDoNotCauseFalseDrift() = runTest {
        val room = Room(this)
        room.watchTogether()
        val host = room.host.engine
        val guest = room.guest.engine
        // Both play the same scene. Guest ticks arrive 900 ms earlier.
        repeat(3) { index ->
            advanceTimeBy(100)
            guest.setPlayerState(room.playing.copy(positionMs = 120_100L + index * 1_000))
            advanceTimeBy(900)
            host.setPlayerState(room.playing.copy(positionMs = 121_000L + index * 1_000))
            runCurrent()
        }
        // The host page emits a temporary pause across the next heartbeat.
        advanceTimeBy(900)
        host.setPlayerState(room.playing.copy(positionMs = 123_900, paused = true))
        advanceTimeBy(200)
        host.setPlayerState(room.playing.copy(positionMs = 123_900))
        guest.setPlayerState(room.playing.copy(positionMs = 124_100))
        advanceTimeBy(1_000)
        assertTrue(room.guest.commands.toString(), room.guest.commands.isEmpty())
    }

    @Test
    fun anUnrequestedPagePauseLastingSeveralHeartbeatsCannotStopThePartner() = runTest {
        val room = Room(this)
        room.watchTogether()
        repeat(7) { second ->
            // The host page stays paused through a portrait layout change.
            room.host.engine.setPlayerState(room.playing.copy(paused = true))
            room.guest.engine.setPlayerState(room.playing.copy(positionMs = 120_000L + second * 1000))
            advanceTimeBy(1000)
        }
        assertTrue(room.guest.commands.toString(), room.guest.commands.isEmpty())
        assertTrue(room.host.reports.none { it.playing == false })
        room.host.engine.togglePlayback()
        runCurrent()
        assertEquals(PlayerCommand.Play, room.host.commands.last())
        assertEquals(PlayerCommand.PlayAt(120_000L), room.guest.commands.last())
    }

    @Test
    fun hostReportingPausedWhileGuestPlayIsInTransitCannotUndoPlay() = runTest {
        val room = Room(this)
        room.watchTogether()
        room.host.engine.togglePlayback()
        runCurrent()
        advanceTimeBy(1_900)
        room.guest.latencyMs = 3_000
        room.guest.engine.togglePlayback()
        runCurrent()
        repeat(3) { second ->
            room.guest.engine.setPlayerState(room.playing.copy(positionMs = 120_000L + second * 1000))
            advanceTimeBy(1_000)
        }
        runCurrent()
        assertEquals(listOf(PlayerCommand.PauseAt(120_000L), PlayerCommand.Play), room.guest.commands)
        assertEquals(PlayerCommand.PlayAt(123_000L), room.host.commands.last())
    }

    @Test
    fun sustainedBufferingRecoversLocallyUnlessSomeoneExplicitlyPaused() = runTest {
        for (explicitPause in listOf(false, true)) {
            val room = Room(this)
            room.watchTogether()
            room.guest.engine.setPlayerState(room.playing.copy(stalled = true))
            advanceTimeBy(4_100)
            val host = room.host
            assertTrue(host.engine.state.value.waitingForPartner)
            assertEquals(listOf(PlayerCommand.Pause), host.commands)
            host.engine.setPlayerState(room.playing.copy(paused = true, positionMs = 124_000L))
            if (explicitPause) host.engine.togglePlayback()
            runCurrent()
            // Recovery at t=4.1s leaves 1.9s of playback until the 6s report.
            // The host has been waiting, so the guest must not skip ahead to
            // an extrapolated pre-stall host position in the meantime.
            val recoveredAt = 121_000L
            room.guest.engine.setPlayerState(room.playing.copy(paused = explicitPause, positionMs = recoveredAt))
            advanceTimeBy(2_000)
            if (!explicitPause) assertTrue(room.guest.commands.toString(), room.guest.commands.isEmpty())
            assertTrue(!host.engine.state.value.waitingForPartner)
            assertEquals(explicitPause, host.engine.state.value.localPlayer.paused)
            val expected = if (explicitPause) PlayerCommand.Pause else PlayerCommand.PlayAt(recoveredAt + 1_900L)
            assertEquals(listOf(PlayerCommand.Pause, expected), host.commands)
            host.engine.leave()
            room.guest.engine.leave()
        }
    }

    @Test
    fun onlyNetworkDelayAdvancesAPlayingSeek() = runTest {
        val room = Room(this)
        room.watchTogether()
        room.host.latencyMs = 80
        room.host.engine.seekBy(-10_000L)
        advanceTimeBy(81)
        assertEquals(PlayerCommand.SeekTo(110_080L, true), room.guest.commands.last())
    }

    @Test
    fun aLoadingGuestCannotResetThePlayingHostEvenBeforeClockSync() = runTest {
        val room = Room(this)
        room.open()
        room.host.engine.loadUrl("https://example.com/movie")
        room.host.engine.setPlayerState(room.playing)
        runCurrent()
        room.host.latencyMs = 100
        room.host.clockReplyDelayMs = 500
        room.guest.engine.joinRoom("ABCDEF")
        advanceTimeBy(150)
        assertEquals(PlayerCommand.SeekTo(120_000L, true), room.guest.commands.last())
        room.guest.engine.togglePlayback()
        room.guest.engine.seekBy(-10_000L)
        runCurrent()
        assertTrue(room.host.commands.isEmpty())

        // The first clock reply is still in flight. Device uptimes differ by days.
        room.guest.engine.setPlayerState(room.playing)
        room.guest.engine.seekBy(10_000L)
        runCurrent()
        assertEquals(listOf(PlayerCommand.SeekTo(130_000L, true)), room.host.commands)
    }

    @Test
    fun hostWinsSimultaneousControlsButAnOlderHeartbeatCannotUndoTheNextSeek() = runTest {
        val room = Room(this)
        room.watchTogether()
        room.host.engine.togglePlayback()
        room.guest.engine.seekBy(10_000L)
        runCurrent()
        assertEquals(PlayerCommand.Pause, room.host.commands.last())
        assertEquals(PlayerCommand.PauseAt(120_000L), room.guest.commands.last())

        room.host.latencyMs = 100
        advanceTimeBy(2_050)
        room.guest.engine.seekBy(-10_000L)
        advanceTimeBy(1_000)
        assertEquals(PlayerCommand.SeekTo(110_000L, false), room.host.commands.last())
        assertEquals(PlayerCommand.SeekTo(110_000L, false), room.guest.commands.last())
    }
}
