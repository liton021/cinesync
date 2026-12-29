package com.liton.cinesync.push

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.PairedRoom
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.signaling.FirebaseBackend
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.awaitResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** Opt-in: real Worker -> FCM -> Android notification, only on the CI emulator. */
class PushDeliverySmokeTest {
    @Test fun liveChatAndInvitationReachTheEmulatorWithoutALiveRoom(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pushSmoke") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val config = checkNotNull(FirebaseConfig.load(context))
        val manager = context.getSystemService(NotificationManager::class.java)
        val settings = SettingsRepository(context)
        val previousPair = settings.pairedRoom.first()
        val previousNotifications = settings.chatNotifications.first()
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
        instrumentation.runOnMainSync { RoomSession.current?.leave() }
        val suffix = UUID.randomUUID().toString()
        val code = "P" + suffix.replace("-", "").take(7).uppercase()
        val apps = mutableListOf<FirebaseApp>()
        var ownerDb: FirebaseDatabase? = null
        var receiverApi: PushApi? = null
        suspend fun phone(label: String): Pair<FirebaseDatabase, PushApi> {
            val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setApplicationId(checkNotNull(config.applicationId))
                .setApiKey(checkNotNull(config.apiKey)).setProjectId(config.projectId).setDatabaseUrl(config.databaseUrl).build(), "push-$suffix-$label")
            apps += app
            val auth = FirebaseAuth.getInstance(app)
            withTimeout(25_000) { auth.signInAnonymously().awaitResult() }
            return FirebaseDatabase.getInstance(app, checkNotNull(config.databaseUrl)) to PushApi(context) {
                checkNotNull(auth.currentUser?.getIdToken(false)?.awaitResult()?.token)
            }
        }
        suspend fun awaitNotification(id: Int, label: String) {
            val received = withTimeoutOrNull(90_000) {
                while (manager.activeNotifications.none { it.id == id }) {
                    assertTrue("$label must retain the saved recent room", PushState.knownRoom(context, code))
                    delay(250)
                }
                true
            }
            assertEquals("$label must arrive through real FCM", true, received)
        }
        try {
            withTimeout(210_000) {
                val (senderDb, senderApi) = phone("sender"); ownerDb = senderDb
                // Use the real receiver identity and saved settings. A synthetic
                // PushState.configure() races the production registration worker,
                // which correctly restores the persisted room/pair preferences.
                val receiverDb = FirebaseBackend.database(context)
                receiverApi = PushApi(context)
                val receiver = settings.profile.first().participantId
                val senderUid = FirebaseAuth.getInstance(senderDb.app).currentUser!!.uid
                val receiverUid = FirebaseAuth.getInstance(receiverDb.app).currentUser!!.uid
                val meta = mapOf("hostId" to "push-sender", "members" to mapOf("push-sender" to true),
                    "authMembers" to mapOf(senderUid to "push-sender"))
                val room = senderDb.reference.child("rooms/$code")
                room.child("meta").setValue(meta).awaitResult()
                receiverDb.reference.child("rooms/$code/meta").setValue(mapOf("hostId" to "push-sender",
                    "members" to mapOf("push-sender" to true, receiver to true),
                    "authMembers" to mapOf(senderUid to "push-sender", receiverUid to receiver))).awaitResult()
                settings.setChatNotifications(true)
                settings.recordRoom(code, false)
                settings.pair(PairedRoom(code, false, "CI partner"))
                PushWork.refresh(context)
                val work = WorkManager.getInstance(context)
                val registered = withTimeoutOrNull(45_000) {
                    while (true) {
                        val infos = withContext(Dispatchers.IO) { work.getWorkInfosForUniqueWork("push-registration").get() }
                        if (PushState.knownRoom(context, code) && code in PushState.registered(context) &&
                            infos.any { it.state == WorkInfo.State.SUCCEEDED } && infos.all { it.state.isFinished }) break
                        delay(250)
                    }
                    true
                }
                assertEquals("Production worker must finish private receiver registration", true, registered)
                android.util.Log.i("CineSyncPushSmoke", "PASS: receiver registered through production settings and WorkManager")
                manager.cancel(201); manager.cancel(202)
                val key = "chat_${UUID.randomUUID()}"
                room.child("chat/$key").setValue(mapOf("id" to key, "from" to "push-sender", "type" to "CHAT",
                    "pushAt" to ServerValue.TIMESTAMP, "payload" to mapOf("name" to "CI partner", "text" to "Live FCM chat"))).awaitResult()
                val event = PushApi.room(code).put("kind", "chat").put("key", key)
                assertEquals(202, senderApi.post("events", event))
                awaitNotification(201, "Chat")
                android.util.Log.i("CineSyncPushSmoke", "PASS: real FCM chat received with no live room")
                assertEquals("Live FCM chat", manager.activeNotifications.first { it.id == 201 }.notification.extras.getCharSequence("android.text").toString())
                assertNull("Push must not start playback or create a room", RoomSession.current?.engine?.state?.value?.roomCode)
                manager.cancel(201)
                assertEquals(202, senderApi.post("events", event))
                delay(2000)
                assertFalse("Repeated request must not repost", manager.activeNotifications.any { it.id == 201 })
                val invite = "invite_${UUID.randomUUID()}"
                room.child("together/plans/invite").setValue(mapOf("id" to invite, "from" to "push-sender",
                    "name" to "CI partner", "at" to ServerValue.TIMESTAMP)).awaitResult()
                assertEquals(202, senderApi.post("events", PushApi.room(code).put("kind", "invite").put("key", invite)))
                awaitNotification(202, "Paired invitation")
                assertTrue(manager.activeNotifications.first { it.id == 202 }.notification.extras.getCharSequence("android.title").toString().contains("CI partner"))
                android.util.Log.i("CineSyncPushSmoke", "PASS: real FCM chat, dedup and invitation received with no live room")
            }
        } finally {
            withContext(NonCancellable) {
                settings.pair(previousPair)
                settings.setChatNotifications(previousNotifications)
                withTimeoutOrNull(20_000) { receiverApi?.post("unregister", PushApi.room(code)) }
                withTimeoutOrNull(20_000) { ownerDb?.reference?.child("rooms/$code")?.removeValue()?.awaitResult() }
                for (app in apps) {
                    withTimeoutOrNull(15_000) { FirebaseAuth.getInstance(app).currentUser?.delete()?.awaitResult() }
                    FirebaseDatabase.getInstance(app, checkNotNull(config.databaseUrl)).goOffline()
                    app.delete()
                }
                manager.cancel(201); manager.cancel(202)
            }
        }
    }
}
