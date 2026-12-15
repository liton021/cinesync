package com.liton.cinesync.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenShapeTest {

    @Test
    fun hysteresisKeepsWideAfterBarsAreHidden() {
        // 600x590 enters wide; hiding the bars makes the window 600x638 tall,
        // which must not flip the layout back.
        assertTrue(ScreenShape.useWideLayout(600, 590, wasWide = true))
        assertTrue(ScreenShape.useWideLayout(600, 638, wasWide = true))
    }

    @Test
    fun hysteresisStillLeavesWideForPortrait() {
        assertFalse(ScreenShape.useWideLayout(360, 800, wasWide = true))
    }

    @Test
    fun firstCompositionUsesPlainComparison() {
        assertTrue(ScreenShape.useWideLayout(800, 360, wasWide = false))
        assertFalse(ScreenShape.useWideLayout(600, 638, wasWide = false))
    }

    @Test
    fun portraitPhoneStaysSinglePane() {
        assertFalse(ScreenShape.isWide(360, 800))
    }

    @Test
    fun landscapePhoneUsesTwoPane() {
        assertTrue(ScreenShape.isWide(800, 360))
    }

    @Test
    fun squareWindowStaysSinglePane() {
        assertFalse(ScreenShape.isWide(600, 600))
    }

    @Test
    fun tabletPortraitStaysSinglePane() {
        assertFalse(ScreenShape.isWide(800, 1280))
    }

    @Test
    fun narrowLandscapeWindowClampsRailToMinimum() {
        assertEquals(260, ScreenShape.chatRailWidthDp(640))
    }

    @Test
    fun wideTabletClampsRailToMaximum() {
        assertEquals(380, ScreenShape.chatRailWidthDp(1280))
    }

    @Test
    fun midSizeWindowScalesRail() {
        assertEquals(324, ScreenShape.chatRailWidthDp(900))
    }

    @Test
    fun normalLandscapePhoneCanShowPlayerAndChatSideBySide() {
        assertTrue(ScreenShape.canSplitChat(800))
    }

    @Test
    fun narrowSplitScreenDoesNotSqueezePlaybackButtonsToFitChat() {
        assertFalse(ScreenShape.canSplitChat(400))
        assertFalse(ScreenShape.canSplitChat(480))
    }

    @Test
    fun splitLayoutAlwaysReservesEnoughRoomForTheControls() {
        for (width in 320..1200) {
            if (ScreenShape.canSplitChat(width)) {
                assertTrue(width - ScreenShape.chatRailWidthDp(width) >= 320)
            }
        }
    }

    @Test
    fun railAlwaysLeavesRoomForVideo() {
        val rail = ScreenShape.chatRailWidthDp(640)
        assertTrue("rail must leave half the width for video", rail <= 640 / 2)
    }
}
