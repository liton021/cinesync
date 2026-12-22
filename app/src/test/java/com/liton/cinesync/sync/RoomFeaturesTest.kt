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
        val edits = mutableListOf<Pair<String, String>>()
        val queue = mutableListOf<QueueItem>()
        override fun events() = inbox
        override suspend fun send(message: SyncMessage) { sent += message }
        override suspend fun sendChat(message: SyncMessage): Boolean { sent += message; return true }
        override suspend fun markChatsSeen(ids: Set<String>) { seen += ids }
        override suspend fun reactToChat(id: String, emoji: String?): Boolean { reactions += id to emoji; return true }
        override suspend fun editChat(id: String, text: String): Boolean { edits += id to text; return true }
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

    private val watching = PlayerState(positionMs = 30_000, durationMs = 120_000, paused = false, hooked = true)

    @Test fun aBriefRadioHandoffDoesNotReuseAnExpiredHeartbeat() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); engine.loadUrl("https://example.com/movie"); engine.setPlayerState(watching)
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "hello", from = "them", type = MessageType.HELLO,
            roomTs = 0, payload = Payload(watchVersion = 1))))
        advanceTimeBy(1_500); engine.setNetworkAvailable(false)
        advanceTimeBy(4_400); engine.setNetworkAvailable(true)
        advanceTimeBy(300); assertFalse(engine.state.value.manualResume)
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "keepalive", from = "them", type = MessageType.PRESENCE,
            roomTs = 0, payload = Payload(watchVersion = 1))))
        advanceTimeBy(5_900); assertTrue(player.commands.isEmpty())
        advanceTimeBy(2_000); assertTrue(engine.state.value.manualResume)
        assertEquals(listOf(PlayerCommand.Pause), player.commands)
    }

    @Test fun aRepeatedRendererFailureFreezesTheCheckpointUntilManualReload() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); engine.loadUrl("https://example.com/movie"); engine.setPlayerState(watching)
        engine.rendererLost(true); advanceTimeBy(2_000); engine.rendererLost(false)
        assertTrue(engine.state.value.needsReload && engine.state.value.localPlayer.paused)
        advanceTimeBy(60_000); engine.retryPlayer()
        engine.setPlayerState(watching.copy(positionMs = 0, paused = true))
        assertEquals(PlayerCommand.SeekTo(32_000, false), player.commands.last())
        assertFalse(engine.state.value.needsReload)
    }

    @Test fun onlyARealDisconnectPausesAndReconnectCannotRestartTheMovie() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.joinRoom("ABCDEF"); engine.loadUrl("https://example.com/movie"); engine.setPlayerState(watching)
        relay.inbox.emit(RoomEvent.PartnerPresence(false)); advanceTimeBy(8_000)
        assertTrue(player.commands.isEmpty())
        relay.inbox.emit(RoomEvent.PartnerPresence(true))
        engine.setNetworkAvailable(false); advanceTimeBy(5_999); engine.setNetworkAvailable(true)
        advanceTimeBy(1_000); assertTrue(player.commands.isEmpty())
        relay.inbox.emit(RoomEvent.PartnerPresence(false)); advanceTimeBy(6_001)
        assertEquals(PlayerCommand.Pause, player.commands.last())
        val heldPosition = engine.state.value.localPlayer.positionMs
        relay.inbox.emit(RoomEvent.PartnerPresence(true))
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "stale", from = "them", type = MessageType.STATE,
            roomTs = 0, payload = Payload(pos = 40_000, playing = true))))
        assertTrue(engine.state.value.manualResume && engine.state.value.localPlayer.paused)
        assertEquals(heldPosition, engine.state.value.localPlayer.positionMs)
        assertTrue(player.commands.none { it is PlayerCommand.SeekTo && it.resumePlaying })
        engine.togglePlayback(); assertEquals(PlayerCommand.Play, player.commands.last())
        assertFalse(engine.state.value.manualResume)
    }

    @Test fun endOfMediaCountdownCanBeCancelledAndCannotDoubleAdvance() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); engine.loadUrl("https://example.com/now")
        engine.addToQueue("https://example.com/next", "Next"); runCurrent()
        val end = watching.copy(paused = true, ended = true, positionMs = 120_000)
        engine.setPlayerState(end); runCurrent(); assertEquals(10, engine.state.value.autoNext?.secondsLeft)
        val id = relay.sent.single { it.type == MessageType.UP_NEXT }.payload.reason
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "cancel", from = "them", type = MessageType.CANCEL_NEXT,
            roomTs = 0, payload = Payload(reason = id))))
        engine.setPlayerState(end); advanceTimeBy(12_000); assertEquals(1, player.urls.size)
        engine.setPlayerState(watching); engine.setPlayerState(end); advanceTimeBy(9_999)
        assertEquals(1, player.urls.size); advanceTimeBy(2); runCurrent()
        assertEquals(listOf("https://example.com/now", "https://example.com/next"), player.urls)
        assertTrue(relay.queue.isEmpty()); assertNull(engine.state.value.autoNext)
        assertTrue(relay.sent.last { it.type == MessageType.URL }.payload.playing == true)
        advanceTimeBy(7_000)
        engine.setPlayerState(watching.copy(positionMs = 0, paused = true))
        assertEquals(PlayerCommand.SeekTo(0L, true), player.commands.last())
    }

    @Test fun breaksHoldPlaybackAndLiveHeartsExpireWithoutWritingChat() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); engine.loadUrl("https://example.com/now"); engine.setPlayerState(watching)
        relay.inbox.emit(RoomEvent.PartnerPresence(true))
        engine.takeBreak(2); engine.sendReaction("❤️", true); runCurrent()
        assertEquals(120_000L, engine.state.value.breakUntilMs)
        assertTrue(engine.state.value.liveReactions.single().heart)
        assertTrue(relay.sent.any { it.type == MessageType.BREAK && it.payload.breakSeconds == 120 })
        assertTrue(relay.reactions.isEmpty() && engine.state.value.chatMessages.isEmpty())
        advanceTimeBy(120_001)
        assertNull(engine.state.value.breakUntilMs); assertTrue(engine.state.value.liveReactions.isEmpty())
        assertTrue(engine.state.value.localPlayer.paused)
        engine.togglePlayback(); assertFalse(engine.state.value.localPlayer.paused)
    }

    @Test fun aLateSnapshotCannotUndoAnEditOrGenerateAnotherNotification() = runTest {
        val relay = Relay(); val engine = SyncEngine(Player(), relay, backgroundScope, "me", now = { 0 })
        engine.joinRoom("ABCDEF"); val mine = chat("1", "me"); val theirs = chat("2")
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(mine, theirs)))
        assertFalse(engine.editChat("them:2", "wrong")); assertTrue(engine.editChat("me:1", "Corrected"))
        assertEquals(listOf("me:1" to "Corrected"), relay.edits)
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(mine.copy(payload = Payload(text = "Corrected", editedAt = 100))),
            delivery = mapOf("me:1" to ChatDelivery.SEEN)))
        relay.inbox.emit(RoomEvent.ChatHistory(listOf(mine, theirs)))
        val line = engine.state.value.chatMessages.first()
        assertEquals("Corrected", line.text); assertTrue(line.edited); assertEquals(ChatDelivery.SEEN, line.delivery)
        assertNull(engine.state.value.chatNotice)
        engine.sendSticker("popcorn"); runCurrent(); assertEquals("popcorn", engine.state.value.chatMessages.last().sticker)
        engine.sendChat("https://media.tenor.com/test.gif"); runCurrent(); assertNotNull(engine.state.value.chatMessages.last().gifUrl)
        assertFalse(supportedGifUrl("https://media.tenor.com.example.com/test.gif"))
        assertEquals("https://example.org/film", sharedVideoLink("My film\nhttps://example.org/film"))
        assertNull(sharedVideoLink("file:///storage/movie"))
    }

    @Test fun crashRestoresMetadataAndStarvedStreamsHoldWithoutWaitingForAnotherReport() = runTest {
        val relay = Relay(); val player = Player()
        val engine = SyncEngine(player, relay, backgroundScope, "me", now = { testScheduler.currentTime })
        engine.createRoom("ABCDEF"); engine.loadUrl("https://example.com/movie")
        engine.setPlayerState(watching); engine.rendererLost(true)
        advanceTimeBy(1_100); engine.setPlayerState(watching.copy(positionMs = 0, paused = true))
        assertEquals(PlayerCommand.SeekTo(31_100, true), player.commands.last())
        engine.setPlayerState(watching.copy(positionMs = 31_100, bufferedMs = 500))
        relay.inbox.emit(RoomEvent.Message(SyncMessage(id = "stall", from = "them", type = MessageType.HEARTBEAT,
            roomTs = 0, payload = Payload(playing = true, stalled = true, bufferMs = 100))))
        assertTrue(engine.state.value.waitingForPartner); assertEquals(PlayerCommand.Pause, player.commands.last())
    }
}
