package com.liton.cinesync.ui

import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.liton.cinesync.*
import com.liton.cinesync.data.Profile
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Uses the actual Activity, service and PiP window with a local relay and media fixture. */
class RoomLifecycleTest {
    @get:Rule val compose = createEmptyComposeRule()
    private class Relay : RoomTransport by LocalRoomTransport() {
        val incoming = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 32)
        override fun events() = incoming
        override suspend fun send(message: SyncMessage) = Unit
        override suspend fun sendChat(message: SyncMessage): Boolean = true
    }
    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val folder = instrumentation.targetContext.getExternalFilesDir("screenshots")!!
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun pipKeepsTheVideoAndBackgroundChatUsesTheSameRoomUntilLeaving() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
        runBlocking { SettingsRepository(context).setDisplayName("Nadia") }
        val relay = Relay()
        lateinit var session: RoomSession
        instrumentation.runOnMainSync {
            session = RoomSession.useLocalRelay(context, Profile("Nadia", "lifecycle-phone"), relay)
        }
        runBlocking { session.engine.createRoom("LIFECY") }
        // Keep the launch action identical to notification intents so
        // ActivityScenario can track the Activity after onNewIntent replaces it.
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)
            .setAction("com.liton.cinesync.OPEN_ROOM")).use { scenario ->
            scenario.onActivity {
                session.startBackgroundConnection()
                session.engine.loadUrl("https://example.com/lifecycle-fixture")
                // Replace the navigation immediately with a generated local video; no remote media is used.
                session.player.webView().loadDataWithBaseURL("https://example.com", """
                    <body style='margin:0;background:#25213c'><video style='width:100%;height:100%'></video><script>
                    let canvas=document.createElement('canvas');canvas.width=640;canvas.height=360;
                    let ctx=canvas.getContext('2d'),frame=0;
                    setInterval(()=>{ctx.fillStyle='#25213c';ctx.fillRect(0,0,640,360);ctx.fillStyle='#b5a2ff';
                      ctx.fillRect((frame++*4)%600,100,40,160)},40);
                    let video=document.querySelector('video');video.srcObject=canvas.captureStream(25);video.muted=true;video.play();
                    </script></body>
                """.trimIndent(), "text/html", "UTF-8", null)
            }
            compose.waitUntil(15_000) { session.engine.state.value.localPlayer.hooked && !session.engine.state.value.localPlayer.paused }
            compose.onNodeWithText("Room chat").assertIsDisplayed()
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            fun videoTime(): Double {
                val result = CompletableFuture<String>()
                instrumentation.runOnMainSync {
                    session.player.webView().evaluateJavascript("document.querySelector('video').currentTime") { result.complete(it) }
                }
                return result.get(5, TimeUnit.SECONDS).toDouble()
            }
            val device = UiDevice.getInstance(instrumentation)
            fun tapNotification(text: String, screenshot: String? = null) {
                // Tap through SystemUI to exercise Android's user-initiated
                // notification launch, including its background-start permission.
                assertTrue(device.openNotification())
                val notification = checkNotNull(device.wait(Until.findObject(By.textContains(text)), 10_000)) {
                    "The notification must be visible in Android's notification shade: $text"
                }
                if (screenshot != null) capture(screenshot)
                notification.click()
            }
            val playerIdentity = session.player
            val beforePip = videoTime()
            scenario.onActivity { it.configureRoomPip(true, false); it.enterRoomPip() }
            compose.waitUntil(10_000) { activity.isInPictureInPictureMode }
            compose.onNodeWithText("Room chat").assertDoesNotExist()
            assertSame(playerIdentity, RoomSession.current?.player)
            compose.waitUntil(8_000) { videoTime() > beforePip + 1.5 }
            capture("picture-in-picture")
            tapNotification("CineSync · LIFECY")
            compose.waitUntil(10_000) { !activity.isInPictureInPictureMode && session.appVisible }
            compose.onNodeWithText("Room chat").assertIsDisplayed()

            // Disable auto-PiP for this part, then really put the Activity behind Home.
            scenario.onActivity { it.configureRoomPip(false, true) }
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
            compose.waitUntil(10_000) { !session.appVisible }
            relay.incoming.tryEmit(RoomEvent.Message(SyncMessage(id = "background", from = "partner", type = MessageType.CHAT,
                roomTs = 0, payload = Payload(text = "Message while CineSync is in the background", name = "Sam"))))
            compose.waitUntil(10_000) { manager.activeNotifications.any { it.id == 201 } }
            assertEquals("LIFECY", session.engine.state.value.roomCode)
            tapNotification("Message while CineSync", "background-chat-notification")
            compose.waitUntil(10_000) { session.appVisible && manager.activeNotifications.none { it.id == 201 } }
            scenario.onActivity { session.leave() }
            compose.waitUntil(5_000) { manager.activeNotifications.none { it.id in setOf(200, 201) } }
            assertNull(session.engine.state.value.roomCode)
        }
    }
}
