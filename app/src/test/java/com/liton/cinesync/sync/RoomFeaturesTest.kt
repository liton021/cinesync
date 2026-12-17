package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.*
import com.liton.cinesync.ui.LocalRoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoomFeaturesTest {
    private class Player : PlayerHost {
        val commands = mutableListOf<PlayerCommand>()
        val urls = mutableListOf<String>()
        override fun send(command: PlayerCommand) { commands += command }
        override fun load(url: String) { urls += url }
    }
    private class Relay : RoomTransport by LocalRoomTransport() {
        val inbox = MutableSharedFlow<RoomEvent>()
        val sent = mutableListOf<SyncMessage>()
        val seen = mutableListOf<Set<String>>()
        val reactions = mutableListOf<Pair<String, String?>>()
        val queue = mutableListOf<QueueItem>()
        override fun events() = inbox
        override suspend fun send(message: SyncMessage) { sent += message }
        override suspend fun sendChat(message: SyncMessage): Boolean { sent += message; return true }
        override suspend fun markChatsSeen(ids: Set<String>) { seen += ids }
        override suspend fun reactToChat(id: String, emoji: String?): Boolean { reactions += id to emoji; return true }
        override suspend fun addToQueue(item: QueueItem): Boolean {
            queue += item; inbox.emit(RoomEvent.Queue(queue.toList())); return true
        }
        override suspend fun removeFromQueue(id: String): Boolean {
            queue.removeAll { it.id == id }; inbox.emit(RoomEvent.Queue(queue.toList())); return true
        }
    }
    private fun chat(id: String, from: String = "them") = SyncMessage(id = id, from = from,
        type = MessageType.CHAT, roomTs = 0, payload = Payload(text = "message $id", name = "Sam"))

    @Test fun connectionStatusSeparatesDeviceRelayAndPartner() {
        assertEquals("Your phone is offline", roomConnectionLabel(ConnectionStatus.CONNECTED, false, true, "Sam"))
        assertEquals("Reconnecting to room…", roomConnectionLabel(ConnectionStatus.RECONNECTING, true, true, "Sam"))
        assertEquals("Sam is away", roomConnectionLabel(ConnectionStatus.CONNECTED, true, false, "Sam"))
        assertEquals("Connected to Sam", roomConnectionLabel(ConnectionStatus.CONNECTED, true, true, "Sam"))
    }

    @Test fun manualSyncRequestsTheHostWithoutPublishingAConflictingSeek() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF"); runCurrent()
        relay.inbox.emit(RoomEvent.PartnerPresence(true))
        engine.loadUrl("https://example.com/movie")
        engine.setPlayerState(PlayerState(positionMs = 1000, durationMs = 100_000, hooked = true))
        runCurrent(); relay.sent.clear(); player.commands.clear()
        engine.syncNow(); runCurrent()
        assertEquals(listOf(MessageType.STATE_REQ), relay.sent.map { it.type })
        assertTrue(player.commands.isEmpty())
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "state", from = "them", type = MessageType.STATE, roomTs = 0,
            payload = Payload(url = "https://example.com/movie", pos = 12_000, playing = false))))
        assertTrue(player.commands.contains(PlayerCommand.SeekTo(12_000, false)))
        assertEquals("Synced with partner", engine.state.value.actionHint)
    }

    @Test fun typingIsThrottledStopsOnSendAndExpiresWhenPartnerDisappears() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player(), relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); runCurrent(); relay.sent.clear()
        engine.setTyping(true); engine.setTyping(true); runCurrent()
        assertEquals(1, relay.sent.count { it.type == MessageType.TYPING && it.payload.active == true })
        advanceTimeBy(3_501); runCurrent()
        assertEquals(false, relay.sent.last { it.type == MessageType.TYPING }.payload.active)
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "typing", from = "them", type = MessageType.TYPING,
            roomTs = 0, payload = Payload(active = true))))
        assertTrue(engine.state.value.partnerTyping)
        advanceTimeBy(5_001); runCurrent()
        assertFalse(engine.state.value.partnerTyping)
        engine.setTyping(true); engine.sendChat("Hi"); runCurrent()
        assertEquals(false, relay.sent.last { it.type == MessageType.TYPING }.payload.active)
    }

    @Test fun onlyVisibleIncomingMessagesAreSeenAndReceiptCannotRegress() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player(), relay, backgroundScope, "me", now = { 0 })
        engine.createRoom("ABCDEF"); runCurrent()
        val incoming = chat("1"); val mine = chat("2", "me"); val offscreen = chat("3")
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(incoming, mine, offscreen)))
        engine.markMessagesSeen(setOf("them:1", "me:2")); runCurrent()
        engine.markMessagesSeen(setOf("them:1")); runCurrent()
        assertEquals(listOf(setOf("them:1")), relay.seen)
        relay.inbox.emit(RoomEvent.ChatStatus("me:2", ChatDelivery.SEEN))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(mine), mapOf("me:2" to ChatDelivery.DELIVERED)))
        assertEquals(ChatDelivery.SEEN, engine.state.value.chatMessages.first { it.mine }.delivery)
    }

    @Test fun repliesUseTheOriginalMessageAndReactionUpdatesDoNotDuplicateIt() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player(), relay, backgroundScope, "me", "Nadia", now = { 0 })
        engine.createRoom("ABCDEF"); runCurrent()
        val original = chat("1")
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(original)))
        engine.sendChat("reply", ChatReply("them:1", "spoofed", "wrong name")); runCurrent()
        val reply = relay.sent.last { it.type == MessageType.CHAT }
        assertEquals("them:1", reply.payload.replyTo)
        assertEquals("message 1", reply.payload.replyText)
        assertEquals("Sam", reply.payload.replyName)
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(original), reactions = mapOf("them:1" to mapOf("me" to "❤️"))))
        assertEquals("❤️", engine.state.value.chatMessages.first().myReaction)
        engine.reactToChat("them:1", "❤️"); runCurrent()
        assertEquals("them:1" to null, relay.reactions.single())
        assertEquals(2, engine.state.value.chatMessages.size)
    }

    @Test fun initialHistoryNeverNotifiesAndNewIncomingMessagesNotifyOnce() = runTest {
        val relay = Relay()
        val engine = SyncEngine(Player(), relay, backgroundScope, "me", now = { 0 })
        engine.joinRoom("ABCDEF"); runCurrent()
        relay.inbox.emit(RoomEvent.ChatHistory(emptyList(), initialSnapshot = true))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(chat("old")), initialSnapshot = true))
        assertNull(engine.state.value.chatNotice)
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(chat("old"), chat("new"))))
        assertEquals("them:new", engine.state.value.chatNotice?.id)
        assertEquals(1, engine.state.value.unreadChatCount)
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(chat("old"), chat("new"))))
        assertEquals(1, engine.state.value.unreadChatCount)
    }

    @Test fun queueIsSharedAndPlayNextLoadsAndRemovesOnlyTheSelectedItem() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { 0 })
        engine.createRoom("ABCDEF"); runCurrent()
        engine.addToQueue("javascript:alert(1)", "invalid"); runCurrent()
        assertTrue(relay.queue.isEmpty())
        engine.addToQueue("https://example.com/one", "First"); runCurrent()
        engine.addToQueue("https://example.com/two", "Second"); runCurrent()
        val first = engine.state.value.queue.first()
        engine.playQueuedItem(first.id); runCurrent()
        assertEquals(listOf("https://example.com/one"), player.urls)
        assertEquals(listOf("Second"), engine.state.value.queue.map { it.title })
        assertEquals("https://example.com/one", relay.sent.last { it.type == MessageType.URL }.payload.url)
    }
}
