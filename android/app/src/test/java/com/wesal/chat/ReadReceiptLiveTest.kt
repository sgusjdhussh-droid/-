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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The delivery path, proven against the real server.
 *
 * FOUR things are checked here, and the first one is the most
 * important:
 *
 *  1. THE ACCOUNT SIGNAL IS PROTECTED. The phone registers ONE token
 *     for itself and listens to the single topic `nt:<token>`; the
 *     server announces every conversation of that account there. The
 *     per-room tokens cannot reach a conversation the phone has not
 *     discovered yet — the very first message of a brand-new contact —
 *     so this path is what makes the delivery truly event-driven.
 *
 *     Registering it needs the account secret: knowing an account id is
 *     NOT enough (the account id travels to the other side of every
 *     conversation, so it is not a secret).
 *
 *  2. TWO PHONES OF THE SAME ACCOUNT BOTH HEAR IT. The signal belongs
 *     to the phone, not to the account: registering on the second phone
 *     must not silence the first one.
 *
 *  3. THE READ RECEIPT. When the partner reads my message, the tick
 *     under it must appear immediately, without waiting for the next
 *     safety sweep. The server broadcasts a CONTENT-FREE "read" event
 *     and the client turns it into the tick.
 *
 *  4. THE PRESENCE OF THE HUMAN. An automated reply (the AI companion)
 *     is a real message, but it is not the human: it must not move the
 *     human's "last seen" and must not mark the chat as read.
 *
 * The test walks the whole path. Alice is the sender, Bob is the
 * receiver, and the phone in the test is ALICE's — she is the one who
 * has to see the tick:
 *   1. two phone accounts are registered (the account topic only exists
 *      for a registered account),
 *   2. Alice registers her account signal token — and a stranger's
 *      attempt to register one for her account is refused,
 *   3. a direct conversation is opened,
 *   4. Bob sends a message — Alice's account topic must hear about it,
 *   5. Alice's SECOND phone registers its own signal — the first phone
 *      must still hear everything,
 *   6. Alice answers, and Bob reads her message (his marker moves),
 *   7. the "read" event must arrive on Alice's topic — with the room
 *      and nothing else,
 *   8. an automated reply must not move Alice's presence or her read
 *      marker.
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
    fun theAccountSignalAndTheReadReceiptReachThePhone() {
        assumeTrue("live test disabled", System.getenv("WESAL_LIVE") == "1")

        // The phone in this test is Alice's: she sent the message and she
        // is the one who has to see the tick.
        val tokenA = UUID.randomUUID().toString().replace("-", "").substring(0, 32)
        val topic = "nt:$tokenA"
        // Alice's second phone: same account, its own signal.
        val tokenB = UUID.randomUUID().toString().replace("-", "").substring(0, 32)
        val topicB = "nt:$tokenB"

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
        val installA = "ci_read_inst_a_" + UUID.randomUUID().toString().replace("-", "").take(8)
        val installB = "ci_read_inst_b_" + UUID.randomUUID().toString().replace("-", "").take(8)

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

        // --- 1) THE PROOF. A stranger who knows the account id (it
        // travels to the other side of every conversation) must NOT be
        // able to register a signal of their own on that account.
        res = rpc(
            "wesal_set_account_signal",
            JSONObject()
                .put("p_account_id", accA)
                .put("p_device_id", "ci_read_thief_" + UUID.randomUUID().toString().take(8))
                .put("p_token", "f".repeat(32))
                .put("p_auth_token_hash", tokenHash())
        )
        assertFalse("a stranger registered a signal on somebody else's account: $res", res.optBoolean("ok", false))
        assertEquals("the wrong proof must be refused", "unauthorized", res.optString("error", ""))

        // And the right one is accepted.
        res = rpc(
            "wesal_set_account_signal",
            JSONObject()
                .put("p_account_id", accA)
                .put("p_device_id", installA)
                .put("p_token", tokenA)
                .put("p_auth_token_hash", tokA)
        )
        assertTrue("register the account signal failed: $res", res.optBoolean("ok", false))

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

        val pings = CopyOnWriteArrayList<String>()
        val pingsB = CopyOnWriteArrayList<String>()
        val reads = CopyOnWriteArrayList<String>()
        val frames = CopyOnWriteArrayList<String>()
        val signal = RealtimeSignal(
            baseUrl = baseUrl,
            apiKey = anonKey,
            onPing = { roomHash -> pings.add(roomHash) },
            onRead = { roomHash -> reads.add(roomHash) },
            onFrame = { frame -> frames.add("IN: " + frame) }
        )
        // Alice's second phone listens on its own topic.
        val signalB = RealtimeSignal(
            baseUrl = baseUrl,
            apiKey = anonKey,
            onPing = { roomHash -> pingsB.add(roomHash) },
            onFrame = { frame -> frames.add("IN-B: " + frame) }
        )
        try {
            signal.setTopics(setOf(topic))
            signalB.setTopics(setOf(topicB))
            val connected = waitFor(20_000L) { signal.isConnected }
            if (!connected) {
                println(
                    "::error title=Read live test::socket never connected; " +
                        "frames=" + frames.takeLast(6).joinToString(" ||| ")
                )
            }
            assertTrue("websocket did not connect", connected)
            Thread.sleep(1_200L)

            // --- 2) Bob sends: Alice's account topic must hear about it -
            res = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accB)
                    .put("p_phone_hash", hashB)
                    .put("p_auth_token_hash", tokB)
                    .put("p_client_msg_id", "ci_read_b_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_placeholder:ct_placeholder")
                    .put("p_presence", true)
            )
            assertTrue("send the first message failed: $res", res.optBoolean("ok", false))

            val pingArrived = waitFor(25_000L) { pings.isNotEmpty() }
            assertTrue(
                "the account signal did not hear about the message; frames=" +
                    frames.takeLast(8).joinToString(" ||| "),
                pingArrived
            )
            assertEquals("the ping carried the wrong room", room, pings[0])

            // --- 3) Alice's SECOND phone registers its own signal.
            // The first phone must keep hearing everything: the signal
            // belongs to the phone, not to the account.
            res = rpc(
                "wesal_set_account_signal",
                JSONObject()
                    .put("p_account_id", accA)
                    .put("p_device_id", installB)
                    .put("p_token", tokenB)
                    .put("p_auth_token_hash", tokA)
            )
            assertTrue("the second phone could not register its signal: $res", res.optBoolean("ok", false))

            pings.clear()
            pingsB.clear()
            res = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accB)
                    .put("p_phone_hash", hashB)
                    .put("p_auth_token_hash", tokB)
                    .put("p_client_msg_id", "ci_read_b2_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_placeholder:ct_placeholder")
                    .put("p_presence", true)
            )
            assertTrue("send the second message failed: $res", res.optBoolean("ok", false))

            val firstStillHears = waitFor(25_000L) { pings.isNotEmpty() }
            assertTrue(
                "the second phone silenced the first one; frames=" +
                    frames.takeLast(8).joinToString(" ||| "),
                firstStillHears
            )
            assertEquals("the first phone heard the wrong room", room, pings[0])
            val secondHears = waitFor(10_000L) { pingsB.isNotEmpty() }
            assertTrue("the second phone did not hear the message", secondHears)
            assertEquals("the second phone heard the wrong room", room, pingsB[0])
            assertNotEquals("the two phones must not share a token", tokenA, tokenB)

            // --- 4) Alice answers, so Bob has something of hers to read -
            // (Sending bumps the SENDER's own read marker, so Bob has to
            // read a message that Alice sent — that is the only way the
            // marker really moves, and the only way the receipt means
            // something.)
            res = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_phone_hash", hashA)
                    .put("p_auth_token_hash", tokA)
                    .put("p_client_msg_id", "ci_read_a_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_placeholder:ct_placeholder")
                    .put("p_presence", true)
            )
            assertTrue("send the second message failed: $res", res.optBoolean("ok", false))
            val messageId = res.getJSONObject("message").getLong("id")

            // --- 5) Bob reads it: Alice has to see the tick right away --
            res = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accB)
                    .put("p_after_rev", 0)
                    .put("p_mark_read_id", messageId)
                    .put("p_is_typing", false)
            )
            assertTrue("the read sync failed: $res", res.optBoolean("ok", false))

            val arrived = waitFor(25_000L) { reads.isNotEmpty() }
            // The server side first: Alice must see Bob's marker.
            val partner = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_after_rev", 0)
                    .put("p_passive", true)
            )
            val seenByPartner = partner.optJSONObject("partner")
                ?.optLong("last_read_msg_id", 0L) ?: 0L
            assertTrue(
                "the server did not record the read marker; frames=" +
                    frames.takeLast(8).joinToString(" ||| "),
                seenByPartner >= messageId
            )
            assertTrue(
                "no read event arrived within 25s; partner saw " + seenByPartner +
                    "; frames=" + frames.takeLast(8).joinToString(" ||| "),
                arrived
            )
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
                    .put("p_device_id", accB)
                    .put("p_after_rev", 0)
                    .put("p_mark_read_id", messageId)
                    .put("p_is_typing", false)
            )
            assertTrue("the second read sync failed: $res", res.optBoolean("ok", false))
            val repeated = waitFor(5_000L) { reads.isNotEmpty() }
            assertFalse("the same read was announced twice", repeated)

            // --- 6) THE PRESENCE OF THE HUMAN.
            //
            // The row the send RPC touches is the SENDER'S OWN row: it is
            // the sender whose "last seen" moves and whose read marker
            // moves. The automated reply comes from Alice, so ALICE'S
            // marker is the one that must NOT move.
            //
            // The sync returns the OTHER member's row, so Alice's own
            // row is read from Bob's side. (Reading it from Alice's own
            // side would show Bob's marker — the wrong row, and the
            // check would pass for the wrong reason.)
            fun aliceRow(): JSONObject = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accB)
                    .put("p_after_rev", 0)
                    .put("p_passive", true)
            ).optJSONObject("partner") ?: JSONObject()

            val before = aliceRow()
            val aliceReadBefore = before.optLong("last_read_msg_id", 0L)
            val aliceSeenBefore = before.optString("last_seen_at", "")

            res = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_phone_hash", hashA)
                    .put("p_auth_token_hash", tokA)
                    .put("p_client_msg_id", "ci_read_ai_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_placeholder:ct_placeholder")
                    .put("p_presence", false)
            )
            assertTrue("the automated reply failed: $res", res.optBoolean("ok", false))
            val aiMessageId = res.getJSONObject("message").getLong("id")

            // The reply is an ORDINARY message: it is really stored,
            // and it is really in the conversation.
            val stored = rpc(
                "wesal_sync",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accB)
                    .put("p_after_rev", 0)
                    .put("p_passive", true)
            )
            val storedMessages = stored.optJSONArray("messages")
            var aiIsStored = false
            for (i in 0 until (storedMessages?.length() ?: 0)) {
                val m = storedMessages!!.optJSONObject(i) ?: continue
                if (m.optLong("id", 0L) == aiMessageId) aiIsStored = true
            }
            assertTrue("the automated reply is not an ordinary message: $stored", aiIsStored)

            val after = aliceRow()
            val aliceReadAfter = after.optLong("last_read_msg_id", 0L)
            val aliceSeenAfter = after.optString("last_seen_at", "")
            assertEquals(
                "the automated reply marked the chat as read for the human",
                aliceReadBefore,
                aliceReadAfter
            )
            assertEquals(
                "the automated reply moved the human's last seen",
                aliceSeenBefore,
                aliceSeenAfter
            )
            assertTrue(
                "the automated reply was counted as the newest read ($aiMessageId)",
                aliceReadAfter < aiMessageId
            )

            // And a REAL message from the human does move it — otherwise
            // the check above would pass for the wrong reason.
            res = rpc(
                "wesal_send_message",
                JSONObject()
                    .put("p_room_hash", room)
                    .put("p_device_id", accA)
                    .put("p_phone_hash", hashA)
                    .put("p_auth_token_hash", tokA)
                    .put("p_client_msg_id", "ci_read_human_" + UUID.randomUUID().toString().take(8))
                    .put("p_msg_type", "text")
                    .put("p_payload_enc", "iv_placeholder:ct_placeholder")
                    .put("p_presence", true)
            )
            assertTrue("the human message failed: $res", res.optBoolean("ok", false))
            val humanMessageId = res.getJSONObject("message").getLong("id")
            val afterHuman = aliceRow()
            val aliceReadAfterHuman = afterHuman.optLong("last_read_msg_id", 0L)
            assertTrue(
                "a real message did not move the marker ($aliceReadAfterHuman)",
                aliceReadAfterHuman >= humanMessageId
            )
        } catch (e: Throwable) {
            println(
                "::error title=Read live test::exception " + e.javaClass.simpleName +
                    ": " + e.message + " frames=" + frames.takeLast(8).joinToString(" ||| ")
            )
            throw e
        } finally {
            signal.shutdown()
            signalB.shutdown()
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
