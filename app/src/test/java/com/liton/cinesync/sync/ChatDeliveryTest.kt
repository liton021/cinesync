package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.ui.LocalRoomTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatDeliveryTest {
    private object Player : PlayerHost {
        override fun load(url: String) = Unit
        override fun send(command: PlayerCommand) = Unit
    }
    private class Relay : RoomTransport by LocalRoomTransport() {
        val inbox = MutableSharedFlow<RoomEvent>()
        val attempts = mutableListOf<SyncMessage>()
        var result = CompletableDeferred<Boolean>()
        override fun events() = inbox
        override suspend fun sendChat(message: SyncMessage): Boolean { attempts += message; return result.await() }
    }

    @Test fun bubbleIsImmediateAndOnlyServerAndPartnerAcksAdvanceItsStatus() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player, relay, backgroundScope, "me", now = { 0L })
        engine.createRoom("ABCDEF")
        engine.sendChat("hello")
        val id = engine.state.value.chatMessages.single().id
        assertEquals(ChatDelivery.SENDING, engine.state.value.chatMessages.single().delivery)
        runCurrent()
        relay.result.complete(true)
        runCurrent()
        assertEquals(ChatDelivery.SENT, engine.state.value.chatMessages.single().delivery)
        relay.inbox.emit(RoomEvent.ChatStatus(id, ChatDelivery.DELIVERED))
        relay.inbox.emit(RoomEvent.ChatStatus(id, ChatDelivery.SENT))
        assertEquals(ChatDelivery.DELIVERED, engine.state.value.chatMessages.single().delivery)
    }

    @Test fun reconnectSnapshotsCannotRemovePendingMessagesOrDowngradeDelivery() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player, relay, backgroundScope, "me", now = { 0L })
        engine.joinRoom("ABCDEF")
        runCurrent()
        engine.sendChat("keep me")
        runCurrent()
        val wire = relay.attempts.single()
        val id = engine.state.value.chatMessages.single().id
        relay.inbox.emit(RoomEvent.ChatHistory(emptyList()))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(wire), mapOf(id to ChatDelivery.SENDING)))
        assertEquals(ChatDelivery.SENDING, engine.state.value.chatMessages.single().delivery)
        relay.inbox.emit(RoomEvent.ChatStatus(id, ChatDelivery.DELIVERED))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(wire), mapOf(id to ChatDelivery.SENT)))
        assertEquals(ChatDelivery.DELIVERED, engine.state.value.chatMessages.single().delivery)
        assertEquals("keep me", engine.state.value.chatMessages.single().text)
    }

    @Test fun failedSendRetriesTheSameMessageAndCannotCreateADuplicateBubble() = runTest {
        val relay = Relay().apply { result.complete(false) }
        val engine = SyncEngine(Player, relay, backgroundScope, "me", now = { 0L })
        engine.createRoom("ABCDEF")
        engine.sendChat("retry")
        runCurrent()
        val id = engine.state.value.chatMessages.single().id
        assertEquals(ChatDelivery.FAILED, engine.state.value.chatMessages.single().delivery)
        relay.result = CompletableDeferred()
        engine.retryChat(id)
        runCurrent()
        assertEquals(ChatDelivery.SENDING, engine.state.value.chatMessages.single().delivery)
        engine.retryChat(id)
        assertEquals(2, relay.attempts.size)
        assertEquals(relay.attempts.first(), relay.attempts.last())
        relay.result.complete(true)
        runCurrent()
        assertEquals(ChatDelivery.SENT, engine.state.value.chatMessages.single().delivery)
    }
}
