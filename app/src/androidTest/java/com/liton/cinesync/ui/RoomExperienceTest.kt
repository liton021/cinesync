package com.liton.cinesync.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.*
import com.liton.cinesync.data.ChatWidth
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.ui.components.ChatPanel
import com.liton.cinesync.ui.screens.RoomScreen
import com.liton.cinesync.ui.screens.PlayerOptions
import com.liton.cinesync.ui.screens.FilmPreferences
import com.liton.cinesync.data.WatchPreferences
import com.liton.cinesync.data.ContinueFilm
import com.liton.cinesync.data.PairedRoom
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.web.PlayerWebView
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

class RoomExperienceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val folder = instrumentation.targetContext.getExternalFilesDir("screenshots")!!
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun visibleMessagesSeenTypingReplyReactionAndLongDraft() {
        val seen = mutableSetOf<String>()
        var response: Pair<String, ChatReply?>? = null
        var reaction: Pair<String, String>? = null
        var draft by mutableStateOf("")
        compose.setContent {
            CinesyncTheme {
                ChatPanel(messages = (0..30).map { ChatMessage("sam:$it", "Message $it", false, "Sam") } +
                    ChatMessage("me:1", "Already seen", true, delivery = ChatDelivery.SEEN),
                    draft = draft, onDraftChange = { draft = it }, onSend = {},
                    partnerTyping = true, partnerName = "Sam", onMessagesVisible = { seen += it },
                    onSendReply = { text, quoted -> response = text to quoted }, onReact = { id, emoji -> reaction = id to emoji })
            }
        }
        compose.onNodeWithText("Already seen").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Seen"))
        assertEquals("Consecutive incoming bubbles should touch",
            compose.onNodeWithText("Message 29").getUnclippedBoundsInRoot().bottom,
            compose.onNodeWithText("Message 30").getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("Sam is typing…").assertIsDisplayed()
        compose.runOnIdle { assertTrue("An offscreen message must not be marked seen", "sam:0" !in seen) }
        compose.onNodeWithText("Message 30").performTouchInput { longClick() }
        capture("chat-message-actions")
        compose.onNodeWithText("Reply").performClick()
        compose.onNodeWithText("Replying to Sam").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("Replying now")
        capture("chat-reply")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.runOnIdle {
            assertEquals("Replying now", response?.first)
            assertEquals("sam:30", response?.second?.id)
        }
        compose.onNodeWithContentDescription("Video surface").assertDoesNotExist()
        // Clear focus/IME before opening the actions again.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        // The first gesture above checks long-press itself. Use the message's
        // accessibility action here so the IME closing cannot move its touch
        // coordinates to a different message during this reaction check.
        compose.onNodeWithText("Message 30").performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        compose.onNodeWithContentDescription("React with ❤️").performClick()
        compose.runOnIdle { assertEquals("sam:30" to "❤️", reaction) }
        compose.runOnIdle { draft = "a".repeat(1800) }
        compose.onNodeWithText("1800/2000").assertIsDisplayed()
        compose.onNodeWithContentDescription("Expand message editor").performClick()
        compose.onNodeWithContentDescription("Collapse message editor").assertIsDisplayed()
        capture("chat-long-message")
        compose.onNode(hasSetTextAction()).performTextReplacement("a".repeat(2050))
        compose.runOnIdle { assertEquals(CHAT_TEXT_LIMIT, draft.length) }
    }

    @Test fun readingHistoryStaysInPlaceAndNewMessagesHaveAJumpButton() {
        var messages by mutableStateOf((1..60).map { ChatMessage("sam:$it", "Message $it", false, "Sam") })
        compose.setContent {
            CinesyncTheme { ChatPanel(messages, "", {}, {}, modifier = Modifier.fillMaxWidth().height(360.dp)) }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        compose.onNodeWithText("Latest messages").assertIsDisplayed()
        compose.runOnIdle { messages = messages + ChatMessage("sam:61", "New reply", false, "Sam") }
        compose.onNodeWithText("New reply").assertDoesNotExist()
        compose.onNodeWithText("1 new message").assertIsDisplayed().performClick()
        compose.onNodeWithText("New reply").assertIsDisplayed()
        compose.onNodeWithText("1 new message").assertDoesNotExist()
    }

    @Test fun replyBySwipeEditOwnMessageAndSendStickerWithoutReplacingDraft() {
        var edit = ""
        var sticker = ""
        compose.setContent {
            CinesyncTheme {
                ChatPanel(listOf(ChatMessage("sam:2", "How about tonight?", false, "Sam"),
                    ChatMessage("me:3", "Nine works", true)), "Keep my draft", {}, {},
                    onEdit = { _, text -> edit = text; true }, onSticker = { key, _ -> sticker = key },
                    partnerPresent = true, onLive = { _, _ -> })
            }
        }
        compose.onNodeWithText("Nine works").performTouchInput { longClick() }
        compose.onNodeWithText("Edit message").performClick()
        compose.onNode(hasSetTextAction() and hasText("Nine works")).performTextReplacement("Ten works")
        compose.onNodeWithText("Save edit").performClick()
        compose.runOnIdle { assertEquals("Ten works", edit) }
        compose.onNodeWithContentDescription("Stickers").performClick()
        compose.onNodeWithText("Movie time!").assertIsDisplayed()
        compose.onNodeWithText("My heart…").assertIsDisplayed()
        capture("movie-stickers")
        compose.onNodeWithText("Movie time!").performClick()
        compose.runOnIdle { assertEquals("popcorn", sticker) }
        // Let the modal's dismissal finish before sending a drag to the bubble
        // behind it. The modal scrim otherwise consumes the first gesture.
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("How about tonight?").performTouchInput { swipeRight() }
        compose.waitUntil(3_000) { compose.onNodeWithText("Replying to Sam").isDisplayed() }
        compose.onNodeWithText("Replying to Sam").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextContains("Keep my draft")
        capture("chat-swipe-reply")
    }

    @Test fun pictureSheetShowsOnlyAvailableLevelsAndSavesOptions() {
        var choice: Int? = null
        var options by mutableStateOf(WatchPreferences())
        compose.setContent { CinesyncTheme {
            PlayerOptions(PlayerState(qualityOptions = listOf(360, 720)), options, { options = it }, { choice = it }, {})
        } }
        compose.onNodeWithText("1080p").assertDoesNotExist()
        compose.onNodeWithText("720p").performClick()
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.runOnIdle { assertEquals(720, choice); assertTrue(options.lowData) }
        capture("picture-and-data")
    }

    @Test fun bengaliWatchPreferencesRenderAndRemainUsableAtPhoneWidth() {
        var options by mutableStateOf(WatchPreferences(chatOpacity = 65))
        val config = android.content.res.Configuration(compose.activity.resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag("bn-BD"))
        }
        val localized = compose.activity.createConfigurationContext(config)
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides config) {
                CinesyncTheme {
                    androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(20.dp)) { FilmPreferences(options) { options = it } }
                    }
                }
            }
        }
        compose.onNodeWithText("ডেটা সাশ্রয়").assertIsDisplayed()
        compose.onNodeWithText("% অপাসিটি", substring = true).assertIsDisplayed()
        compose.onAllNodes(isToggleable())[1].performClick()
        compose.runOnIdle { assertTrue(options.glow && !options.lowData && options.chatOpacity == 65) }
        capture("picture-and-data-bn")
    }

    @Test fun homeShowsPairedRoomAndContinueWatchingUsesSavedRole() {
        var opened: Pair<String, Boolean>? = null
        compose.setContent { CinesyncTheme {
            HomeScreen("Nadia", emptyList(), {}, { code, host -> opened = code to host; Result.success(Unit) },
                films = listOf(ContinueFilm("ABCDEF", false, "The last train", 123_000, 300_000)),
                pair = PairedRoom("XYABCD", true, "Sam"))
        } }
        capture("home-continue")
        compose.onNodeWithText("Resume").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("ABCDEF" to false, opened) }
        compose.onNodeWithText("Our room · Sam").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("XYABCD" to true, opened) }
    }

    @Test fun rendererReplacementKeepsTheContainerAndRestoresTheBridge() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val player = PlayerWebView(instrumentation.targetContext)
            try {
                val before = player.webView()
                player.setCinemaMode(true)
                player.replaceRenderer()
                assertNotSame(before, player.webView())
                assertSame(player, player.webView().parent)
                assertTrue(player.webView().settings.javaScriptEnabled)
                assertEquals(1, player.childCount)
            } finally { player.destroy() }
        }
    }

    @Test fun roomActionsShowConnectionSyncQueueAndSavedWidthAndHideInPip() {
        var synced = 0
        var pip = false
        var inPip by mutableStateOf(false)
        var connected by mutableStateOf(true)
        var width by mutableStateOf(ChatWidth.NORMAL)
        var queued by mutableStateOf(listOf(QueueItem("first", "https://example.com/first", "First video", "Sam")))
        var selected = ""
        compose.setContent {
            val context = LocalContext.current
            val player = remember { PlayerWebView(context) }
            DisposableEffect(player) { onDispose { player.destroy() } }
            CinesyncTheme {
                RoomScreen("ABCDEF", player, PlayerState(hooked = true), hasContent = false,
                    statusMessage = null, chatMessages = emptyList(), partnerPresent = true, partnerName = "Sam",
                    relayReady = true, orientationLock = null, onOrientationLockChange = {}, onBack = {},
                    onOpenBrowser = {}, onTogglePlay = {}, onSeekBy = {}, onSeekTo = {}, chatDraft = "", onChatDraftChange = {},
                    onSendChat = {}, connectionStatus = ConnectionStatus.CONNECTED, networkAvailable = connected,
                    onSyncNow = { synced++ }, queueItems = queued,
                    onAddToQueue = { url, title -> queued = queued + QueueItem("second", url, title, "Me") },
                    onRemoveFromQueue = { id -> queued = queued.filterNot { it.id == id } },
                    onPlayQueued = { selected = it }, chatWidth = width, onChatWidthChange = { width = it },
                    canEnterPip = true, onEnterPip = { pip = true }, inPictureInPicture = inPip)
            }
        }
        compose.onNodeWithText("Connected to Sam").assertIsDisplayed()
        compose.onNodeWithContentDescription("Room actions").performClick()
        capture("room-actions")
        compose.onNodeWithText("Sync now").performClick()
        compose.runOnIdle { assertEquals(1, synced) }
        compose.onNodeWithContentDescription("Room actions").performClick()
        compose.onNodeWithText("Landscape chat width").performClick()
        compose.onNodeWithText("Wide").performClick()
        compose.runOnIdle { assertEquals(ChatWidth.WIDE, width) }
        compose.onNodeWithContentDescription("Room actions").performClick()
        compose.onNodeWithText("Queue (1)").performClick()
        compose.onNodeWithText("First video").assertIsDisplayed()
        capture("watch-queue")
        compose.onNodeWithText("Play next").performClick()
        compose.runOnIdle { assertEquals("first", selected); connected = false }
        compose.onNodeWithText("Your phone is offline").assertIsDisplayed()
        compose.runOnIdle { inPip = true }
        compose.onNodeWithText("Room chat").assertDoesNotExist()
        compose.onNodeWithText("Leave").assertDoesNotExist()
        compose.onNodeWithTag("room-video").assertIsDisplayed()
        compose.runOnIdle { inPip = false }
        compose.onNodeWithText("Room chat").assertIsDisplayed()
    }
}
