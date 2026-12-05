package dev.cinesync.sync

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse

class DriftControllerTest {
    private val controller = DriftController()

    @Test fun smallDriftIgnored() {
        assertEquals(Correction.None, controller.evaluate(10_200, 10_000, true, 0))
    }

    @Test fun behindPlayerGetsFastNudge() {
        assertEquals(Correction.Nudge(1.03), controller.evaluate(9_000, 10_000, true, 0))
    }

    @Test fun aheadPlayerGetsSlowNudge() {
        assertEquals(Correction.Nudge(0.97), controller.evaluate(11_000, 10_000, true, 0))
    }

    @Test fun largeDriftSeeks() {
        assertEquals(Correction.Seek(10_000), controller.evaluate(12_000, 10_000, true, 0))
    }

    @Test fun pausedPlayerSeeksInsteadOfNudging() {
        assertEquals(Correction.Seek(10_000), controller.evaluate(11_000, 10_000, false, 0))
    }

    @Test fun nudgeDurationEventuallyFallsBackToSeek() {
        assertTrue(controller.evaluate(9_000, 10_000, true, 0) is Correction.Nudge)
        assertEquals(Correction.Seek(10_000), controller.evaluate(9_000, 10_000, true, 10_001))
    }
}
