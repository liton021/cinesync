package com.liton.cinesync.push

import android.content.Context
import com.liton.cinesync.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Small process-persistent gate shared by realtime notifications and FCM. No tokens are stored here. */
internal object PushState {
    private fun prefs(context: Context) = context.getSharedPreferences("push-notifications-v1", Context.MODE_PRIVATE)
    val channel: String get() = when {
        BuildConfig.APPLICATION_ID.endsWith(".preview") -> "preview"
        BuildConfig.DEBUG -> "debug"
        else -> "stable"
    }
    private val _status = MutableStateFlow("Open a room to enable push notifications")
    val status = _status.asStateFlow()
    fun status(context: Context, value: String) {
        _status.value = value
        prefs(context).edit().putString("status", value).apply()
    }
    fun restoreStatus(context: Context) { _status.value = prefs(context).getString("status", _status.value)!! }

    fun configure(context: Context, enabled: Boolean, rooms: Set<String>, paired: String?) {
        prefs(context).edit().putBoolean("enabled", enabled).putStringSet("rooms", rooms.toSet())
            .putString("paired", paired).apply()
    }
    fun accepts(context: Context, event: PushEvent): Boolean {
        val prefs = prefs(context)
        return prefs.getBoolean("enabled", true) && event.room in prefs.getStringSet("rooms", emptySet()).orEmpty() &&
            (event.kind != "invite" || prefs.getString("paired", null) == event.room)
    }
    fun knownRoom(context: Context, room: String) = room.matches(Regex("[A-Z0-9]{4,8}")) &&
        room in prefs(context).getStringSet("rooms", emptySet()).orEmpty()

    /** Claim before notifying, including foreground consumption, to suppress delayed/retried copies. */
    @Synchronized fun claim(context: Context, room: String, event: String, now: Long = System.currentTimeMillis()): Boolean {
        val prefs = prefs(context)
        val old = runCatching { JSONObject(prefs.getString("seen", "{}")!!) }.getOrDefault(JSONObject())
        val key = "$room/$event"
        if (old.has(key)) return false
        val entries = old.keys().asSequence().map { it to old.optLong(it) }
            .filter { now - it.second in 0L..172_800_000L }.sortedByDescending { it.second }.take(511).toList()
        val updated = JSONObject().put(key, now)
        entries.forEach { (id, at) -> updated.put(id, at) }
        return prefs.edit().putString("seen", updated.toString()).commit()
    }

    fun registered(context: Context): Set<String> = prefs(context).getStringSet("registered", emptySet()).orEmpty().toSet()
    fun registered(context: Context, rooms: Set<String>) { prefs(context).edit().putStringSet("registered", rooms.toSet()).commit() }
}
