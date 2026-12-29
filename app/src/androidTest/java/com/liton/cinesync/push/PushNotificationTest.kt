package com.liton.cinesync.push

import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.PairedRoom
import com.liton.cinesync.data.SettingsRepository
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Injects local push payloads; the opt-in smoke test checks real FCM delivery. */
class PushNotificationTest {
    private fun awaitGate(condition: () -> Boolean) = runBlocking {
        kotlinx.coroutines.withTimeout(5_000) {
            while (!condition()) kotlinx.coroutines.delay(50)
        }
    }
    private fun awaitNotice(manager: NotificationManager, id: Int, present: Boolean) = runBlocking {
        kotlinx.coroutines.withTimeout(5_000) {
            while (manager.activeNotifications.any { it.id == id } != present) kotlinx.coroutines.delay(50)
        }
    }
    @Test fun coldMessageDedupOptOutAndUnpairedInvitesAreHandledLocally() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
        val manager = context.getSystemService(NotificationManager::class.java)
        val settings = SettingsRepository(context)
        val previousPair = runBlocking { settings.pairedRoom.first() }
        val previousNotifications = runBlocking { settings.chatNotifications.first() }
        val room = "PUSHAA"
        val id = UUID.randomUUID().toString()
        val data = mapOf("v" to "1", "channel" to PushState.channel, "room" to room, "kind" to "chat",
            "event" to "chat:partner:$id", "sender" to "partner", "name" to "Push partner", "body" to "Cold push message", "at" to "${System.currentTimeMillis()}")
        try {
            instrumentation.runOnMainSync { RoomSession.current?.leave() }
            runBlocking {
                settings.recordRoom(room, false)
                settings.setChatNotifications(true)
                settings.pair(PairedRoom(room, false, "Push partner"))
            }
            val event = checkNotNull(PushEvent.parse(data, PushState.channel, System.currentTimeMillis()))
            awaitGate { PushState.accepts(context, event) }
            manager.cancel(201); manager.cancel(202)
            awaitNotice(manager, 201, false)
            awaitNotice(manager, 202, false)
            PushNotifications.receive(context, data)
            awaitNotice(manager, 201, true)
            assertTrue(manager.activeNotifications.any { it.id == 201 })
            assertNull("Receiving push must not create a room", RoomSession.current?.engine?.state?.value?.roomCode)
            manager.cancel(201)
            awaitNotice(manager, 201, false)
            PushNotifications.receive(context, data)
            assertFalse("A delayed copy must not repost", manager.activeNotifications.any { it.id == 201 })
            runBlocking { settings.setChatNotifications(false) }
            awaitGate { !PushState.accepts(context, event) }
            PushNotifications.receive(context, data + ("event" to "chat:partner:${UUID.randomUUID()}"))
            assertFalse(manager.activeNotifications.any { it.id == 201 })
            runBlocking { settings.pair(null); settings.setChatNotifications(true) }
            val invite = data + mapOf("kind" to "invite", "event" to "invite:$id")
            val inviteEvent = checkNotNull(PushEvent.parse(invite, PushState.channel, System.currentTimeMillis()))
            awaitGate { PushState.accepts(context, event) && !PushState.accepts(context, inviteEvent) }
            PushNotifications.receive(context, invite)
            assertFalse(manager.activeNotifications.any { it.id == 202 })
            runBlocking { settings.pair(PairedRoom(room, false, "Push partner")) }
            awaitGate { PushState.accepts(context, inviteEvent) }
            PushNotifications.receive(context, invite)
            awaitNotice(manager, 202, true)
            assertTrue(manager.activeNotifications.any { it.id == 202 })
            assertFalse(PushState.claim(context, room, "invite:$id"))
        } finally {
            manager.cancel(201); manager.cancel(202)
            runBlocking { settings.pair(previousPair); settings.setChatNotifications(previousNotifications) }
        }
    }

    @Test fun coldTapIsOneShotSurvivesRecreationAndDoesNotJoinOrPlay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val settings = SettingsRepository(context)
        runBlocking {
            settings.setDisplayName("Push reviewer")
            settings.recordRoom("PUSHBB", false)
        }
        instrumentation.runOnMainSync { RoomSession.current?.leave() }
        // The real application/registration worker owns this gate. Persist the
        // fixture room instead of racing it with a temporary configure() call.
        awaitGate { PushState.knownRoom(context, "PUSHBB") }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)
            .setAction(PushNotifications.OPEN).putExtra("room", "PUSHBB")).use { scenario ->
            scenario.onActivity {
                assertEquals("PUSHBB", it.pushRoom)
                assertNull(RoomSession.current?.engine?.state?.value?.roomCode)
            }
            scenario.recreate()
            scenario.onActivity { assertEquals("PUSHBB", it.pushRoom); it.consumePush() }
            scenario.recreate()
            scenario.onActivity { assertNull(it.pushRoom) }
        }
    }
}
