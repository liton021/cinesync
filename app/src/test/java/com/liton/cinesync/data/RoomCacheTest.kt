package com.liton.cinesync.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.sync.MessageType
import com.liton.cinesync.sync.Payload
import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.signaling.SavedRoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoomCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private suspend fun withCaches(block: suspend (RoomCache, RoomCache) -> Unit) {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "rooms.preferences_pb")
            }
            block(PreferencesRoomCache(store), PreferencesRoomCache(store))
        } finally { job.cancelAndJoin() }
    }
    private fun row(index: Int, delivery: ChatDelivery = ChatDelivery.SENT) = StoredChat(
        SyncMessage(id = "$index", from = "me", type = MessageType.CHAT, roomTs = 0,
            payload = Payload(text = "message $index")),
        delivery, index.toString().padStart(5, '0'), index.toLong(),
    )

    @Test fun outboxAndPlaybackSurviveAStoreRestartAndRoomsStaySeparate() = runBlocking {
        val pending = row(1, ChatDelivery.SENDING)
        val saved = SavedRoomState("https://example.com/video", 120_000L)
        withCaches { first, reopened ->
            first.mergeChats("ABCDEF", listOf(pending)); first.saveRoomState("ABCDEF", saved)
            assertEquals(listOf(pending), reopened.chats("ABCDEF"))
            assertEquals(saved, reopened.roomState("ABCDEF"))
            assertTrue(reopened.chats("GHJKMN").isEmpty())
            assertNull(reopened.roomState("GHJKMN"))
        }
    }

    @Test fun retentionKeepsPendingAndFailedMessagesAndReceiptsCannotRegress() = runBlocking {
        withCaches { cache, _ ->
            cache.mergeChats("ABCDEF", listOf(row(0, ChatDelivery.SENDING), row(1, ChatDelivery.FAILED)) + (2..205).map { row(it) })
            assertEquals(CHAT_HISTORY_LIMIT + 2, cache.chats("ABCDEF").size)
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.DELIVERED)))
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.SENDING)))
            assertEquals(ChatDelivery.DELIVERED, cache.chats("ABCDEF").last().delivery)
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.SEEN).copy(reactions = mapOf("partner" to "❤️"))))
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.SENT).copy(reactions = mapOf("partner" to "❤️"))))
            assertEquals(ChatDelivery.SEEN, cache.chats("ABCDEF").last().delivery)
            assertEquals(mapOf("partner" to "❤️"), cache.chats("ABCDEF").last().reactions)
            cache.mergeChats("ABCDEF", listOf(row(0, ChatDelivery.SENT)))
            assertFalse(cache.chats("ABCDEF").any { it.message.id == "0" })
            cache.mergeChats("ABCDEF", listOf(row(1, ChatDelivery.SENDING)))
            assertEquals(ChatDelivery.SENDING, cache.chats("ABCDEF").first().delivery)
        }
    }
}
