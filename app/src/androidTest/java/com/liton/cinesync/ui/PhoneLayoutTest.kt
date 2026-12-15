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
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.ui.screens.BrowserScreen
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.screens.NameSetupScreen
import com.liton.cinesync.ui.screens.RoomScreen
import com.liton.cinesync.ui.screens.SettingsScreen
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.web.PlayerWebView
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
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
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
        compose.onNodeWithText("VX9ZNT").assertIsDisplayed()
        compose.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("Ready!", sent) }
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
        control("Watch in landscape").assertIsDisplayed()
        compose.runOnIdle { check(!leftRoom && paused && position == seeks.single()) }
    }

    @Test fun playingVideoKeepsAdvancingThroughFullscreenAndBack() {
        lateinit var player: PlayerWebView
        var detaches = 0
        var paused by mutableStateOf(false)
        compose.setContent {
            val context = LocalContext.current
            val view = remember {
                PlayerWebView(context).apply {
                    player = this
                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) = Unit
                        override fun onViewDetachedFromWindow(v: View) { detaches++ }
                    })
                    setCinemaMode(true)
                    // A real HTML video track, generated offline by the WebView.
                    webView().loadDataWithBaseURL("https://fixture.test/", """
                        <video muted playsinline></video><script>
                        const v = document.querySelector('video');
                        const canvas = document.createElement('canvas');
                        const ctx = canvas.getContext('2d');
                        setInterval(() => ctx.fillRect(0, 0, 100, 100), 100);
                        v.srcObject = canvas.captureStream(10);
                        v.play();
                        </script>
                    """.trimIndent(), "text/html", "UTF-8", null)
                }
            }
            DisposableEffect(view) { onDispose { view.destroy() } }
            var orientation by remember { mutableStateOf<Int?>(null) }
            CinesyncTheme {
                RoomScreen(
                    roomCode = "VX9ZNT", webView = view, hasContent = true,
                    playerState = PlayerState(paused = paused, hooked = true),
                    statusMessage = null, chatMessages = emptyList(), partnerPresent = true,
                    partnerName = "Sam", relayReady = true, orientationLock = orientation,
                    onOrientationLockChange = { orientation = it }, onBack = { error("Left the room") },
                    onOpenBrowser = {}, onTogglePlay = { paused = !paused; view.send(PlayerCommand.Pause) },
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
            if (enter) compose.onNodeWithContentDescription("Watch in landscape").performClick()
            else compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            val target = if (enter) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) { compose.activity.resources.configuration.orientation == target }
            compose.waitForIdle()
            assertEquals(0, detaches)
        }
        compose.waitUntil(10_000) { position() > 0.2 }
        for (enter in listOf(true, false)) {
            val before = position()
            rotate(enter)
            compose.waitUntil(5_000) { position() > before + 0.3 }
            assertEquals("false", js("v.paused"))
        }
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.waitUntil(5_000) { js("v.paused") == "true" }
        rotate(true)
        rotate(false)
        assertEquals("true", js("v.paused"))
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
