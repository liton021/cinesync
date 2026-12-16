package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.ui.LocalRoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MessageToastTest {
    private object Player : PlayerHost {
        override fun load(url: String) = Unit
        override fun send(command: PlayerCommand) = Unit
    }

    @Test
    fun playerWarningClearsOnlyWhenTheExpectedMessageIsShowing() = runTest {
        val relay = object : RoomTransport by LocalRoomTransport() {}
        val engine = SyncEngine(Player, relay, backgroundScope, now = { 0L })
        engine.showMessage("Waiting for a video player")
        engine.clearMessage("Different warning")
        assertEquals("Waiting for a video player", engine.state.value.toast)
        engine.clearMessage("Waiting for a video player")
        assertNull(engine.state.value.toast)

        engine.showMessage("Waiting for a video player")
        engine.showMessage("Player blocked")
        engine.clearMessage("Waiting for a video player")
        assertEquals("Player blocked", engine.state.value.toast)
        engine.clearMessage()
        assertNull(engine.state.value.toast)
        engine.leave()
    }
}
