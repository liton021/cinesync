package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.sync.signaling.recentChats
import com.liton.cinesync.ui.LocalRoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatHistoryTest {
    private object Player : PlayerHost {
        override fun load(url: String) = error("History must not load a page")
        override fun send(command: PlayerCommand) = error("History must not control playback")
    }

    private class Relay : RoomTransport by LocalRoomTransport() {
        val inbox = MutableSharedFlow<RoomEvent>()
        val chats = mutableListOf<SyncMessage>()
        override fun events() = inbox
        override suspend fun send(message: SyncMessage) {
            if (message.type == MessageType.CHAT) chats += message
        }
        override suspend fun sendChat(message: SyncMessage): Boolean { send(message); return true }
    }

    private fun chat(from: String, id: String, text: String) = SyncMessage(
        id = id, from = from, type = MessageType.CHAT, roomTs = 0L,
        payload = Payload(text = text, name = "Sam"),
    )

    @Test
    fun ownMessagesStayOnTheRightAfterRejoinAndRestart() = runTest {
        val relay = Relay()
        fun engine(name: String) = SyncEngine(Player, relay, backgroundScope, "phone-A", name, now = { 0L })
        val first = engine("Sam")
        first.createRoom("ABCDEF")
        runCurrent()
        first.sendChat("Hello")
        runCurrent()
        val own = relay.chats.single()
        val second = chat("phone-B", "1", "Hello")
        val third = chat("phone-C", "1", "Hi")
        val history = listOf(own, second, third)
        history.forEach { relay.inbox.emit(RoomEvent.Message(it)) }
        runCurrent()
        val original = first.state.value.chatMessages
        assertEquals(listOf(true, false, false), original.map { it.mine })
        assertEquals(listOf("Hello", "Hello", "Hi"), original.map { it.text })
        first.leave()
        assertTrue(first.state.value.chatMessages.isEmpty())

        // Reuse the same engine, then simulate a fresh process after a rename.
        for (returning in listOf(first, engine("Renamed"))) {
            returning.joinRoom("ABCDEF")
            runCurrent()
            relay.inbox.emit(RoomEvent.ChatHistory(history))
            relay.inbox.emit(RoomEvent.Message(second))
            runCurrent()
            assertEquals(original, returning.state.value.chatMessages)
            assertEquals(0, returning.state.value.unreadChatCount)
            assertFalse(returning.state.value.partnerPresent)
            returning.leave()
        }
    }

    @Test
    fun aSendDuringJoinAndOverlappingReconnectHistoryEachAppearOnce() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player, relay, backgroundScope, "me", now = { 0L })
        engine.joinRoom("ABCDEF")
        runCurrent()
        engine.sendChat("new")
        runCurrent()
        val local = relay.chats.single()
        val old = chat("them", "1", "old")
        val missed = chat("them", "2", "missed")
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(old)))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(local, missed)))
        relay.inbox.emit(RoomEvent.Message(missed))
        runCurrent()
        val lines = engine.state.value.chatMessages
        assertEquals(listOf("old", "new", "missed"), lines.map { it.text })
        assertEquals(listOf(false, true, false), lines.map { it.mine })
        assertEquals(1, engine.state.value.unreadChatCount)
    }

    @Test
    fun unreadCountsOnlyDistinctIncomingMessagesUntilReadOrLeaving() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player, relay, backgroundScope, "me", now = { 0L })
        engine.joinRoom("ABCDEF")
        runCurrent()
        val reply = chat("them", "1", "Hello")
        relay.inbox.emit(RoomEvent.Message(reply))
        relay.inbox.emit(RoomEvent.Message(reply))
        engine.sendChat("Hi")
        relay.inbox.emit(RoomEvent.Message(chat("them", "2", "Ready?")))
        runCurrent()
        assertEquals(2, engine.state.value.unreadChatCount)
        engine.markChatRead()
        assertEquals(0, engine.state.value.unreadChatCount)
        relay.inbox.emit(RoomEvent.Message(chat("them", "3", "Let's watch")))
        runCurrent()
        assertEquals(1, engine.state.value.unreadChatCount)
        engine.leave()
        assertEquals(0, engine.state.value.unreadChatCount)
    }

    @Test
    fun historyKeepsFiftyActualChatsInPushOrderAcrossPlaybackTraffic() {
        val snapshot = buildJsonObject {
            for (index in 155 downTo 1) {
                val line = chat("me", index.toString(), "message $index")
                val event = if (index <= 55) line else line.copy(type = MessageType.SEEK)
                put(index.toString().padStart(3, '0'), Json.encodeToJsonElement(SyncMessage.serializer(), event))
            }
            put("broken", buildJsonObject { put("type", "CHAT") })
        }
        val history = Json.recentChats(snapshot)
        assertEquals((6..55).map { it.toString() }, history.map { it.id })
        assertTrue(history.all { it.from == "me" })
    }
}
