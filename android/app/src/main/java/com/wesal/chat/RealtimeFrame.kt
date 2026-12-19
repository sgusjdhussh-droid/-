package com.wesal.chat

import org.json.JSONObject

/**
 * Decoder for the Supabase Realtime (Phoenix v2) wire frames.
 *
 * Two frame kinds reach the client:
 *
 *  * TEXT — a JSON array `[join_ref, ref, topic, event, payload]`.
 *    A broadcast whose payload is a map arrives this way as
 *    `[null, null, topic, "msg", {...}]`.
 *
 *  * BINARY — the "fastlane" framing that the Realtime server uses for
 *    pushes. The first byte is the frame tag:
 *
 *      4 = user broadcast   `[4, topic_size, event_size, metadata_size,
 *                             encoding, topic, event, metadata, payload]`
 *      2 = broadcast        `[2, topic_size, event_size, topic, event, data]`
 *      1 = reply            `[1, join_ref_size, ref_size, topic_size,
 *                             status_size, join_ref, ref, topic, status, data]`
 *
 * The exact binary layout was captured from the live server (see
 * `scripts/realtime_handshake_matrix.py` and the CI live test) — it is
 * the serializer registered by Supabase Realtime for `vsn=2.0.0`.
 */
object RealtimeFrame {

    /** A decoded frame: the topic it belongs to and its raw payload. */
    data class Decoded(
        val topic: String,
        val event: String,
        val payload: JSONObject?,
        val metadata: JSONObject?,
        val raw: String,
        /**
         * The ref of the frame.
         *
         * The reply to a message carries the ref of THAT message — so
         * the answer to the heartbeat can be told apart from the answer
         * to a join. Without it, one join reply was enough to look
         * "alive" forever, and the real heartbeat was never noticed.
         */
        val ref: String = "",
        /** The join ref of the frame (empty for a broadcast). */
        val joinRef: String = ""
    )

    /**
     * Decodes one frame. [opcode] is the WebSocket opcode (1 = text,
     * 2 = binary). Returns null when the frame carries nothing usable.
     */
    fun decode(opcode: Int, bytes: ByteArray): Decoded? {
        if (bytes.isEmpty()) return null
        return if (opcode == 0x1 || opcode == 0x0) decodeText(bytes) else decodeBinary(bytes)
    }

    private fun decodeText(bytes: ByteArray): Decoded? {
        val text = String(bytes, Charsets.UTF_8).trim()
        if (text.isEmpty()) return null
        val root = try {
            org.json.JSONTokener(text).nextValue()
        } catch (_: Throwable) {
            null
        } ?: return null
        if (root !is org.json.JSONArray || root.length() < 5) return null
        val topic = root.optString(2, "")
        val event = root.optString(3, "")
        val payload = root.optJSONObject(4)
        val joinRef = if (root.isNull(0)) "" else root.optString(0, "")
        val ref = if (root.isNull(1)) "" else root.optString(1, "")
        return Decoded(topic, event, payload, null, text, ref, joinRef)
    }

