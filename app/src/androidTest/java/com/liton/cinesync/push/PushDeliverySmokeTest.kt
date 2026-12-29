package com.liton.cinesync.push

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.messaging.FirebaseMessaging
import com.liton.cinesync.RoomSession
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.awaitResult
import kotlinx.coroutines.*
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
        suspend fun awaitNotification(id: Int) = withTimeout(90_000) {
            while (manager.activeNotifications.none { it.id == id }) delay(250)
        }
        try {
            withTimeout(210_000) {
                val (senderDb, senderApi) = phone("sender"); ownerDb = senderDb
                val (receiverDb, api) = phone("receiver"); receiverApi = api
                val senderUid = FirebaseAuth.getInstance(senderDb.app).currentUser!!.uid
                val receiverUid = FirebaseAuth.getInstance(receiverDb.app).currentUser!!.uid
                val meta = mapOf("hostId" to "push-sender", "members" to mapOf("push-sender" to true),
                    "authMembers" to mapOf(senderUid to "push-sender"))
                val room = senderDb.reference.child("rooms/$code")
                room.child("meta").setValue(meta).awaitResult()
                receiverDb.reference.child("rooms/$code/meta").setValue(mapOf("hostId" to "push-sender",
                    "members" to mapOf("push-sender" to true, "push-receiver" to true),
                    "authMembers" to mapOf(senderUid to "push-sender", receiverUid to "push-receiver"))).awaitResult()
                val messaging = FirebaseMessaging.getInstance()
                val token = withTimeout(45_000) { messaging.token.awaitResult() }
                PushState.configure(context, true, setOf(code), code)
                manager.cancel(201); manager.cancel(202)
                assertEquals("Private emulator registration", 200,
                    api.post("register", PushApi.room(code).put("token", token).put("invites", true)))
                val key = "chat_${UUID.randomUUID()}"
                room.child("chat/$key").setValue(mapOf("id" to key, "from" to "push-sender", "type" to "CHAT",
                    "pushAt" to ServerValue.TIMESTAMP, "payload" to mapOf("name" to "CI partner", "text" to "Live FCM chat"))).awaitResult()
                val event = PushApi.room(code).put("kind", "chat").put("key", key)
                assertEquals(202, senderApi.post("events", event))
                awaitNotification(201)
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
                awaitNotification(202)
                assertTrue(manager.activeNotifications.first { it.id == 202 }.notification.extras.getCharSequence("android.title").toString().contains("CI partner"))
                android.util.Log.i("CineSyncPushSmoke", "PASS: real FCM chat, dedup and invitation received with no live room")
            }
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(20_000) { receiverApi?.post("unregister", PushApi.room(code)) }
                withTimeoutOrNull(20_000) { ownerDb?.reference?.child("rooms/$code")?.removeValue()?.awaitResult() }
                for (app in apps) {
                    withTimeoutOrNull(15_000) { FirebaseAuth.getInstance(app).currentUser?.delete()?.awaitResult() }
                    FirebaseDatabase.getInstance(app, checkNotNull(config.databaseUrl)).goOffline()
                    app.delete()
                }
                manager.cancel(201); manager.cancel(202)
                PushState.configure(context, true, emptySet(), null)
            }
        }
    }
}
