package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The heartbeat of the instant-delivery socket.
 *
 * The fast path is only trusted when the server PROVES it is alive.
 * The proof used to be broken in two ways:
 *
 *  * the heartbeat went to the bare "phoenix" topic, and the server
 *    answers a heartbeat on a CHANNEL topic — so the answer never
 *    came and the app declared the fast path dead after a minute,
 *    while it was working perfectly;
 *
 *  * the answer to a JOIN is a "phx_reply" too, so counting every
 *    "phx_reply" as a heartbeat proved nothing after the first join.
 */
class RealtimeHeartbeatTest {

    @Test
    fun theHeartbeatGoesOnAJoinedChannelTopic() {
        // The server only answers a heartbeat on a channel topic.
        assertEquals(
            "realtime:nt:abc",
            RealtimeHeartbeat.topicFor(listOf("nt:abc"))
        )
    }

    @Test
    fun theFirstJoinedTopicIsUsed() {
        assertEquals(
            "realtime:nt:first",
            RealtimeHeartbeat.topicFor(listOf("nt:first", "nt:second"))
        )
    }

    @Test
    fun withNothingJoinedTheBareTopicIsUsed() {
        assertEquals("phoenix", RealtimeHeartbeat.topicFor(emptyList()))
        assertEquals("phoenix", RealtimeHeartbeat.topicFor(listOf("", "  ")))
    }

    @Test
    fun theAnswerToTheHeartbeatIsRecognisedByItsRef() {
        assertTrue(
            RealtimeHeartbeat.isHeartbeatReply(
                topic = "realtime:nt:abc",
                event = "phx_reply",
                ref = "42",
                heartbeatRef = "42"
            )
        )
    }

    @Test
    fun theAnswerToAJoinIsNotTheAnswerToTheHeartbeat() {
        // The join used the ref "7" and the heartbeat "42": the join
        // answer must not pass as the heartbeat.
        assertFalse(
            RealtimeHeartbeat.isHeartbeatReply(
                topic = "realtime:nt:abc",
                event = "phx_reply",
                ref = "7",
                heartbeatRef = "42"
            )
        )
    }

    @Test
    fun aMessagePingIsNotTheHeartbeat() {
        assertFalse(
            RealtimeHeartbeat.isHeartbeatReply(
                topic = "realtime:nt:abc",
                event = "msg",
                ref = "42",
                heartbeatRef = "42"
            )
        )
    }

    @Test
    fun theOldPhoenixAnswerStillCounts() {
        // An answer on the bare "phoenix" topic is the heartbeat
        // answer of the old way — it still proves the socket is alive.
        assertTrue(
            RealtimeHeartbeat.isHeartbeatReply(
                topic = "phoenix",
                event = "phx_reply",
                ref = "",
                heartbeatRef = ""
            )
        )
    }

    @Test
    fun withoutAKnownHeartbeatRefOnlyThePhoenixAnswerCounts() {
        assertFalse(
            RealtimeHeartbeat.isHeartbeatReply(
                topic = "realtime:nt:abc",
                event = "phx_reply",
                ref = "42",
                heartbeatRef = ""
            )
        )
    }
}
