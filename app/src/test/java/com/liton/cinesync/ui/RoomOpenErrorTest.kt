package com.liton.cinesync.ui

import com.liton.cinesync.ui.screens.roomOpenErrorMessage
import org.junit.Assert.*
import org.junit.Test

class RoomOpenErrorTest {
    @Test fun backendRejectionIsNotPresentedAsLostInternet() {
        val permission = IllegalStateException("Firebase request failed", Exception("Permission denied"))
        val message = roomOpenErrorMessage(permission, "ABCDEF", true)
        assertTrue(message.contains("denied access"))
        assertTrue(message.contains("Firebase room rules"))
        assertFalse(message.contains("Check your connection"))
    }

    @Test fun unknownFailuresDoNotBlameTheNetworkOrExposeInternalDetails() {
        val message = roomOpenErrorMessage(IllegalStateException("internal library detail"), "ABCDEF", false)
        assertEquals("Couldn’t join ABCDEF. Please try again.", message)
    }

    @Test fun missingRoomAndFullRoomExplainHowToRecover() {
        val missing = roomOpenErrorMessage(IllegalArgumentException("Room ABCDEF was not found"), "ABCDEF", false)
        val full = roomOpenErrorMessage(IllegalStateException("This room already belongs to two phones"), "ABCDEF", false)
        assertTrue(missing.contains("Check the code"))
        assertTrue(full.contains("different pair"))
    }
}
