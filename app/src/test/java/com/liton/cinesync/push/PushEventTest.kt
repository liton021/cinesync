package com.liton.cinesync.push

import org.junit.Assert.*
import org.junit.Test

class PushEventTest {
    private val now = 1_800_000_000_000L
    private val data = mapOf("v" to "1", "channel" to "preview", "room" to "ABCDEF", "kind" to "chat",
        "event" to "chat:phone:msg_1", "sender" to "phone", "name" to "Partner", "body" to "Ready?", "at" to "$now")
    @Test fun acceptsVersionedRoomScopedPayloadAndBoundsVisibleText() {
        val result = PushEvent.parse(data + ("body" to "a".repeat(2000)), "preview", now)!!
        assertEquals("ABCDEF", result.room)
        assertEquals(500, result.body.length)
        assertEquals("chat:phone:msg_1", result.event)
    }
    @Test fun rejectsWrongChannelVersionMalformedRoomAndUnrecognizedEvents() {
        for ((key, value) in listOf("v" to "2", "channel" to "stable", "room" to "../ABCDEF", "kind" to "PLAY",
            "event" to "invite:other", "sender" to "bad/sender", "body" to "", "at" to "not-a-number")) {
            assertNull("Reject invalid $key", PushEvent.parse(data + (key to value), "preview", now))
        }
    }
    @Test fun expiresInvitesSoonerThanChatAndRejectsFutureEvents() {
        assertNotNull(PushEvent.parse(data + ("at" to "${now - 3_600_001L}"), "preview", now))
        assertNull(PushEvent.parse(data + mapOf("kind" to "invite", "event" to "invite:id_1", "at" to "${now - 3_600_001L}"), "preview", now))
        assertNull(PushEvent.parse(data + ("at" to "${now - 86_400_001L}"), "preview", now))
        assertNull(PushEvent.parse(data + ("at" to "${now + 60_001L}"), "preview", now))
    }
}
