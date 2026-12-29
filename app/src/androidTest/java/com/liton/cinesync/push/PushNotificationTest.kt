package com.liton.cinesync.push

import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** No Firebase/network calls: exercise the exact receiver and Android notification path. */
class PushNotificationTest {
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
        val room = "PUSHAA"
        val id = UUID.randomUUID().toString()
        val data = mapOf("v" to "1", "channel" to PushState.channel, "room" to room, "kind" to "chat",
            "event" to "chat:partner:$id", "sender" to "partner", "name" to "Push partner", "body" to "Cold push message", "at" to "${System.currentTimeMillis()}")
        try {
            instrumentation.runOnMainSync { RoomSession.current?.leave() }
            WorkManager.getInstance(context).cancelUniqueWork("push-registration").result.get()
            PushState.configure(context, true, setOf(room), room)
            manager.cancel(201)
            PushNotifications.receive(context, data)
            awaitNotice(manager, 201, true)
            assertTrue(manager.activeNotifications.any { it.id == 201 })
            assertNull("Receiving push must not create a room", RoomSession.current?.engine?.state?.value?.roomCode)
            manager.cancel(201)
            awaitNotice(manager, 201, false)
            PushNotifications.receive(context, data)
            assertFalse("A delayed copy must not repost", manager.activeNotifications.any { it.id == 201 })
            PushState.configure(context, false, setOf(room), room)
            PushNotifications.receive(context, data + ("event" to "chat:partner:${UUID.randomUUID()}"))
            assertFalse(manager.activeNotifications.any { it.id == 201 })
            PushState.configure(context, true, setOf(room), null)
            val invite = data + mapOf("kind" to "invite", "event" to "invite:$id")
            PushNotifications.receive(context, invite)
            assertFalse(manager.activeNotifications.any { it.id == 202 })
            PushState.configure(context, true, setOf(room), room)
            PushNotifications.receive(context, invite)
            awaitNotice(manager, 202, true)
            assertTrue(manager.activeNotifications.any { it.id == 202 })
            assertFalse(PushState.claim(context, room, "invite:$id"))
        } finally {
            manager.cancel(201); manager.cancel(202)
            PushState.configure(context, true, emptySet(), null)
        }
    }

    @Test fun coldTapIsOneShotSurvivesRecreationAndDoesNotJoinOrPlay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        runBlocking { SettingsRepository(context).setDisplayName("Push reviewer") }
        instrumentation.runOnMainSync { RoomSession.current?.leave() }
        PushState.configure(context, true, setOf("PUSHBB"), null)
        try {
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
        } finally { PushState.configure(context, true, emptySet(), null) }
    }
}
