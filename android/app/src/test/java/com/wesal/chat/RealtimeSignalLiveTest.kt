package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * LIVE test of the instant-delivery chain, running the real Android code
 * (RealtimeSignal) against the real server:
 *
 *     wesal_send_message -> trigger -> realtime.send -> websocket -> client
 *
 * This is the only way to be honest about "instant delivery works" without
 * a physical device: it exercises the exact same Kotlin class the app uses.
 *
 * It is skipped unless WESAL_LIVE=1 (CI sets it), so an offline machine
 * does not produce a false failure.
 */
class RealtimeSignalLiveTest {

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
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() } }.orEmpty()
        if (code !in 200..299) throw java.io.IOException("RPC $name HTTP $code: $text")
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
    fun messageTriggersInstantPingOnThePrivateTopic() {
        assumeTrue("live test disabled", System.getenv("WESAL_LIVE") == "1")

        val token = UUID.randomUUID().toString().replace("-", "")
        val topic = "nt:$token"
        val code = "CI-LIVE-" + UUID.randomUUID().toString().take(8).uppercase()
        val room = sha256Hex("wesal:v1:room:$code")
        val devA = "ci_live_a_" + UUID.randomUUID().toString().take(8)
        val devB = "ci_live_b_" + UUID.randomUUID().toString().take(8)
        val phoneA = "+2015" + (0 until 8).map { (Math.random() * 10).toInt() }.joinToString("")
        val phoneB = "+2016" + (0 until 8).map { (Math.random() * 10).toInt() }.joinToString("")
        val phoneHashA = sha256Hex("wesal:v3:phone:$phoneA")
        val phoneHashB = sha256Hex("wesal:v3:phone:$phoneB")
        val authHashA = sha256Hex("wesal:v3:auth:" + UUID.randomUUID().toString())
        val authHashB = sha256Hex("wesal:v3:auth:" + UUID.randomUUID().toString())

        var res = rpc(
            "wesal_register_phone",
            JSONObject()
                .put("p_phone_hash", phoneHashA)
                .put("p_phone_display", phoneA)
                .put("p_display_name", "CI Live A")
                .put("p_account_id", devA)
                .put("p_auth_token_hash", authHashA)
                .put("p_identity_pub_spki", "A".repeat(120))
                .put("p_pin_verifier_hash", JSONObject.NULL)
                .put("p_priv_backup_enc", JSONObject.NULL)
        )
        assertTrue("register live sender failed: $res", res.optBoolean("ok", false))
        res = rpc(
            "wesal_register_phone",
            JSONObject()
                .put("p_phone_hash", phoneHashB)
                .put("p_phone_display", phoneB)
                .put("p_display_name", "CI Live B")
                .put("p_account_id", devB)
                .put("p_auth_token_hash", authHashB)
                .put("p_identity_pub_spki", "B".repeat(120))
                .put("p_pin_verifier_hash", JSONObject.NULL)
                .put("p_priv_backup_enc", JSONObject.NULL)
        )
        assertTrue("register live recipient failed: $res", res.optBoolean("ok", false))

        res = rpc(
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

        val latch = CountDownLatch(1)
        val pingedRoom = StringBuilder()
        val frames = java.util.concurrent.CopyOnWriteArrayList<String>()
        val signal = RealtimeSignal(
            baseUrl = baseUrl,
            apiKey = anonKey,
            onPing = { roomHash ->
                pingedRoom.append(roomHash)
                latch.countDown()
            },
            onFrame = { frame -> frames.add("IN: " + frame) },
            onSend = { frame -> frames.add("OUT: " + frame) }
        )
        try {
            signal.setTopics(setOf(topic))

            // The socket must be up before the message is sent, otherwise
            // the server has no partition for today and the ping is lost.
            val connected = waitFor(20_000L) { signal.isConnected }
            if (!connected) {
                println(
                    "::error title=Realtime live test::socket never connected; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("websocket did not connect", connected)

            // Give the join a moment to be processed by the server.
            Thread.sleep(1_200L)

            val sent = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", devA)
                    .put("p_client_msg_id", "msg_live_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_ct")
                    .put("p_presence", true)
                    .put("p_phone_hash", phoneHashA)
                    .put("p_auth_token_hash", authHashA)
            )
            assertTrue("send failed: $sent", sent.optBoolean("ok", false))

            val arrived = latch.await(25, TimeUnit.SECONDS)
            if (!arrived) {
                // GitHub annotations are the only CI output the agent can
                // read, so the evidence travels with the failure.
                val evidence = frames.takeLast(6).joinToString(" ||| ")
                println(
                    "::error title=Realtime live test::no ping within 25s; " +
                        "connected=${signal.isConnected} topics=${signal.topicCount} " +
                        "frames=$evidence"
                )
            }
            assertTrue("no realtime ping arrived within 25s", arrived)
            assertEquals("ping carried the wrong room", room, pingedRoom.toString())

            // The heartbeat reply is what proves the fast path is really
            // alive (it comes every 25s whether or not anybody writes).
            // Without it the app would keep the polling at full speed.
            val heartbeatDeadline = System.currentTimeMillis() + 40_000L
            while (System.currentTimeMillis() < heartbeatDeadline) {
                if (frames.any { it.contains("topic=phoenix") && it.contains("phx_reply") }) break
                Thread.sleep(500L)
            }
            val heartbeatSeen = frames.any { it.contains("topic=phoenix") && it.contains("phx_reply") }
            if (!heartbeatSeen) {
                println(
                    "::error title=Realtime live test::no heartbeat reply within 40s; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("no heartbeat reply arrived within 40s", heartbeatSeen)
        } catch (e: Throwable) {
            println(
                "::error title=Realtime live test::exception " + e.javaClass.simpleName +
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
