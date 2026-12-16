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
    private suspend fun <T> reopen(block: suspend (RoomCache) -> T): T {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "rooms.preferences_pb")
            }
            return block(PreferencesRoomCache(store))
        } finally { job.cancelAndJoin() }
    }
    private fun row(index: Int, delivery: ChatDelivery = ChatDelivery.SENT) = StoredChat(
        SyncMessage("$index", "me", MessageType.CHAT, 0, Payload(text = "message $index")),
        delivery, index.toString().padStart(5, '0'), index.toLong(),
    )

    @Test fun outboxAndPlaybackSurviveAStoreRestartAndRoomsStaySeparate() = runBlocking {
        val pending = row(1, ChatDelivery.SENDING)
        val saved = SavedRoomState("https://example.com/video", 120_000L)
        reopen { it.mergeChats("ABCDEF", listOf(pending)); it.saveRoomState("ABCDEF", saved) }
        reopen {
            assertEquals(listOf(pending), it.chats("ABCDEF"))
            assertEquals(saved, it.roomState("ABCDEF"))
            assertTrue(it.chats("GHJKMN").isEmpty())
            assertNull(it.roomState("GHJKMN"))
        }
    }

    @Test fun retentionKeepsPendingAndFailedMessagesAndReceiptsCannotRegress() = runBlocking {
        reopen { cache ->
            cache.mergeChats("ABCDEF", listOf(row(0, ChatDelivery.SENDING), row(1, ChatDelivery.FAILED)) + (2..205).map { row(it) })
            assertEquals(CHAT_HISTORY_LIMIT + 2, cache.chats("ABCDEF").size)
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.DELIVERED)))
            cache.mergeChats("ABCDEF", listOf(row(205, ChatDelivery.SENDING)))
            assertEquals(ChatDelivery.DELIVERED, cache.chats("ABCDEF").last().delivery)
            cache.mergeChats("ABCDEF", listOf(row(0, ChatDelivery.SENT)))
            assertFalse(cache.chats("ABCDEF").any { it.message.id == "0" })
            cache.mergeChats("ABCDEF", listOf(row(1, ChatDelivery.SENDING)))
            assertEquals(ChatDelivery.SENDING, cache.chats("ABCDEF").first().delivery)
        }
    }
}
