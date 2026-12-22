package com.liton.cinesync.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.liton.cinesync.sync.validVideoUrl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.UUID

private val Context.settingsStore by preferencesDataStore(name = "cinesync_settings")

/** User profile as stored on the device. */
data class Profile(
    val name: String,
    val participantId: String,
)

/** One entry of the "recent rooms" list shown on the home screen. */
data class RoomHistoryEntry(
    val code: String,
    val timestamp: Long,
    val wasHost: Boolean,
)

@Serializable
data class SavedPage(val url: String, val title: String)

@Serializable
data class ContinueFilm(val code: String, val wasHost: Boolean, val title: String, val position: Long, val duration: Long)

@Serializable
data class PairedRoom(val code: String, val wasHost: Boolean, val partner: String)

data class WatchPreferences(val lowData: Boolean = false, val glow: Boolean = false, val chatOpacity: Int = 100)

enum class ChatWidth(val label: String, val fraction: Float, val minimum: Int, val maximum: Int) {
    NARROW("Narrow", .28f, 230, 320), NORMAL("Normal", .36f, 260, 380), WIDE("Wide", .44f, 300, 460),
}

class SettingsRepository internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsStore)

    private companion object {
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val PARTICIPANT_ID = stringPreferencesKey("participant_id")
        val ROOM_HISTORY = stringPreferencesKey("room_history")
        val AD_BLOCK = stringPreferencesKey("ad_block_mode")
        val CHAT_WIDTH = stringPreferencesKey("chat_width")
        val NOTIFICATIONS = booleanPreferencesKey("chat_notifications")
        val LOW_DATA = booleanPreferencesKey("low_data")
        val GLOW = booleanPreferencesKey("glow")
        val OPACITY = intPreferencesKey("chat_opacity")
        val FAVOURITES = stringPreferencesKey("favourites")
        val BROWSING = stringPreferencesKey("browsing")
        val CONTINUE = stringPreferencesKey("continue_films")
        val PAIR = stringPreferencesKey("paired_room")
        val json = Json { ignoreUnknownKeys = true }

        const val MAX_HISTORY = 3

        /** Record separator. */
        const val RECORD_SEP = "\n"

        /** Field separator inside one record. */
        const val FIELD_SEP = "|"
    }

    // Create the sender ID once, including when upgrading an existing profile.
    // The transaction also handles concurrent collectors during activity recreation.
    val profile: Flow<Profile> = store.data.onStart {
        store.edit { prefs ->
            if (prefs[PARTICIPANT_ID] == null) prefs[PARTICIPANT_ID] = UUID.randomUUID().toString()
        }
    }.map { prefs ->
        Profile(prefs[DISPLAY_NAME]?.trim().orEmpty(), checkNotNull(prefs[PARTICIPANT_ID]))
    }

    val roomHistory: Flow<List<RoomHistoryEntry>> =
        store.data.map { prefs -> parseHistory(prefs[ROOM_HISTORY]) }

    val adBlockMode: Flow<AdBlockMode> =
        store.data.map { prefs -> AdBlockMode.fromId(prefs[AD_BLOCK]) }
    val chatWidth: Flow<ChatWidth> = store.data.map { prefs ->
        ChatWidth.entries.firstOrNull { it.name == prefs[CHAT_WIDTH] } ?: ChatWidth.NORMAL
    }
    val chatNotifications: Flow<Boolean> = store.data.map { it[NOTIFICATIONS] ?: true }

    val watchPreferences = store.data.map {
        WatchPreferences(it[LOW_DATA] ?: false, it[GLOW] ?: false, (it[OPACITY] ?: 100).coerceIn(35, 100))
    }
    suspend fun setWatchPreferences(options: WatchPreferences) = store.edit {
        it[LOW_DATA] = options.lowData
        it[GLOW] = options.glow
        it[OPACITY] = options.chatOpacity.coerceIn(35, 100)
    }

    private inline fun <reified T> read(raw: String?) = raw?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }
    val favourites = store.data.map { read<List<SavedPage>>(it[FAVOURITES]).orEmpty() }
    val browsing = store.data.map { read<List<SavedPage>>(it[BROWSING]).orEmpty() }
    val continueFilms = store.data.map { read<List<ContinueFilm>>(it[CONTINUE]).orEmpty() }
    val pairedRoom = store.data.map { read<PairedRoom>(it[PAIR]) }

    suspend fun pair(room: PairedRoom?) {
        store.edit { if (room == null) it.remove(PAIR) else it[PAIR] = json.encodeToString(room) }
    }

    suspend fun rememberPage(url: String, title: String, favourite: Boolean = false) {
        if (!validVideoUrl(url) || URI(url).userInfo != null) return
        val page = SavedPage(url, title.trim().take(120).ifBlank { URI(url).host })
        val key = if (favourite) FAVOURITES else BROWSING
        store.edit { prefs ->
            val old = read<List<SavedPage>>(prefs[key]).orEmpty()
            val rest = old.filterNot { it.url == url }
            val pages = if (favourite && rest.size < old.size) rest else listOf(page) + rest
            prefs[key] = json.encodeToString(pages.take(if (favourite) 60 else 100))
        }
    }

    suspend fun clearBrowsing() { store.edit { it.remove(BROWSING) } }

    suspend fun saveProgress(film: ContinueFilm) {
        store.edit { prefs ->
            val rest = read<List<ContinueFilm>>(prefs[CONTINUE]).orEmpty().filterNot { it.code == film.code }
            val items = if (film.position > 0 && film.position < film.duration - 1_000) listOf(film) + rest else rest
            prefs[CONTINUE] = json.encodeToString(items.take(MAX_HISTORY))
        }
    }

    suspend fun setChatWidth(width: ChatWidth) { store.edit { it[CHAT_WIDTH] = width.name } }
    suspend fun setChatNotifications(enabled: Boolean) { store.edit { it[NOTIFICATIONS] = enabled } }

    suspend fun setDisplayName(name: String) {
        store.edit {
            it[DISPLAY_NAME] = name.trim().take(40)
        }
    }

    suspend fun setAdBlockMode(mode: AdBlockMode) {
        store.edit { prefs -> prefs[AD_BLOCK] = mode.id }
    }

    /** Records a room visit, keeping only the most recent [MAX_HISTORY]. */
    suspend fun recordRoom(code: String, wasHost: Boolean) {
        store.edit { prefs ->
            val existing = parseHistory(prefs[ROOM_HISTORY])
                .filterNot { it.code.equals(code, ignoreCase = true) }

            val updated = (listOf(
                RoomHistoryEntry(code.uppercase(), System.currentTimeMillis(), wasHost)
            ) + existing)
                .sortedByDescending { it.timestamp }
                .take(MAX_HISTORY)

            prefs[ROOM_HISTORY] = updated.joinToString(RECORD_SEP) { entry ->
                "${entry.code}$FIELD_SEP${entry.timestamp}$FIELD_SEP${if (entry.wasHost) "h" else "g"}"
            }
        }
    }

    private fun parseHistory(raw: String?): List<RoomHistoryEntry> {
        val text = raw.orEmpty()
        if (text.isBlank()) return emptyList()
        return text.split(RECORD_SEP)
            .mapNotNull { line ->
                val parts = line.split(FIELD_SEP)
                if (parts.size < 2) return@mapNotNull null
                val ts = parts[1].toLongOrNull() ?: 0L
                val host = parts.getOrNull(2) == "h"
                RoomHistoryEntry(parts[0], ts, host)
            }
            .sortedByDescending { it.timestamp }
            .take(MAX_HISTORY)
    }
}
