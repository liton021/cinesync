package com.liton.cinesync.sync.signaling

import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.liton.cinesync.data.PreferencesRoomCache
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.sync.MessageType
import com.liton.cinesync.sync.Payload
import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.QueueItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Opt-in SDK smoke test. Uses disposable identities and deletes only its own room. */
class FirebaseRoomSmokeTest {
    @Test fun createJoinReopenAndDeliverChat(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("firebaseSmoke") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = checkNotNull(FirebaseConfig.load(context))
        val suffix = UUID.randomUUID().toString()
        val code = "T" + suffix.replace("-", "").take(7).uppercase()
        val cacheJob = SupervisorJob()
        val phones = mutableListOf<Phone>()

        suspend fun phone(label: String): Phone {
            val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setApplicationId(checkNotNull(config.applicationId))
                .setApiKey(checkNotNull(config.apiKey))
                .setProjectId(config.projectId)
                .setDatabaseUrl(config.databaseUrl)
                .build(), "smoke-$suffix-$label")
            val db = FirebaseDatabase.getInstance(app, checkNotNull(config.databaseUrl))
            db.setPersistenceEnabled(false)
            val file = File(context.cacheDir, "smoke-$suffix-$label.preferences_pb")
            val cache = PreferencesRoomCache(PreferenceDataStoreFactory.create(
                scope = CoroutineScope(cacheJob), produceFile = { file },
            ))
            val id = "ci-$suffix-$label"
            val transport = FirebaseRoomTransport(context, id, { label }, cache, enqueuePush = { _, _ -> }) { db }
            val phone = Phone(id, app, db, transport, file)
            phones += phone
            withTimeout(20_000L) { FirebaseAuth.getInstance(app).signInAnonymously().awaitResult() }
            return phone
        }

        suspend fun awaitCondition(condition: () -> Boolean) = withTimeout(15_000L) {
            while (!condition()) delay(50)
        }

