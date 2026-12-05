package dev.cinesync.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "cinesync_settings")

class SettingsRepository(private val context: Context) {
    private val displayNameKey = stringPreferencesKey("display_name")
    private val lastUrlKey = stringPreferencesKey("last_url")

    val displayName: Flow<String> = context.settingsStore.data.map { it[displayNameKey] ?: "Movie fan" }
    val lastUrl: Flow<String> = context.settingsStore.data.map { it[lastUrlKey] ?: "" }

    suspend fun setDisplayName(name: String) {
        context.settingsStore.edit { it[displayNameKey] = name.trim().take(40).ifBlank { "Movie fan" } }
    }

    suspend fun setLastUrl(url: String) {
        context.settingsStore.edit { it[lastUrlKey] = url.trim().take(4096) }
    }
}
