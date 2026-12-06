package com.liton.cinesync.sync

/**
 * NTP-style offset estimation between two devices, using the room transport as
 * the wire. See docs/SYNC_PROTOCOL.md §1.
 *
 *   A t0 ──────────────► B t1
 *                        B t2
 *   A t3 ◄──────────────
 *
 *   rtt    = (t3 - t0) - (t2 - t1)
 *   offset = ((t1 - t0) + (t2 - t3)) / 2
 *
 * offset converts local -> room time:  roomTime = localNow + offset
 */
class ClockSync {

    private data class Sample(val offsetMs: Long, val rttMs: Long)

    private val samples = ArrayDeque<Sample>()
    private val pending = HashMap<String, Long>()

    @Volatile
    private var offsetMs: Long = 0L

    @Volatile
    private var hasEstimate: Boolean = false

    /** Local time at which a CLOCK_REQ was emitted, keyed by message id. */
    fun onRequestSent(id: String, t0: Long) {
        pending[id] = t0
        // Don't let abandoned requests leak.
        if (pending.size > 32) pending.remove(pending.keys.first())
    }

    /** @return the sample's offset, or null if the packet looked invalid. */
    fun onReplyArrived(id: String, t1: Long, t2: Long, t3: Long): Long? {
        val t0 = pending.remove(id) ?: return null
        val rtt = (t3 - t0) - (t2 - t1)
        if (rtt < 0 || rtt > 5_000) return null
        val offset = ((t1 - t0) + (t2 - t3)) / 2L

        samples.addLast(Sample(offset, rtt))
        while (samples.size > 7) samples.removeFirst()

        // Prefer the lowest-RTT half — those samples suffered least queueing.
        val sorted = samples.sortedBy { it.rttMs }
        val keep = sorted.take(maxOf(1, sorted.size / 2 + 1))
        offsetMs = keep.map { it.offsetMs }.sorted().let { it[it.size / 2] }
        hasEstimate = true
        return offset
    }

    fun localToRoom(localNow: Long): Long = localNow + offsetMs
    fun roomToLocal(roomTs: Long): Long = roomTs - offsetMs

    fun isReady(): Boolean = hasEstimate
    fun currentOffset(): Long = offsetMs
    fun sampleCount(): Int = samples.size

    fun reset() {
        samples.clear()
        pending.clear()
        offsetMs = 0L
        hasEstimate = false
    }
}
