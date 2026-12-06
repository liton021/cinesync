package com.liton.cinesync.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ClockSyncTest {

    @Test
    fun offsetIsMeasuredFromRttExchange() {
        // Symmetric one-way latency L = 1000, partner clock offset O = 1000.
        // A sends at t0=1000 -> B sees t1 = t0 + L + O = 3000, replies at t2=3000
        // -> A receives at t3 = t0 + 2L = 3000.
        // rtt = (t3 - t0) - (t2 - t1) = 2000, offset = 1000.
        val clock = ClockSync()
        clock.onRequestSent("req1", 1_000)
        val offset = clock.onReplyArrived("req1", 3_000, 3_000, 3_000)

        assertNotNull(offset)
        assertEquals(1_000L, clock.currentOffset())
        assertEquals(1, clock.sampleCount())
        assertEquals(true, clock.isReady())
    }

    @Test
    fun roomConversionRoundTrips() {
        val clock = ClockSync()
        clock.onRequestSent("r", 1_000)
        clock.onReplyArrived("r", 3_000, 3_000, 3_000) // offset = +1000

        val local = 50_000L
        val room = clock.localToRoom(local)
        assertEquals(local + 1_000L, room)
        assertEquals(local, clock.roomToLocal(room))
    }

    @Test
    fun impossibleSampleIsRejected() {
        val clock = ClockSync()
        clock.onRequestSent("bad", 0)
        // (t3 - t0) < (t2 - t1) => negative round-trip time
        assertNull(clock.onReplyArrived("bad", 5_000, 9_000, 1_000))
        assertEquals(0, clock.sampleCount())
        assertFalse(clock.isReady())
    }

    @Test
    fun unknownReplyIsRejected() {
        val clock = ClockSync()
        assertNull(clock.onReplyArrived("never-sent", 1, 2, 3))
    }
}
