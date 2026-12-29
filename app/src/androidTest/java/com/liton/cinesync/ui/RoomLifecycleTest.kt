package com.liton.cinesync.ui

import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.app.RemoteInput
import android.graphics.Bitmap
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.liton.cinesync.*
import com.liton.cinesync.R
import com.liton.cinesync.data.Profile
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Uses the actual Activity, service and PiP window with a local relay and media fixture. */
class RoomLifecycleTest {
    // The WebView and SystemUI run in real time. An always-advancing video can
    // keep Compose's test idler busy indefinitely on software-rendered devices.
    private fun await(timeout: Long, condition: () -> Boolean) = runBlocking {
        withTimeout(timeout) { while (!condition()) delay(80) }
    }
    private class Relay : RoomTransport by LocalRoomTransport() {
        val incoming = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 32)
        val replies = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun events() = incoming
        override suspend fun send(message: SyncMessage) = Unit
        override suspend fun sendChat(message: SyncMessage): Boolean { replies += message.payload.text.orEmpty(); return true }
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
        val device = UiDevice.getInstance(instrumentation)
        Configurator.getInstance().setWaitForIdleTimeout(500L)
        fun label(text: String) = checkNotNull(device.wait(Until.findObject(By.pkg(context.packageName).text(text)), 10_000)) {
            capture("lifecycle-missing-label")
            device.dumpWindowHierarchy(File(context.getExternalFilesDir("screenshots"), "lifecycle-missing-label.xml"))
            "Missing app text: $text"
        }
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
                      ctx.fillRect((frame++*10)%600,100,40,160)},100);
                    let video=document.querySelector('video');video.srcObject=canvas.captureStream(10);video.muted=true;video.play();
                    </script></body>
                """.trimIndent(), "text/html", "UTF-8", null)
            }
            await(15_000) { session.engine.state.value.localPlayer.hooked && !session.engine.state.value.localPlayer.paused }
            label("Room chat")
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            fun videoProperty(property: String): String {
                val result = CompletableFuture<String>()
                instrumentation.runOnMainSync {
                    session.player.webView().evaluateJavascript("document.querySelector('video').$property") { result.complete(it) }
                }
                return result.get(5, TimeUnit.SECONDS)
            }
            fun videoTime() = videoProperty("currentTime").toDouble()
            fun tapNotification(text: String, title: String = text, screenshot: String? = null) {
                // Tap through SystemUI to exercise Android's user-initiated
                // notification launch, including its background-start permission.
                assertTrue(device.openNotification())
                val notification = checkNotNull(device.wait(Until.findObject(By.textContains(text)), 10_000)) {
                    "The notification must be visible in Android's notification shade: $text"
                }
                // BigTextStyle may use android:id/big_text instead of android:id/text.
                // The child title is stable across collapsed and expanded content.
                val child = By.res("android", "title").text(title)
                if (notification.resourceName == "com.android.systemui:id/notification_text" && !device.hasObject(child)) {
                    // Auto-group summaries repeat child text but launch the
                    // app's launcher intent. Expand and tap the actual message.
                    var group = notification.parent
                    var expanded = false
                    while (group != null && !expanded) {
                        val expand = group.findObject(By.res("android", "expand_button"))
                            ?: group.findObject(By.res("com.android.systemui", "expand_button"))
                            ?: group.findObject(By.desc("Expand"))
                        if (expand != null) { expand.click(); expanded = true } else group = group.parent
                    }
                    check(expanded) { "Could not expand the notification group" }
                }
                check(device.wait(Until.hasObject(child), 10_000)) { "Missing individual notification for $title" }
                val body = if (title == text) child else By.res(java.util.regex.Pattern.compile("android:id/(text|big_text)")).textContains(text)
                val item = device.wait(Until.findObject(body), 10_000)
                if (screenshot != null) capture(screenshot)
                val request = activity.openRoomRequest
                checkNotNull(item) { "Missing message body for $title" }.click()
                await(10_000) { activity.openRoomRequest > request }
            }
            val playerIdentity = session.player
            val beforePip = videoTime()
            scenario.onActivity { it.configureRoomPip(true, false); it.enterRoomPip() }
            await(10_000) { activity.isInPictureInPictureMode }
            assertTrue(device.wait(Until.gone(By.pkg(context.packageName).text("Room chat")), 10_000))
            assertSame(playerIdentity, RoomSession.current?.player)
            await(8_000) { videoTime() > beforePip + 1.5 }
            capture("picture-in-picture")
            tapNotification("CineSync · LIFECY")
            await(10_000) { !activity.isInPictureInPictureMode && session.appVisible }
            label("Room chat")

            // Disable auto-PiP for this part, then really put the Activity behind Home.
            scenario.onActivity { it.configureRoomPip(false, true) }
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
            await(10_000) { !session.appVisible }
            relay.incoming.tryEmit(RoomEvent.Message(SyncMessage(id = "reply", from = "partner", type = MessageType.CHAT,
                roomTs = 0, payload = Payload(text = "Ready?", name = "Sam"))))
            await(10_000) { manager.activeNotifications.any { it.id == 201 } }
            val action = manager.activeNotifications.first { it.id == 201 }.notification.actions.single()
            val answer = Intent()
            RemoteInput.addResultsToIntent(action.remoteInputs, answer, Bundle().apply { putCharSequence("reply", "Yes!") })
            action.actionIntent.send(context, 0, answer)
            await(10_000) { relay.replies.contains("Yes!") && manager.activeNotifications.none { it.id == 201 } }
            assertFalse(session.appVisible)
            relay.incoming.tryEmit(RoomEvent.Message(SyncMessage(id = "background", from = "partner", type = MessageType.CHAT,
                roomTs = 0, payload = Payload(text = "Message while CineSync is in the background", name = "Sam"))))
            await(10_000) { manager.activeNotifications.any { it.id == 201 } }
            assertEquals("LIFECY", session.engine.state.value.roomCode)
            tapNotification("Message while CineSync", "Sam", "background-chat-notification")
            await(10_000) { session.appVisible && manager.activeNotifications.none { it.id == 201 } }
            Log.i("CineSyncLifecycle", "Returned from the individual chat notification")
            assertSame(session, RoomSession.current)
            assertEquals("LIFECY", session.engine.state.value.roomCode)
            label("Message while CineSync is in the background")
            capture("room-from-notification")
            scenario.onActivity {
                it.startActivity(Intent(it, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Watch this https://example.org/next"))
            }
            await(10_000) { activity.sharedLink == "https://example.org/next" }
            label(context.getString(R.string.watch_link))
            label("https://example.org/next")
            capture("share-into-room")
            assertEquals("https://example.com/lifecycle-fixture", session.engine.state.value.contentUrl)
            label(context.getString(R.string.cancel_action)).click()
            await(5_000) { activity.sharedLink == null }
            // State changes before the dialog window finishes dismissing. Do
            // not send the next menu tap through a still-closing modal window.
            assertTrue(device.wait(Until.gone(By.pkg(context.packageName).text(context.getString(R.string.watch_link))), 5_000))
            instrumentation.uiAutomation.waitForIdle(500, 5_000)
            assertEquals("LIFECY", session.engine.state.value.roomCode)
            // Verify that the production room menu reaches the movie tools and
            // that a break actually pauses the attached site player.
            relay.incoming.tryEmit(RoomEvent.Message(SyncMessage(id = "arrive", from = "partner", type = MessageType.HELLO,
                roomTs = 0, payload = Payload(name = "Sam"))))
            await(5_000) { session.engine.state.value.partnerPresent }
            val menu = By.desc("Room actions")
            if (!device.hasObject(menu)) checkNotNull(device.wait(Until.findObject(By.desc("Video surface")), 5_000)).click()
            checkNotNull(device.wait(Until.findObject(menu), 5_000)).click()
            label(context.getString(R.string.movie_night)).click()
            assertTrue(label(context.getString(R.string.pair_phone)).isEnabled)
            label(context.getString(R.string.memories))
            capture("movie-night")
            assertEquals("false", videoProperty("paused"))
            label(context.getString(R.string.break_minutes, 2)).click()
            await(5_000) { session.engine.state.value.breakUntilMs != null && session.engine.state.value.manualResume }
            await(5_000) { videoProperty("paused") == "true" }
            Log.i("CineSyncLifecycle", "The same room displays the background message; leaving")
            scenario.onActivity { session.leave() }
            await(5_000) { manager.activeNotifications.none { it.id in setOf(200, 201) } }
            assertNull(session.engine.state.value.roomCode)
            Log.i("CineSyncLifecycle", "Room, service and notifications cleared")
        }
    }
}
