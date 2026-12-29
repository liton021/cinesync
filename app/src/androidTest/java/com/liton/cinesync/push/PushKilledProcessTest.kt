package com.liton.cinesync.push

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.messaging.FirebaseMessaging
import com.liton.cinesync.BuildConfig
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.signaling.FirebaseBackend
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.awaitResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** Two phases controlled by killed-push-check.py. Never run on a user's app data. */
class PushKilledProcessTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun requireOptIn() {
        assumeTrue(BuildConfig.DEBUG && InstrumentationRegistry.getArguments().getString("pushKilledSmoke") == "true")
    }
    private fun sender(): FirebaseApp {
        val config = checkNotNull(FirebaseConfig.load(context))
        return FirebaseApp.getApps(context).firstOrNull { it.name == "killed-push-sender" }
            ?: FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setApplicationId(checkNotNull(config.applicationId))
                .setApiKey(checkNotNull(config.apiKey)).setProjectId(config.projectId).setDatabaseUrl(config.databaseUrl).build(), "killed-push-sender")
    }

    @Test fun prepare(): Unit = runBlocking {
        requireOptIn()
        withTimeout(90_000) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.runOnMainSync { RoomSession.current?.leave() }
            instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
            val settings = SettingsRepository(context)
            val profile = settings.profile.first()
            val receiverDb = FirebaseBackend.database(context)
            val receiverUid = FirebaseAuth.getInstance(receiverDb.app).currentUser!!.uid
            val app = sender()
            val auth = FirebaseAuth.getInstance(app)
            auth.signInAnonymously().awaitResult()
            val db = FirebaseDatabase.getInstance(app, checkNotNull(FirebaseConfig.load(context)?.databaseUrl))
            val code = "K" + UUID.randomUUID().toString().replace("-", "").take(7).uppercase()
            val key = "killed_${UUID.randomUUID()}"
            // Runner-only handoff: private cache, never log it or put it in artifacts.
            val state = JSONObject().put("room", code).put("key", key)
                .put("idToken", auth.currentUser!!.getIdToken(false).awaitResult().token)
            File(context.cacheDir, "push-killed-check.json").writeText(state.toString())
            val room = db.reference.child("rooms/$code")
            room.child("meta").setValue(mapOf("hostId" to "ci-sender", "members" to mapOf("ci-sender" to true),
                "authMembers" to mapOf(auth.currentUser!!.uid to "ci-sender"))).awaitResult()
            receiverDb.reference.child("rooms/$code/meta").setValue(mapOf("hostId" to "ci-sender",
                "members" to mapOf("ci-sender" to true, profile.participantId to true),
                "authMembers" to mapOf(auth.currentUser!!.uid to "ci-sender", receiverUid to profile.participantId))).awaitResult()
            settings.setChatNotifications(true)
            settings.recordRoom(code, false)
            val token = FirebaseMessaging.getInstance().token.awaitResult()
            assertEquals(200, PushApi(context).post("register", PushApi.room(code).put("token", token).put("invites", false)))
            room.child("chat/$key").setValue(mapOf("id" to key, "from" to "ci-sender", "type" to "CHAT",
                "pushAt" to ServerValue.TIMESTAMP, "payload" to mapOf("name" to "CI partner", "text" to "CineSync killed-process FCM probe"))).awaitResult()
            context.getSystemService(NotificationManager::class.java).cancel(201)
        }
    }

    @Test fun cleanup(): Unit = runBlocking {
        requireOptIn()
        val file = File(context.cacheDir, "push-killed-check.json")
        if (!file.isFile) return@runBlocking
        val state = JSONObject(file.readText())
        withTimeout(60_000) {
            PushApi(context).post("unregister", PushApi.room(state.getString("room")))
            val app = sender()
            val auth = FirebaseAuth.getInstance(app)
            if (auth.currentUser != null) {
                FirebaseDatabase.getInstance(app, checkNotNull(FirebaseConfig.load(context)?.databaseUrl))
                    .reference.child("rooms/${state.getString("room")}").removeValue().awaitResult()
                auth.currentUser!!.delete().awaitResult()
            }
            app.delete()
            context.getSystemService(NotificationManager::class.java).cancel(201)
            file.delete()
            Unit
        }
    }
}
