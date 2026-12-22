package com.liton.cinesync.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.advanceTo
import com.liton.cinesync.sync.signaling.SavedRoomState
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.roomStore by preferencesDataStore(name = "cinesync_rooms")

@Serializable
data class StoredChat(
    val message: SyncMessage,
    val delivery: ChatDelivery = ChatDelivery.SENT,
    val remoteKey: String,
    val createdAtMs: Long,
    val reactions: Map<String, String> = emptyMap(),
) {
    val id: String get() = "${message.from}:${message.id}"
}

/** The outbox is independent of Firebase's optimistic local events and survives process death. */
internal interface RoomCache {
    suspend fun chats(code: String): List<StoredChat>
    suspend fun mergeChats(code: String, messages: List<StoredChat>)
    suspend fun roomState(code: String): SavedRoomState?
    suspend fun saveRoomState(code: String, state: SavedRoomState)
}

internal class PreferencesRoomCache(private val store: DataStore<Preferences>) : RoomCache {
    constructor(context: Context) : this(context.applicationContext.roomStore)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val chatsSerializer = ListSerializer(StoredChat.serializer())

    override suspend fun chats(code: String): List<StoredChat> = decodeChats(store.data.first()[chatKey(code)])

    override suspend fun mergeChats(code: String, messages: List<StoredChat>) {
        store.edit { prefs ->
            val combined = decodeChats(prefs[chatKey(code)]).associateByTo(linkedMapOf()) { it.id }
            for (incoming in messages) {
                val previous = combined[incoming.id]
                // A late write callback or stale snapshot cannot remove a delivery receipt.
                val newer = previous != null && (previous.message.payload.editedAt ?: 0) > (incoming.message.payload.editedAt ?: 0)
                combined[incoming.id] = incoming.copy(
                    message = if (newer) checkNotNull(previous).message else incoming.message,
                    delivery = previous?.delivery?.advanceTo(incoming.delivery) ?: incoming.delivery)
            }
            val ordered = combined.values.sortedBy { it.remoteKey }
            val keep = ordered.takeLast(CHAT_HISTORY_LIMIT).mapTo(hashSetOf()) { it.id }
            val retained = ordered.filter { it.id in keep || it.delivery == ChatDelivery.SENDING || it.delivery == ChatDelivery.FAILED }
            prefs[chatKey(code)] = json.encodeToString(chatsSerializer, retained)
        }
    }

    override suspend fun roomState(code: String): SavedRoomState? =
        store.data.first()[stateKey(code)]?.let { runCatching { json.decodeFromString(SavedRoomState.serializer(), it) }.getOrNull() }

    override suspend fun saveRoomState(code: String, state: SavedRoomState) {
        store.edit { it[stateKey(code)] = json.encodeToString(SavedRoomState.serializer(), state) }
    }

    private fun decodeChats(raw: String?): List<StoredChat> = raw?.let {
        runCatching { json.decodeFromString(chatsSerializer, it) }.getOrNull()
    }.orEmpty()

    private fun chatKey(code: String) = stringPreferencesKey("chat_$code")
    private fun stateKey(code: String) = stringPreferencesKey("playback_$code")
}

internal const val CHAT_HISTORY_LIMIT = 200