        try {
            withTimeout(90_000L) {
                val host = phone("host")
                val room = host.db.reference.child("rooms/$code")
                check(!room.child("meta").get().awaitResult().exists())
                val created = host.transport.openAsHost(code)
                created.exceptionOrNull()?.let { Log.e("CineSyncRelaySmoke", "Room creation failed", it) }
                assertTrue("Create room failed: ${created.exceptionOrNull()}", created.isSuccess)
                assertEquals(RoomRole.Host, host.transport.roomRole)
                assertEquals(1L, room.child("meta/members").get().awaitResult().childrenCount)

                val guest = phone("guest")
                val joined = guest.transport.joinAsGuest(code, "")
                assertTrue("Join room failed: ${joined.exceptionOrNull()}", joined.isSuccess)
                assertEquals(RoomRole.Guest, guest.transport.roomRole)

                val third = phone("third")
                assertTrue("A third phone must be rejected", third.transport.joinAsGuest(code, "").isFailure)
                assertEquals(2L, room.child("meta/members").get().awaitResult().childrenCount)

                val hostEvents = CopyOnWriteArrayList<RoomEvent>()
                val guestEvents = CopyOnWriteArrayList<RoomEvent>()
                val hostCollector = launch { host.transport.events().collect { hostEvents += it } }
                val guestCollector = launch { guest.transport.events().collect { guestEvents += it } }
                try {
                    awaitCondition { host.transport.partner.value != null && guest.transport.partner.value != null }
                    val message = SyncMessage(id = "smoke-chat", from = host.id, type = MessageType.CHAT,
                        roomTs = 0L, payload = Payload(text = "SDK delivery probe", name = "host"))
                    assertTrue(host.transport.sendChat(message))
                    val chatId = "${message.from}:${message.id}"
                    awaitCondition { guestEvents.filterIsInstance<RoomEvent.ChatHistory>().any {
                        it.messages.any { chat -> chat.id == message.id }
                    } }
                    awaitCondition { hostEvents.filterIsInstance<RoomEvent.ChatHistory>().any {
                        it.delivery[chatId] == ChatDelivery.DELIVERED
                    } }
                    guest.transport.markChatsSeen(setOf(chatId))
                    awaitCondition { hostEvents.filterIsInstance<RoomEvent.ChatHistory>().any { it.delivery[chatId] == ChatDelivery.SEEN } }
                    assertTrue(guest.transport.reactToChat(chatId, "❤️"))
                    awaitCondition { hostEvents.filterIsInstance<RoomEvent.ChatHistory>().any { it.reactions[chatId]?.get(guest.id) == "❤️" } }
                    assertFalse(guest.transport.editChat(chatId, "Not mine"))
                    assertTrue(host.transport.editChat(chatId, "Updated probe"))
                    awaitCondition { guestEvents.filterIsInstance<RoomEvent.ChatHistory>().any { history ->
                        history.messages.any { it.payload.text == "Updated probe" && it.payload.editedAt != null } &&
                            history.reactions[chatId]?.get(guest.id) == "❤️"
                    } }
                    assertTrue(hostEvents.filterIsInstance<RoomEvent.ChatHistory>().last().delivery[chatId] == ChatDelivery.SEEN)
                    val togetherHost = TogetherStore(host.id) { host.db }
                    val togetherGuest = TogetherStore(guest.id) { guest.db }
                    val plans = CopyOnWriteArrayList<TogetherState>()
                    val observe = launch { togetherGuest.observe(code).collect { plans += it } }
                    val night = System.currentTimeMillis() + 600_000L
                    try {
                        togetherHost.invite(code, "Host")
                        togetherHost.schedule(code, night)
                        togetherHost.remember(code, "movie", WatchMemory("Our movie", night - 700_000, 10))
                        awaitCondition { plans.lastOrNull()?.let { it.invite?.sender == "Host" && it.schedule == night &&
                            it.memories.singleOrNull()?.seconds == 10L } == true }
                        togetherHost.schedule(code, null)
                        awaitCondition { plans.last().schedule == null }
                    } finally { observe.cancelAndJoin() }
                    assertTrue(host.transport.addToQueue(QueueItem("probe", "https://example.com/next", "Next video", "host")))
                    awaitCondition { guestEvents.filterIsInstance<RoomEvent.Queue>().lastOrNull()?.items?.size == 1 }
                    val queueId = guestEvents.filterIsInstance<RoomEvent.Queue>().last().items.single().id
                    assertTrue(guest.transport.removeFromQueue(queueId))
                    awaitCondition { hostEvents.filterIsInstance<RoomEvent.Queue>().lastOrNull()?.items?.isEmpty() == true }

                    host.transport.saveRoomState(SavedRoomState("https://example.com/movie", 82_000L,
                        durationMs = 500_000L, paused = false))
                    withTimeout(15_000L) {
                        while (room.child("playback/positionMs").get().awaitResult().value != 82_000L) delay(50)
                    }
                } finally {
                    host.transport.close()
                    guest.transport.close()
                    hostCollector.cancelAndJoin()
                    guestCollector.cancelAndJoin()
                }

                val reopened = host.transport.openAsHost(code)
                assertTrue("Reopen failed: ${reopened.exceptionOrNull()}", reopened.isSuccess)
                assertEquals(82_000L, host.transport.loadRoomState()?.positionMs)
                assertEquals("https://example.com/movie", host.transport.loadRoomState()?.url)
                Log.i("CineSyncRelaySmoke", "Create, join, two-phone limit, chat receipt and saved room restore passed")
            }
        } finally {
            phones.forEach { it.transport.close() }
            val host = phones.firstOrNull()
            if (host != null) {
                runCatching { withTimeout(10_000L) {
                    val room = host.db.reference.child("rooms/$code")
                    if (room.child("meta/hostId").get().awaitResult().value == host.id) room.removeValue().awaitResult()
                } }.onFailure { Log.w("CineSyncRelaySmoke", "Probe room cleanup failed", it) }
            }
            for (phone in phones) {
                runCatching { withTimeout(10_000L) { FirebaseAuth.getInstance(phone.app).currentUser?.delete()?.awaitResult() } }
                phone.db.goOffline()
                phone.app.delete()
            }
            cacheJob.cancelAndJoin()
            phones.forEach { it.cacheFile.delete() }
        }
    }

    private data class Phone(
        val id: String, val app: FirebaseApp, val db: FirebaseDatabase,
        val transport: FirebaseRoomTransport, val cacheFile: File,
    )
}
