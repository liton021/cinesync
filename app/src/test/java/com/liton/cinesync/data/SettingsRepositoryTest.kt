package com.liton.cinesync.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun readProfile(phone: String, name: String? = null): Profile {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "$phone.preferences_pb")
            }
            val settings = SettingsRepository(store)
            if (name != null) settings.setDisplayName(name)
            return settings.profile.first()
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun identitySurvivesReopeningAndRenamingButIsUniquePerInstall() = runBlocking {
        val original = readProfile("first", "Sam")
        assertEquals("Sam", original.name)
        assertNotEquals(original.participantId, readProfile("second", "Sam").participantId)
        val renamed = readProfile("first", "Alex")
        assertEquals(original.participantId, renamed.participantId)
        assertEquals(renamed, readProfile("first"))
    }

    @Test fun roomPreferencesSurviveARepositoryRestart() = runBlocking {
        suspend fun readPreferences(write: Boolean = false): Pair<ChatWidth, Boolean> {
            val job = SupervisorJob()
            try {
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                    File(folder.root, "preferences.preferences_pb")
                }
                val settings = SettingsRepository(store)
                if (write) {
                    settings.setChatWidth(ChatWidth.WIDE)
                    settings.setChatNotifications(false)
                }
                return settings.chatWidth.first() to settings.chatNotifications.first()
            } finally { job.cancelAndJoin() }
        }
        assertEquals(ChatWidth.NORMAL to true, readPreferences())
        readPreferences(write = true)
        assertEquals(ChatWidth.WIDE to false, readPreferences())
    }
}
