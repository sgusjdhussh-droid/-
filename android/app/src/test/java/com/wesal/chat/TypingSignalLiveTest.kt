package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * LIVE test of the instant typing indicator, running the real Android
 * code (RealtimeSignal) against the real server:
 *
 *     wesal_set_typing -> writes the state -> realtime.send(event='typing')
 *                       -> websocket -> client
 *
 * It proves on the real server that:
 *
 *  1. the event reaches the subscriber's private topic,
 *  2. it carries no message content,
 *  3. the sequence number only ever grows (so the client can drop
 *     duplicates and out-of-order events),
 *  4. a "stopped typing" event arrives as well,
 *  5. the typing event does NOT trigger the message-ping path (it must
 *     not make the app sync a room for nothing).
 *
 * It is skipped unless WESAL_LIVE=1 (CI sets it), so an offline machine
 * does not produce a false failure.
 */
class TypingSignalLiveTest {

    private val baseUrl = AppConfig.SUPABASE_URL
    private val anonKey = AppConfig.SUPABASE_ANON_KEY

    private fun rpc(name: String, body: JSONObject): JSONObject {
        val conn = URL("$baseUrl/rest/v1/rpc/$name").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Authorization", "Bearer $anonKey")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        return JSONObject(text)
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("%02x".format(v))
        }
        return sb.toString()
    }

    @Test
    fun typingIsBroadcastAsAContentFreeOrderedEvent() {
        assumeTrue("live test disabled", System.getenv("WESAL_LIVE") == "1")

        val token = UUID.randomUUID().toString().replace("-", "")
        val topic = "nt:$token"
        val code = "CI-TYPING-" + UUID.randomUUID().toString().take(8).uppercase()
        val room = sha256Hex("wesal:v1:room:$code")
        val devA = "ci_typing_a_" + UUID.randomUUID().toString().take(8)
        val devB = "ci_typing_b_" + UUID.randomUUID().toString().take(8)

        var res = rpc(
            "wesal_create_room",
            JSONObject()
                .put("p_room_hash", room)
                .put("p_device_id", devA)
                .put("p_display_name_enc", "enc_a")
        )
        assertTrue("create room failed: $res", res.optBoolean("ok", false))

        res = rpc(
            "wesal_join_room",
            JSONObject()
                .put("p_room_hash", room)
                .put("p_device_id", devB)
                .put("p_display_name_enc", "enc_b")
        )
        assertTrue("join room failed: $res", res.optBoolean("ok", false))

        res = rpc(
            "wesal_set_notify_token",
            JSONObject()
                .put("p_room_hash", room)
                .put("p_device_id", devB)
                .put("p_token", token)
        )
        assertTrue("register notify token failed: $res", res.optBoolean("ok", false))

        val events = CopyOnWriteArrayList<TypingEvent>()
        val pings = CopyOnWriteArrayList<String>()
        val frames = CopyOnWriteArrayList<String>()
        val signal = RealtimeSignal(
            baseUrl = baseUrl,
            apiKey = anonKey,
            onPing = { roomHash -> pings.add(roomHash) },
            onTyping = { event -> events.add(event) },
            onFrame = { frame -> frames.add("IN: " + frame) }
        )
        try {
            signal.setTopics(setOf(topic))
            val connected = waitFor(20_000L) { signal.isConnected }
            if (!connected) {
                println(
                    "::error title=Typing live test::socket never connected; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("websocket did not connect", connected)

            // Give the join a moment to be processed by the server.
            Thread.sleep(1_200L)

            // --- 1) the partner starts typing -----------------------------
            val started = rpc(
                "wesal_set_typing",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", devA)
                    .put("p_is_typing", true)
            )
            assertTrue("set_typing failed: $started", started.optBoolean("ok", false))

            val arrived = waitFor(25_000L) { events.isNotEmpty() }
            if (!arrived) {
                println(
                    "::error title=Typing live test::no typing event within 25s; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("no typing event arrived within 25s", arrived)

            val first = events[0]
            assertEquals("typing event carried the wrong room", room, first.roomHash)
            assertTrue("typing event did not say 'typing'", first.typing)
            assertTrue("typing event had no sequence number", first.seq > 0L)

            // --- 2) the event carries no content --------------------------
            val raw = frames.joinToString(" ||| ")
            assertFalse("typing event leaked a message body", raw.contains("payload_enc"))
            assertFalse("typing event leaked the sender", raw.contains("sender_device_id"))

            // --- 3) a typing event is not a message ping ------------------
            assertTrue("a typing event must not trigger a room sync", pings.isEmpty())

            // --- 4) the sequence only grows -------------------------------
            val again = rpc(
                "wesal_set_typing",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", devA)
                    .put("p_is_typing", true)
            )
            assertTrue("second set_typing failed: $again", again.optBoolean("ok", false))
            val grew = waitFor(25_000L) { events.any { it.seq > first.seq } }
            assertTrue("the second typing event did not arrive", grew)
            assertTrue(
                "the sequence number did not grow",
                events.maxOf { it.seq } > first.seq
            )

            // --- 5) the partner stops typing -----------------------------
            val stopped = rpc(
                "wesal_set_typing",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", devA)
                    .put("p_is_typing", false)
            )
            assertTrue("third set_typing failed: $stopped", stopped.optBoolean("ok", false))
            val stoppedArrived = waitFor(25_000L) { events.any { !it.typing } }
            if (!stoppedArrived) {
                println(
                    "::error title=Typing live test::no stop event within 25s; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("no stop event arrived within 25s", stoppedArrived)

            // The state is on the server too, so the polling path still
            // works when the push is lost.
            val state = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", devB)
                    .put("p_after_rev", 0)
                    .put("p_passive", true)
            )
            assertTrue("sync failed: $state", state.optBoolean("ok", false))
            val partner = state.optJSONObject("partner")
            assertTrue("the partner state is missing", partner != null)
            assertTrue("the server did not clear the typing state", !partner!!.optBoolean("is_typing", true))
        } catch (e: Throwable) {
            println(
                "::error title=Typing live test::exception " + e.javaClass.simpleName +
                    ": " + e.message + " frames=" + frames.takeLast(6).joinToString(" ||| ")
            )
            throw e
        } finally {
            signal.shutdown()
        }
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(200L)
        }
        return condition()
    }
}
