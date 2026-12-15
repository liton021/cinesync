package com.liton.cinesync.ui

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.sync.ChatMessage
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.ui.screens.BrowserScreen
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.screens.NameSetupScreen
import com.liton.cinesync.ui.screens.RoomScreen
import com.liton.cinesync.ui.screens.SettingsScreen
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.web.PlayerWebView
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Exercise the real phone layout with local fixtures, without contacting a room. */
class PhoneLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun matchAppKeyboardMode() {
        compose.runOnUiThread {
            compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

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
                    onOpenBrowser = { selected = true }, onTogglePlay = {}, onSeekBy = {},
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