    private fun decodeBinary(bytes: ByteArray): Decoded? {
        if (bytes.size < 5) return null
        var offset = 0
        val tag = bytes[offset++].toInt() and 0xFF
        return when (tag) {
            4 -> {
                if (bytes.size < 5) return null
                val topicSize = bytes[offset++].toInt() and 0xFF
                val eventSize = bytes[offset++].toInt() and 0xFF
                val metadataSize = bytes[offset++].toInt() and 0xFF
                val encoding = bytes[offset++].toInt() and 0xFF
                val topic = readString(bytes, offset, topicSize)?.also { offset += topicSize }
                    ?: return null
                val event = readString(bytes, offset, eventSize)?.also { offset += eventSize }
                    ?: return null
                val metadataText = readString(bytes, offset, metadataSize)
                    ?.also { offset += metadataSize } ?: ""
                val payloadText = readString(bytes, offset, bytes.size - offset) ?: ""
                Decoded(
                    topic = topic,
                    event = event,
                    payload = parseObject(payloadText, encoding),
                    metadata = parseObject(metadataText, 1),
                    raw = payloadText
                )
            }
            2 -> {
                val topicSize = bytes[offset++].toInt() and 0xFF
                val eventSize = bytes[offset++].toInt() and 0xFF
                val topic = readString(bytes, offset, topicSize)?.also { offset += topicSize }
                    ?: return null
                val event = readString(bytes, offset, eventSize)?.also { offset += eventSize }
                    ?: return null
                val payloadText = readString(bytes, offset, bytes.size - offset) ?: ""
                Decoded(topic, event, parseObject(payloadText, 1), null, payloadText)
            }
            1 -> {
                val joinRefSize = bytes[offset++].toInt() and 0xFF
                val refSize = bytes[offset++].toInt() and 0xFF
                val topicSize = bytes[offset++].toInt() and 0xFF
                val statusSize = bytes[offset++].toInt() and 0xFF
                // [1][joinRefSize][refSize][topicSize][statusSize]
                //   [joinRef][ref][topic][status][data]
                //
                // The ref is what tells the answer to the HEARTBEAT
                // apart from the answer to a JOIN — and the Realtime
                // server sends its replies in exactly this binary
                // shape, so without it the heartbeat could never be
                // proven.
                val joinRef = readString(bytes, offset, joinRefSize) ?: ""
                val ref = readString(bytes, offset + joinRefSize, refSize) ?: ""
                val topic = readString(bytes, offset + joinRefSize + refSize, topicSize)
                    ?: return null
                val status = readString(bytes, offset + joinRefSize + refSize + topicSize, statusSize)
                    ?: ""
                val dataStart = offset + joinRefSize + refSize + topicSize + statusSize
                val payloadText = readString(bytes, dataStart, bytes.size - dataStart) ?: ""
                Decoded(topic, "phx_reply", parseObject(payloadText, 1), null, payloadText, ref, joinRef)
            }
            else -> null
        }
    }

    private fun readString(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length < 0 || offset < 0 || offset + length > bytes.size) return null
        return String(bytes, offset, length, Charsets.UTF_8)
    }

    private fun parseObject(text: String, encoding: Int): JSONObject? {
        if (text.isBlank()) return null
        return try {
            JSONObject(text)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Extracts the room hash a broadcast refers to, if any. The ping
     * payload is content free: it only carries the room and the revision.
     */
    fun roomOf(frame: Decoded): String? {
        val payload = frame.payload ?: return null
        val room = payload.optString("room", "")
        if (room.isNotBlank()) return room
        // supabase-js style wrapper: {"type":"broadcast","payload":{...}}
        val nested = payload.optJSONObject("payload") ?: return null
        return nested.optString("room", "").ifBlank { null }
    }

    /**
     * The typing signal carried by a broadcast frame.
     *
     * The payload holds nothing but the room, a boolean, the ordering
     * number and the expiry — no text, no key, no name.
     */
    data class Typing(
        val roomHash: String,
        val typing: Boolean,
        val seq: Long,
        val expiresAtMs: Long,
        val serverNowMs: Long
    )

    /**
     * Reads the typing event out of a frame, or null when the frame is
     * not a typing event (a message ping, a join reply, …).
     */
    fun typingOf(frame: Decoded): Typing? {
        if (frame.event != EVENT_TYPING) return null
        val payload = frame.payload ?: return null
        val room = payload.optString("room", "")
        if (room.isBlank()) return null
        return Typing(
            roomHash = room,
            typing = payload.optBoolean("typing", false),
            seq = payload.optLong("seq", 0L),
            expiresAtMs = TimeFormatter.parseIsoToMillisOrNull(payload.optString("until")) ?: 0L,
            serverNowMs = TimeFormatter.parseIsoToMillisOrNull(payload.optString("server_now")) ?: 0L
        )
    }

    /**
     * True when the frame is the instant message ping — and nothing
     * else. The typing signal travels on the same topic, so the event
     * name is what tells the two apart; a typing event must never be
     * mistaken for "there is a new message here".
     */
    fun isMessagePing(frame: Decoded): Boolean = frame.event == EVENT_MESSAGE

    /** The event name of the instant message ping. */
    const val EVENT_MESSAGE = "msg"

    /** The event name of the instant typing signal. */
    const val EVENT_TYPING = "typing"

    /** The event name of the read receipt signal. */
    const val EVENT_READ = "read"

    /**
     * True when the frame is the read-receipt signal.
     *
     * The other side read something in this room. The payload carries
     * only the room and the message id that was read — no text, no key.
     */
    fun isReadEvent(frame: Decoded): Boolean = frame.event == EVENT_READ
}
