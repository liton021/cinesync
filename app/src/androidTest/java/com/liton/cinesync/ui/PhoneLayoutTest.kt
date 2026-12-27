package com.liton.cinesync.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import android.util.Base64
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.liton.cinesync.R
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.sync.ChatMessage
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.ui.components.ChatPanel
import com.liton.cinesync.sync.MessageType
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.sync.PlayerHost
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.sync.SyncEngine
import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.ui.screens.BrowserScreen
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.screens.NameSetupScreen
import com.liton.cinesync.ui.screens.RoomScreen
import com.liton.cinesync.ui.screens.SettingsScreen
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.web.AgentEventListener
import com.liton.cinesync.web.PlayerWebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Exercise the real phone layout with local fixtures, without contacting a room. */
class PhoneLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Compose can be idle just before the first frame or an IME transition
        // reaches the display. Wait for Android's windows to settle as well.
        instrumentation.uiAutomation.waitForIdle(600, 6000)
        val folder = instrumentation.targetContext.getExternalFilesDir("screenshots")
        var frame: Bitmap? = null
        // SurfaceFlinger may return one black frame immediately after rotation.
        // Retry capture until rendering arrives; keep the blank-screen assertion.
        compose.waitUntil(5_000) {
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            val colors = mutableSetOf<Int>()
            for (y in 40 until bitmap.height - 40 step 24) {
                for (x in 24 until bitmap.width - 24 step 24) colors += bitmap.getPixel(x, y)
            }
            if (colors.size > 8) { frame = bitmap; true } else { bitmap.recycle(); false }
        }
        val bitmap = checkNotNull(frame) { "Screenshot $name is blank; the emulator must support rendering" }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun showPlaybackControls() {
        if (compose.onAllNodesWithContentDescription("Open browser").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("Video surface").performClick()
        }
    }

    @Test fun nameEntry() {
        var saved = ""
        compose.setContent { CinesyncTheme { NameSetupScreen { saved = it } } }
        val action = compose.onNodeWithText("Continue")
        action.assertIsNotEnabled()
        capture("welcome")
        compose.onNode(hasSetTextAction()).performTextInput("  Nadia ")
        action.performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Nadia", saved) }
    }

    @Test fun joinKeepsTheCodeWhenTheRoomCannotBeReached() {
        val now = System.currentTimeMillis()
        val history = listOf(
            RoomHistoryEntry("VX9ZNT", now - 120000, true),
            RoomHistoryEntry("QZ5YAT", now - 3600000, false),
            RoomHistoryEntry("KY63JN", now - 86400000, false),
        )
        compose.setContent {
            CinesyncTheme {
                HomeScreen("Nadia", history, onOpenSettings = {}, onOpenRoom = { _, _ ->
                    Result.failure(IllegalStateException("Offline"))
                })
            }
        }
        capture("home")
        compose.onNodeWithText("Join with code").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("vx9 znt")
        capture("join")
        compose.onNodeWithText("Join room").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("VX9ZNT")
        compose.onNodeWithText("Couldn’t join VX9ZNT", substring = true).assertIsDisplayed()
    }

    @Test fun chatStaysReachableWhenTypingAndKeepsEachSenderOnTheirSide() {
        var sent = ""
        compose.setContent {
            val context = LocalContext.current
            val player = remember { PlayerWebView(context) }
            DisposableEffect(player) { onDispose { player.destroy() } }
            var draft by remember { mutableStateOf("") }
            var selected by remember { mutableStateOf(false) }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = player, hasContent = selected,
                    playerState = PlayerState(positionMs = 821000, durationMs = 6085000, hooked = true),
                    statusMessage = null,
                    chatMessages = listOf(
                        ChatMessage("a:1", "Ready for movie night?", false, "Sam"),
                        ChatMessage("b:1", "Got the popcorn 🍿", true, "Nadia"),
                        ChatMessage("c:1", "Let’s go!", false, "Maya"),
                    ),
                    partnerPresent = true, partnerName = "Sam", relayReady = true,
                    orientationLock = null, onOrientationLockChange = {}, onBack = {},
                    onOpenBrowser = { selected = true }, onTogglePlay = {}, onSeekBy = {}, onSeekTo = {},
                    chatDraft = draft, onChatDraftChange = { draft = it }, onSendChat = { sent = it },
                )
            }
        }
        capture("room")
        val mine = compose.onNodeWithText("Got the popcorn 🍿").getUnclippedBoundsInRoot()
        val theirs = compose.onNodeWithText("Let’s go!").getUnclippedBoundsInRoot()
        check(mine.left > theirs.left)
        compose.onNodeWithText("Choose a video").performClick()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        capture("player")
        compose.onNode(hasSetTextAction()).performClick().performTextInput("Ready!")
        capture("typing")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("Ready!", sent) }
    }

    @Test fun portraitControlsStayInsideThePictureAndHideAfterThreeIdleSeconds() {
        var position by mutableLongStateOf(821_000L)
        var toggles = 0
        val seeks = mutableListOf<Long>()
        compose.setContent {
            val context = LocalContext.current
            val player = remember {
                val bytes = context.resources.openRawResource(R.drawable.movie_night).use { it.readBytes() }
                val poster = Base64.encodeToString(bytes, Base64.NO_WRAP)
                PlayerWebView(context).apply {
                    webView().loadDataWithBaseURL(null,
                        "<body style='margin:0;background:black'><video style='width:100%;height:100%;object-fit:cover' poster='data:image/webp;base64,$poster'></video>",
                        "text/html", "UTF-8", null)
                }
            }
            DisposableEffect(player) { onDispose { player.destroy() } }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = player, hasContent = true,
                    playerState = PlayerState(positionMs = position, durationMs = 6_085_000, paused = true, hooked = true),
                    statusMessage = null, chatMessages = listOf(
                        ChatMessage("sam:1", "Ready for movie night?", false, "Sam"),
                        ChatMessage("me:1", "Got the popcorn 🍿", true, "Nadia", ChatDelivery.SEEN),
                        ChatMessage("sam:2", "I love the music in this scene", false, "Sam"),
                        ChatMessage("me:2", "Me too!", true, "Nadia", ChatDelivery.DELIVERED),
                        ChatMessage("sam:3", "Shall we start?", false, "Sam"),
                    ),
                    partnerPresent = true, partnerName = "Sam", relayReady = true,
                    orientationLock = null, onOrientationLockChange = {}, onBack = {}, onOpenBrowser = {},
                    onTogglePlay = { toggles++ }, onSeekBy = { position += it },
                    onSeekTo = { seeks += it; position = it },
                    chatDraft = "", onChatDraftChange = {}, onSendChat = {},
                )
            }
        }
        val video = compose.onNodeWithTag("room-video").getUnclippedBoundsInRoot()
        val aspect = (video.right - video.left).value / (video.bottom - video.top).value
        check(kotlin.math.abs(aspect - 16f / 9f) < .02f)
        check(video.top.value < 1f) { "A toolbar is taking space above the video: $video" }
        for (label in listOf("Play", "Video position", "Open browser", "Room actions", "Watch in landscape")) {
            val bounds = compose.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            check(bounds.top >= video.top && bounds.bottom <= video.bottom) { "$label is outside the video: $bounds" }
        }
        val leave = compose.onNodeWithText("Leave").getUnclippedBoundsInRoot()
        check(leave.top >= video.top && leave.bottom <= video.bottom) { "Leave is outside the video: $leave" }
        val chatTop = compose.onNodeWithText("Room chat").getUnclippedBoundsInRoot().top.value
        check(chatTop - video.bottom.value < 32f) { "Controls are taking space above chat" }
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        capture("portrait-controls")

        // A paused video should also leave the picture unobstructed after idle.
        compose.mainClock.advanceTimeBy(3_300)
        compose.onNodeWithContentDescription("Play").assertDoesNotExist()
        val beforeDoubleTap = position
        compose.onNodeWithContentDescription("Video surface").performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .85f, height * .5f)) }
        compose.runOnIdle { assertEquals(beforeDoubleTap + 10_000, position); assertEquals(0, toggles) }
        compose.mainClock.advanceTimeBy(3_300)
        compose.onNodeWithContentDescription("Video surface").performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .15f, height * .5f)) }
        compose.runOnIdle { assertEquals(beforeDoubleTap, position) }
        compose.onNodeWithText("1:41:25").performClick()
        compose.onNodeWithText("Ends around", substring = true).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(3_300)
        compose.onNodeWithContentDescription("Open browser").assertDoesNotExist()
        compose.onNodeWithText("Leave").assertDoesNotExist()
        compose.onNodeWithText("Room chat").assertIsDisplayed()
        capture("portrait-chat")
        compose.onNodeWithContentDescription("Video surface").performClick()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription("Forward 10 seconds").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()

        // Holding the timeline longer than the timeout must not dismiss it or
        // seek until the finger lifts. Touching the picture never toggles play.
        compose.onNodeWithContentDescription("Video position").performTouchInput {
            down(center)
            moveTo(centerRight)
        }
        compose.mainClock.advanceTimeBy(3_500)
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        compose.runOnIdle { check(seeks.isEmpty() && toggles == 0) }
        compose.onNodeWithContentDescription("Video position").performTouchInput { up() }
        compose.runOnIdle { check(seeks.size == 1 && toggles == 0) }
        compose.mainClock.advanceTimeBy(3_300)
        compose.onNodeWithContentDescription("Play").assertDoesNotExist()
    }

    @Test fun leaveButtonAndSystemBackRequireYesAndNoConfirmation() {
        var leaves = 0
        compose.setContent {
            val context = LocalContext.current
            val player = remember { PlayerWebView(context) }
            DisposableEffect(player) { onDispose { player.destroy() } }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = player, hasContent = false,
                    playerState = PlayerState(), statusMessage = null,
                    chatMessages = listOf(ChatMessage("a:1", "Keep this conversation", false, "Sam")),
                    partnerPresent = true, partnerName = "Sam", relayReady = true,
                    orientationLock = null, onOrientationLockChange = {}, onBack = { leaves++ },
                    onOpenBrowser = {}, onTogglePlay = {}, onSeekBy = {}, onSeekTo = {},
                    chatDraft = "Unsent message", onChatDraftChange = {}, onSendChat = {},
                )
            }
        }
        fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Leave").assertIsDisplayed().performClick()
        compose.onNodeWithText("Do you want to leave?").assertIsDisplayed()
        compose.onNodeWithText("Yes").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, leaves) }
        capture("leave-room")
        compose.onNodeWithText("No").performClick()
        compose.onNodeWithText("Do you want to leave?").assertDoesNotExist()
        compose.onNodeWithText("Keep this conversation").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextContains("Unsent message")
        compose.runOnIdle { assertEquals(0, leaves) }
        back()
        // Back while the dialog is showing cancels, just like No.
        compose.onNodeWithText("Do you want to leave?").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Do you want to leave?").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Do you want to leave?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, leaves) }
        compose.onNodeWithText("Leave").performClick()
        compose.onNodeWithText("Yes").performClick()
        compose.runOnIdle { assertEquals(1, leaves) }
    }

    @Test fun fullscreenControlsSurviveRotationAndChat() {
        var leftRoom = false
        var position by mutableLongStateOf(821_000L)
        var paused by mutableStateOf(true)
        var unread by mutableIntStateOf(0)
        val seeks = mutableListOf<Long>()
        compose.setContent {
            val context = LocalContext.current
            // A local poster keeps the controller legible against a bright scene.
            val player = remember {
                val bytes = context.resources.openRawResource(R.drawable.movie_night).use { it.readBytes() }
                val poster = Base64.encodeToString(bytes, Base64.NO_WRAP)
                PlayerWebView(context).apply {
                    webView().loadDataWithBaseURL(null,
                        "<body style='margin:0;background:black'><video style='width:100%;height:100%;object-fit:cover' poster='data:image/webp;base64,$poster'></video>",
                        "text/html", "UTF-8", null)
                }
            }
            DisposableEffect(player) { onDispose { player.destroy() } }
            var orientation by remember { mutableStateOf<Int?>(null) }
            var draft by remember { mutableStateOf("") }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = player, hasContent = true,
                    playerState = PlayerState(positionMs = position, durationMs = 6_085_000, paused = paused, hooked = true),
                    statusMessage = null, chatMessages = listOf(
                        ChatMessage("a:1", "Love this scene!", false, "Sam"),
                        ChatMessage("b:1", "Me too", true, "Nadia"),
                    ),
                    partnerPresent = true, partnerName = "Sam", relayReady = true,
                    orientationLock = orientation, onOrientationLockChange = { orientation = it },
                    onBack = { leftRoom = true }, onOpenBrowser = {}, onTogglePlay = { paused = !paused },
                    onSeekBy = { position += it }, onSeekTo = { seeks += it; position = it },
                    chatDraft = draft, onChatDraftChange = { draft = it }, onSendChat = {},
                    unreadChatCount = unread, onChatRead = { unread = 0 },
                )
            }
        }
        val config = compose.activity.resources
        fun control(label: String) = compose.onNodeWithContentDescription(label)
        control("Watch in landscape").performClick()
        compose.waitUntil(10_000) { config.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        compose.onNodeWithText("Room chat").assertDoesNotExist()
        control("Play").assertIsDisplayed()
        compose.onNodeWithText("Leave").performClick()
        compose.onNodeWithText("Do you want to leave?").assertIsDisplayed()
        compose.onNodeWithText("No").performClick()
        control("Leave landscape").assertIsDisplayed()
        compose.runOnIdle { check(!leftRoom) }
        control("Forward 10 seconds").performClick()
        compose.onNodeWithText("13:51").assertIsDisplayed()
        control("Back 10 seconds").performClick()
        compose.onNodeWithText("13:41").assertIsDisplayed()
        capture("fullscreen")
        // Drive the slider through its accessibility action: the touch gesture
        // is the same release-to-seek path, without depending on emulator drag
        // timing.
        control("Video position").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        compose.runOnIdle {
            check(seeks.size == 1 && seeks.single() == 3_042_500L && paused) {
                "seeks=$seeks paused=$paused"
            }
        }
        compose.runOnIdle { unread = 2 }
        control("Show chat").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2 unread messages"))
            .performClick()
        compose.onNodeWithText("Room chat").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, unread) }
        val chatRight = control("Close chat").getUnclippedBoundsInRoot().right
        check(chatRight < control("Play").getUnclippedBoundsInRoot().left)
        control("Play").performClick()
        compose.mainClock.advanceTimeBy(3_500)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Room chat").assertDoesNotExist()
        control("Pause").assertDoesNotExist()
        compose.runOnIdle { unread = 1 }
        control("Show chat").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(0, unread) }
        control("Pause").performClick()
        capture("fullscreen-chat")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Room chat").assertDoesNotExist()
        control("Leave landscape").performClick()
        compose.waitUntil(10_000) { config.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
        showPlaybackControls()
        control("Watch in landscape").assertIsDisplayed()
        compose.runOnIdle { check(!leftRoom && paused && position == seeks.single()) }
    }

    @Test fun chatShowsDeliveryChangesAndRetriesAFailedBubbleInPlace() {
        var delivery by mutableStateOf(ChatDelivery.SENDING)
        var retried = ""
        val wrapped = "হেডফোনটা লাগিয়ে নিই।\nএকটু দাঁড়াও।"
        val latest = "এবার চালাও! 🍿"
        compose.setContent {
            CinesyncTheme {
                ChatPanel(
                    messages = listOf(
                        ChatMessage("sam:1", "শুরু করব?", false, "Sam"),
                        ChatMessage("me:1", wrapped, true, delivery = ChatDelivery.SEEN),
                        ChatMessage("sam:2", "ঠিক আছে", false, "Sam"),
                        ChatMessage("me:2", "Ready!", true, delivery = ChatDelivery.DELIVERED),
                        ChatMessage("me:3", latest, true, delivery = delivery),
                    ),
                    draft = "", onDraftChange = {}, onSend = {},
                    onRetry = { retried = it; delivery = ChatDelivery.SENDING },
                )
            }
        }
        fun status(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label)
        val bubble = compose.onNodeWithText(latest)
        bubble.assertIsDisplayed().assert(status("Sending…"))
        val initial = bubble.getUnclippedBoundsInRoot()
        val ready = compose.onNodeWithText("Ready!").getUnclippedBoundsInRoot()
        assertEquals("Consecutive outgoing bubbles should touch", ready.bottom, initial.top)
        check(compose.onNodeWithText("ঠিক আছে").getUnclippedBoundsInRoot().bottom < ready.top) {
            "A change of sender should still separate the groups"
        }
        compose.runOnIdle { delivery = ChatDelivery.FAILED }
        bubble.assert(status("Failed to send")).performClick()
        compose.runOnIdle { assertEquals("me:3", retried) }
        bubble.assert(status("Sending…"))
        compose.runOnIdle { delivery = ChatDelivery.SENT }
        bubble.assert(status("Sent"))
        val text = compose.onNodeWithText(latest, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tick = compose.onNode(status("Sent"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        check(tick.left >= text.right && tick.top < text.bottom && tick.right <= initial.right)
        val lines = compose.onNodeWithText(wrapped, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val seen = compose.onNode(status("Seen"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        check(seen.left < lines.right && seen.top > lines.top && seen.top < lines.bottom) {
            "Seen ticks should follow the shorter final line: $seen vs $lines"
        }
        capture("chat-delivery")
        compose.runOnIdle { delivery = ChatDelivery.DELIVERED }
        bubble.assert(status("Delivered"))
        compose.runOnIdle { delivery = ChatDelivery.SEEN }
        bubble.assert(status("Seen"))
        assertEquals(initial, bubble.getUnclippedBoundsInRoot())
    }

    private class Relay : RoomTransport by LocalRoomTransport() {
        private val inbox = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 32)
        lateinit var other: Relay
        var heartbeats = 0
        override fun events() = inbox
        override suspend fun send(message: SyncMessage) {
            if (message.type == MessageType.HEARTBEAT) heartbeats++
            other.inbox.emit(RoomEvent.Message(message))
        }
    }

    @Test fun playingVideoKeepsAdvancingThroughFullscreenAndBack() {
        lateinit var player: PlayerWebView
        var detaches = 0
        val hostRelay = Relay()
        val guestRelay = Relay()
        hostRelay.other = guestRelay
        guestRelay.other = hostRelay
        val guestCommands = mutableListOf<PlayerCommand>()
        val guestPlayer = object : PlayerHost {
            override fun load(url: String) = Unit
            override fun send(command: PlayerCommand) { guestCommands += command }
        }
        compose.setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val view = remember {
                PlayerWebView(context).apply {
                    player = this
                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) = Unit
                        override fun onViewDetachedFromWindow(v: View) { detaches++ }
                    })
                }
            }
            val host = remember { SyncEngine(view, hostRelay, scope) }
            val guest = remember { SyncEngine(guestPlayer, guestRelay, scope) }
            val state by host.state.collectAsState()
            LaunchedEffect(view) {
                host.createRoom("VX9ZNT")
                guest.joinRoom("VX9ZNT")
                guest.setPlayerState(PlayerState(hooked = true, paused = false))
                view.setAgentListener(object : AgentEventListener {
                    override fun onPlayerState(state: PlayerState) = host.setPlayerState(state)
                    override fun onAgentReady(hooks: Int) = Unit
                    override fun onAgentMissing(reason: String) = Unit
                    override fun onBuffering(stalled: Boolean) = Unit
                    override fun onPlaybackBlocked(reason: String) = Unit
                    override fun onCinemaStatus(enabled: Boolean, available: Boolean) = Unit
                    override fun onCinemaUnavailable(reason: String) = Unit
                    override fun onAgentLog(level: String, message: String) = Unit
                })
                view.setCinemaMode(true)
                view.setSiteVolumeMax(true)
                // Model a responsive site that collapses its player when the
                // viewport shrinks and pauses every subsequent play attempt.
                view.webView().loadDataWithBaseURL("https://fixture.test/", """
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <video muted playsinline></video><script>
                    const v = document.querySelector('video');
                    const canvas = document.createElement('canvas');
                    const ctx = canvas.getContext('2d');
                    setInterval(() => ctx.fillRect(0, 0, 100, 100), 100);
                    v.srcObject = canvas.captureStream(10);
                    let widest = innerWidth;
                    let interruptions = 0;
                    function checkSurface() {
                      widest = Math.max(widest, innerWidth);
                      if (innerWidth < widest * 0.7 || interruptions > 0) {
                        if (interruptions > 0) interruptions--;
                        v.pause();
                      }
                    }
                    window.addEventListener('resize', checkSurface);
                    v.addEventListener('playing', checkSurface);
                    v.play();
                    </script>
                """.trimIndent(), "text/html", "UTF-8", null)
                while (true) {
                    delay(1500)
                    view.send(PlayerCommand.GetState)
                }
            }
            DisposableEffect(view) { onDispose { host.leave(); guest.leave(); view.destroy() } }
            var orientation by remember { mutableStateOf<Int?>(null) }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = view, hasContent = true,
                    playerState = state.localPlayer,
                    statusMessage = null, chatMessages = emptyList(), partnerPresent = true,
                    partnerName = "Sam", relayReady = true, orientationLock = orientation,
                    onOrientationLockChange = { orientation = it }, onBack = { error("Left the room") },
                    onOpenBrowser = {}, onTogglePlay = host::togglePlayback,
                    onSeekBy = {}, onSeekTo = {}, chatDraft = "", onChatDraftChange = {}, onSendChat = {},
                )
            }
        }
        fun js(expression: String): String {
            val result = CompletableFuture<String>()
            compose.runOnUiThread { player.webView().evaluateJavascript(expression) { result.complete(it) } }
            return result.get(3, TimeUnit.SECONDS)
        }
        fun position() = js("v.currentTime").toDoubleOrNull() ?: 0.0
        fun rotate(enter: Boolean) {
            if (enter) {
                showPlaybackControls()
                compose.onNodeWithContentDescription("Watch in landscape").performClick()
            }
            else compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            val target = if (enter) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) { compose.activity.resources.configuration.orientation == target }
            compose.waitForIdle()
            assertEquals(0, detaches)
        }
        fun assertAdvancing(seconds: Double) {
            val before = position()
            compose.waitUntil(10_000) { position() > before + seconds }
            assertEquals("false", js("v.paused"))
        }
        compose.waitUntil(10_000) { position() > 0.6 }
        val viewport = js("[innerWidth,innerHeight]")
        rotate(true)
        assertAdvancing(0.5)
        assertEquals(viewport, js("[innerWidth,innerHeight]"))
        rotate(false)
        assertEquals(viewport, js("[innerWidth,innerHeight]"))
        assertAdvancing(4.5)
        // Player time is real; the engine's coroutine delays use Compose's
        // test clock. Wait for the actual heartbeat condition on that clock.
        compose.mainClock.advanceTimeUntil(6_000) { hostRelay.heartbeats >= 2 }
        compose.runOnIdle {
            check(hostRelay.heartbeats >= 2) { "No heartbeats after rotation" }
            check(guestCommands.none { it is PlayerCommand.PauseAt || it is PlayerCommand.SeekTo && !it.resumePlaying })
        }
        showPlaybackControls()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.waitUntil(5_000) { js("v.paused") == "true" }
        rotate(true)
        rotate(false)
        assertEquals("true", js("v.paused"))
        js("interruptions = 2")
        showPlaybackControls()
        compose.onNodeWithContentDescription("Play").performClick()
        assertAdvancing(3.0)
        assertEquals("0", js("interruptions"))
        compose.runOnIdle {
            assertEquals(1, guestCommands.count { it is PlayerCommand.PauseAt })
            assertEquals(1, guestCommands.count { it is PlayerCommand.PlayAt })
        }
    }

    @Test fun webViewUsesAChromeCompatibleBrowserIdentity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var userAgent = ""
        instrumentation.runOnMainSync {
            val view = PlayerWebView(instrumentation.targetContext)
            userAgent = view.webView().settings.userAgentString
            view.destroy()
        }
        check(userAgent.contains("Chrome/")) { "Missing Chrome engine in UA: $userAgent" }
        check(!userAgent.contains("; wv")) { "WebView marker still present: $userAgent" }
        check(!userAgent.contains("Version/4.0")) { "Legacy WebView marker still present: $userAgent" }
    }

    @Test fun roomKeepsScanningAfterABlockedAppLinkBeforeUnload() {
        lateinit var player: PlayerWebView
        compose.setContent {
            val context = LocalContext.current
            val view = remember { PlayerWebView(context).also { player = it } }
            DisposableEffect(view) { onDispose { view.destroy() } }
            LaunchedEffect(view) {
                view.setCinemaMode(true)
                view.webView().loadDataWithBaseURL(
                    "https://fixture.test/",
                    """
                        <meta name="viewport" content="width=device-width,initial-scale=1">
                        <script>
                        setTimeout(() => {
                          window.dispatchEvent(new Event('beforeunload'));
                          setTimeout(() => {
                            const canvas = document.createElement('canvas');
                            const ctx = canvas.getContext('2d');
                            setInterval(() => ctx.fillRect(0, 0, 100, 100), 100);
                            const v = document.createElement('video');
                            v.muted = true;
                            v.playsInline = true;
                            v.srcObject = canvas.captureStream(10);
                            document.body.appendChild(v);
                            v.play();
                          }, 250);
                        }, 250);
                        </script>
                    """.trimIndent(),
                    "text/html", "UTF-8", null,
                )
            }
        }
        fun js(expression: String): String {
            val result = CompletableFuture<String>()
            compose.runOnUiThread { player.webView().evaluateJavascript(expression) { result.complete(it) } }
            return result.get(3, TimeUnit.SECONDS)
        }
        compose.waitUntil(10_000) {
            js("""document.querySelectorAll('video[data-cinesync-active="true"]').length""") == "1"
        }
        assertEquals("false", js("document.querySelector('video').paused"))
    }

    @Test fun openPastedLinkInRoom() {
        var opened = ""
        compose.setContent {
            val context = LocalContext.current
            val browser = remember { PlayerWebView(context).apply { loadBlank() } }
            DisposableEffect(browser) { onDispose { browser.destroy() } }
            CinesyncTheme { BrowserScreen(browser, "", {}, { opened = it }) }
        }
        capture("browser")
        val action = compose.onNodeWithText("Open in room")
        action.assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("example.org/movie")
        action.performClick()
        compose.runOnIdle { assertEquals("https://example.org/movie", opened) }
    }

    @Test fun renameRequiresANonemptyName() {
        var saved = ""
        compose.setContent {
            CinesyncTheme { SettingsScreen("Nadia", AdBlockMode.BUILT_IN, {}, { saved = it }, {}) }
        }
        capture("settings")
        compose.onNodeWithContentDescription("Edit display name").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextClearance()
        val action = compose.onNodeWithText("Save changes")
        action.assertIsNotEnabled()
        field.performTextInput("Alex")
        action.performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Alex", saved) }
    }
}
