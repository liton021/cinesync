package com.liton.cinesync.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.screens.NameSetupScreen
import com.liton.cinesync.ui.theme.CinesyncTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Exercise the real phone layout with local fixtures, without contacting a room. */
class PhoneLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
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
}
