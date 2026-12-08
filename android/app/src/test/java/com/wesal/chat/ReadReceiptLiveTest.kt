package com.wesal.chat

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The read-receipt signal, proven against the real server.
 *
 * When one side reads a message, the other side must see the tick
 * immediately — without waiting for the next safety sweep. The server
 * broadcasts a CONTENT-FREE "read" event on the account topic of the
 * partner, and the client turns it into the tick.
 *
 * The test walks the whole path:
 *   1. two phone accounts are registered (the account topic only exists
 *      for a registered account),
 *   2. the second one registers its account signal token,
 *   3. a direct conversation is opened and a message is sent,
 *   4. the first side marks that message as read,
 *   5. the "read" event must arrive on the second side's topic — with
 *      the room and nothing else.
 *
 * It is skipped unless WESAL_LIVE=1 (CI sets it), so an offline machine
 * does not produce a false failure.
 */
class ReadReceiptLiveTest {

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

    private fun tokenHash(): String = sha256Hex("wesal:v3:auth:" + UUID.randomUUID().toString())

    @Test
    fun readingAMessageTellsTheOtherSideRightAway() {
        assumeTrue("live test disabled", System.getenv("WESAL_LIVE") == "1")

        val tokenB = UUID.randomUUID().toString().replace("-", "").substring(0, 32)
        val topic = "nt:$tokenB"

        val digitsA = (0 until 8).map { (Math.random() * 10).toInt() }.joinToString("")
        val digitsB = (0 until 8).map { (Math.random() * 10).toInt() }.joinToString("")
        val phoneA = "+2015$digitsA"
        val phoneB = "+2016$digitsB"
        val hashA = sha256Hex("wesal:v3:phone:$phoneA")
        val hashB = sha256Hex("wesal:v3:phone:$phoneB")
        val tokA = tokenHash()
        val tokB = tokenHash()
        val accA = "ci_read_a_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val accB = "ci_read_b_" + UUID.randomUUID().toString().replace("-", "").take(10)

        var res = rpc(
            "wesal_register_phone",
            JSONObject()
                .put("p_phone_hash", hashA)
                .put("p_phone_display", phoneA)
                .put("p_display_name", "CI Reader A")
                .put("p_account_id", accA)
                .put("p_auth_token_hash", tokA)
                .put("p_identity_pub_spki", "A".repeat(120))
                .put("p_pin_verifier_hash", JSONObject.NULL)
                .put("p_priv_backup_enc", JSONObject.NULL)
        )
        assertTrue("register A failed: $res", res.optBoolean("ok", false))

        res = rpc(
            "wesal_register_phone",
            JSONObject()
                .put("p_phone_hash", hashB)
                .put("p_phone_display", phoneB)
                .put("p_display_name", "CI Reader B")
                .put("p_account_id", accB)
                .put("p_auth_token_hash", tokB)
                .put("p_identity_pub_spki", "B".repeat(120))
                .put("p_pin_verifier_hash", JSONObject.NULL)
                .put("p_priv_backup_enc", JSONObject.NULL)
        )
        assertTrue("register B failed: $res", res.optBoolean("ok", false))

        // The account signal token of B — this is the topic the read
        // receipt has to arrive on.
        res = rpc(
            "wesal_set_account_notify_token",
            JSONObject()
                .put("p_device_id", accB)
                .put("p_token", tokenB)
        )
        assertTrue("register the account token failed: $res", res.optBoolean("ok", false))

        res = rpc(
            "wesal_open_dm_by_phone",
            JSONObject()
                .put("p_phone_hash", hashA)
                .put("p_auth_token_hash", tokA)
                .put("p_target_phone_hash", hashB)
                .put("p_my_name_enc", "enc_a")
                .put("p_target_name_enc", "enc_b")
        )
        assertTrue("open the conversation failed: $res", res.optBoolean("ok", false))
        val room = res.getString("room_hash")

        res = rpc(
            "wesal_send_message",
            JSONObject()
                .put("p_room_hash", room)
                .put("p_device_id", accA)
                .put("p_client_msg_id", "ci_read_" + UUID.randomUUID().toString().take(8))
                .put("p_msg_type", "text")
                .put("p_payload_enc", "iv_placeholder:ct_placeholder")
        )
        assertTrue("send the message failed: $res", res.optBoolean("ok", false))
        val messageId = res.getJSONObject("message").getLong("id")

        val reads = CopyOnWriteArrayList<String>()
        val frames = CopyOnWriteArrayList<String>()
        val signal = RealtimeSignal(
            baseUrl = baseUrl,
            apiKey = anonKey,
            onPing = { },
            onRead = { roomHash -> reads.add(roomHash) },
            onFrame = { frame -> frames.add("IN: " + frame) }
        )
        try {
            signal.setTopics(setOf(topic))
            val connected = waitFor(20_000L) { signal.isConnected }
            if (!connected) {
                println(
                    "::error title=Read live test::socket never connected; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("websocket did not connect", connected)
            Thread.sleep(1_200L)

            // A reads the message: the server must tell B right away.
            res = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_after_rev", 0)
                    .put("p_mark_read_id", messageId)
                    .put("p_is_typing", false)
            )
            assertTrue("the read sync failed: $res", res.optBoolean("ok", false))

            val arrived = waitFor(25_000L) { reads.isNotEmpty() }
            if (!arrived) {
                println(
                    "::error title=Read live test::no read event within 25s; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("no read event arrived within 25s", arrived)
            assertEquals("the read event carried the wrong room", room, reads[0])

            // The event must not carry anything but the room.
            val raw = frames.joinToString(" ||| ")
            assertFalse("the read event leaked the message body", raw.contains("payload_enc"))
            assertFalse("the read event leaked the sender", raw.contains("sender_device_id"))

            // A second sync must not repeat the event: the marker did
            // not move, so there is nothing new to announce.
            reads.clear()
            res = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_after_rev", 0)
                    .put("p_mark_read_id", messageId)
                    .put("p_is_typing", false)
            )
            assertTrue("the second read sync failed: $res", res.optBoolean("ok", false))
            val repeated = waitFor(5_000L) { reads.isNotEmpty() }
            assertFalse("the same read was announced twice", repeated)
        } catch (e: Throwable) {
            println(
                "::error title=Read live test::exception " + e.javaClass.simpleName +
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
