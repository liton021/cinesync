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

    @Test fun privateHistoryCanBeClearedWithoutLosingFavouritesPairOrProgress() = runBlocking {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "films.preferences_pb")
            }
            val phone = SettingsRepository(store)
            val saved = SavedPage("https://video.example/movie", "Film | Part 1")
            phone.rememberPage(saved.url, saved.title)
            phone.rememberPage(saved.url, saved.title, favourite = true)
            phone.rememberPage("https://user@example.com/", "private")
            phone.rememberPage("javascript:test()", "invalid")
            assertEquals(listOf(saved), phone.browsing.first())
            val pair = PairedRoom("TESTAB", false, "Sam")
            phone.pair(pair)
            val film = ContinueFilm(pair.code, false, saved.title, 2_000, 60_000)
            phone.saveProgress(film)
            phone.setWatchPreferences(WatchPreferences(true, true, 65))
            phone.clearBrowsing()
            val reopened = SettingsRepository(store)
            assertEquals(emptyList<SavedPage>(), reopened.browsing.first())
            assertEquals(listOf(saved), reopened.favourites.first())
            assertEquals(pair, reopened.pairedRoom.first())
            assertEquals(listOf(film), reopened.continueFilms.first())
            assertEquals(WatchPreferences(true, true, 65), reopened.watchPreferences.first())
            reopened.saveProgress(film.copy(position = 60_000))
            assertEquals(emptyList<ContinueFilm>(), phone.continueFilms.first())
            reopened.pair(null)
            assertEquals(null, phone.pairedRoom.first())
        } finally { job.cancelAndJoin() }
    }
}
