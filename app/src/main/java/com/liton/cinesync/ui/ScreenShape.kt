package com.liton.cinesync.ui

import com.liton.cinesync.data.ChatWidth

/**
 * Pure layout decisions shared by the screens, so they can be unit tested
 * without a device.
 *
 * The room ships two shapes:
 *
 *  - **Single pane** — taller than wide: a 16:9 video with overlay controls,
 *    then chat filling the space underneath.
 *  - **Two pane** — wider than tall: a full-height video with overlay controls,
 *    and chat as a side rail.
 *
 * Width and height are the *window* size, not
 * [android.content.res.Configuration.orientation]. That keeps split-screen and
 * freeform windows honest: a half-screen-wide portrait window is still single
 * pane, and a rotated phone switches shape as soon as the window resizes.
 */
object ScreenShape {

    /**
     * Extra height the wide layout tolerates before switching back.
     *
     * The wide room hides the system bars, which makes the window taller. On a
     * window that is only slightly wider than tall, a naive `width > height`
     * test would flip between wide and single pane forever (hide bars → window
     * taller → not wide → show bars → wide → …). Keeping the previous answer
     * for a small band stops that oscillation.
     */
    const val WIDE_EXIT_MARGIN_DP = 80

    /** True when the window is wider than it is tall. */
    fun isWide(widthDp: Int, heightDp: Int): Boolean = widthDp > heightDp

    /**
     * The layout choice with hysteresis: entering the wide layout needs a wider
     * window, leaving it needs the window to become taller by
     * [WIDE_EXIT_MARGIN_DP].
     */
    fun useWideLayout(widthDp: Int, heightDp: Int, wasWide: Boolean): Boolean =
        if (wasWide) widthDp > heightDp - WIDE_EXIT_MARGIN_DP else isWide(widthDp, heightDp)

    /**
     * Width of the chat rail in the two-pane room: roughly a third of the
     * window, clamped so it never swallows the video on a small phone or turns
     * into a sliver on a tablet.
     */
    fun chatRailWidthDp(screenWidthDp: Int, preference: ChatWidth = ChatWidth.NORMAL): Int =
        (screenWidthDp * preference.fraction).toInt().coerceIn(preference.minimum, preference.maximum)

    // If splitting the window would squeeze the player controls, show chat
    // over the picture instead. Closing it restores the full controller.
    fun canSplitChat(widthDp: Int, preference: ChatWidth = ChatWidth.NORMAL): Boolean =
        widthDp - chatRailWidthDp(widthDp, preference) >= 320
}
