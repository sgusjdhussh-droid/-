package com.wesal.chat

import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import okio.ByteString
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A very small RFC 6455 WebSocket client — written by hand for one reason:
 *
 * OkHttp (which the app already uses for HTTP) ALWAYS offers
 * `Sec-WebSocket-Extensions: permessage-deflate` on a WebSocket handshake
 * and compresses the frames when the server accepts it. The Supabase
 * Realtime server accepts that extension, but its Phoenix channel expects
 * plain frames — a compressed frame is dropped silently by the server, so
 * the channel never joins and never replies.
 *
 * The official JavaScript client does not negotiate compression, which is
 * why it worked. This client does the same: no extension is offered, so
 * every frame is plain.
 *
 * It is intentionally minimal: text and binary frames, ping/pong, close.
 * The Realtime protocol needs nothing else.
 */
class RealtimeSocket(
    private val host: String,
    private val port: Int,
    private val path: String,
    private val onFrame: (opcode: Int, payload: ByteArray) -> Unit,
    private val onClosed: (Throwable?) -> Unit
) {

    private var socket: SSLSocket? = null
    private var out: OutputStream? = null
    private var reader: InputStream? = null
    private var running = false
    private val random = SecureRandom()

    @Volatile
    var connected: Boolean = false
        private set

    /** Opens the connection and starts the read loop. Returns when open. */
    @Throws(Exception::class)
    fun connect() {
        val factory = SSLSocketFactory.getDefault()
        val raw = factory.createSocket(host, port) as SSLSocket
        raw.tcpNoDelay = true
        raw.soTimeout = 90_000
        raw.startHandshake()
        val input = raw.inputStream
        val output = raw.outputStream

        // --- HTTP upgrade -------------------------------------------------
        val keyBytes = ByteArray(16)
        random.nextBytes(keyBytes)
        // okio's encoder works on every Android version we support
        // (java.util.Base64 needs API 26, we ship API 24).
        val key = ByteString.of(*keyBytes).base64()
        val handshake = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(key).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        output.write(handshake.toByteArray(Charsets.UTF_8))
        output.flush()

        val statusLine = readLine(input)
        if (statusLine?.contains("101") != true) {
            raw.close()
            throw IllegalStateException("websocket handshake failed: $statusLine")
        }
        // Drain the response headers.
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
        }

        socket = raw
        out = output
        reader = input
        running = true
        connected = true

        Thread({ readLoop(raw) }, "wesal-realtime-ws").apply {
            isDaemon = true
            start()
        }
    }

    /** Sends a text frame (client frames must be masked). */
    fun send(text: String) {
        val output = out ?: return
        try {
            writeFrame(0x1, text.toByteArray(Charsets.UTF_8))
        } catch (_: Throwable) {
            // The read loop will notice the broken pipe and reconnect.
        }
    }

    /** Writes one masked frame. */
    private fun writeFrame(opcode: Int, payload: ByteArray) {
        val output = out ?: return
        val header = ArrayList<Byte>(14)
        header.add((0x80 or opcode).toByte()) // FIN + opcode
        val maskBit = 0x80.toByte()
        when {
            payload.size < 126 -> {
                header.add((maskBit.toInt() or payload.size).toByte())
            }
            payload.size < 65536 -> {
                header.add((maskBit.toInt() or 126).toByte())
                header.add(((payload.size shr 8) and 0xFF).toByte())
                header.add((payload.size and 0xFF).toByte())
            }
            else -> {
                header.add((maskBit.toInt() or 127).toByte())
                for (shift in 56 downTo 0 step 8) {
                    header.add(((payload.size.toLong() shr shift) and 0xFF).toByte())
                }
            }
        }
        val mask = ByteArray(4)
        random.nextBytes(mask)
        for (b in mask) header.add(b)
        val masked = ByteArray(payload.size)
        for (i in payload.indices) masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        synchronized(this) {
            output.write(header.toByteArray())
            output.write(masked)
            output.flush()
        }
    }

    /** Closes the socket (best effort). */
    fun close() {
        running = false
        connected = false
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        out = null
        reader = null
    }

    // ---------------- internals ----------------

    private fun readLoop(raw: SSLSocket) {
        var failure: Throwable? = null
        try {
            val input = raw.inputStream
            var fragments = java.io.ByteArrayOutputStream()
            var fragmentOpcode = 0
            while (running) {
                val frame = readFrame(input) ?: break
                val opcode = frame.first
                val payload = frame.second
                val fin = frame.third
                when {
                    opcode == 0x0 -> {
                        // continuation of a fragmented message
                        fragments.write(payload)
                        if (fin) {
                            onFrame(fragmentOpcode, fragments.toByteArray())
                            fragments = java.io.ByteArrayOutputStream()
                            fragmentOpcode = 0
                        }
                    }
                    opcode == 0x1 || opcode == 0x2 -> {
                        if (fin) {
                            onFrame(opcode, payload)
                        } else {
                            fragments = java.io.ByteArrayOutputStream()
                            fragments.write(payload)
                            fragmentOpcode = opcode
                        }
                    }
                    opcode == 0x8 -> break
                    opcode == 0x9 -> sendPong(payload)
                    opcode == 0xA -> Unit
                }
            }
        } catch (e: Throwable) {
            failure = e
        } finally {
            connected = false
            running = false
            try {
                raw.close()
            } catch (_: Throwable) {
            }
            onClosed(failure)
        }
    }

    /** Answers a server ping — a client that ignores pings gets dropped. */
    private fun sendPong(payload: ByteArray) {
        try {
            writeFrame(0xA, payload)
        } catch (_: Throwable) {
        }
    }

    /**
     * Reads one frame. Returns `opcode to payload to isFinal`, or null when
     * the stream ends.
     */
    private fun readFrame(input: InputStream): Triple<Int, ByteArray, Boolean>? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) return null
            length = ((hi shl 8).or(lo)).toLong()
        } else if (length == 127L) {
            var value = 0L
            for (i in 0 until 8) {
                val b = input.read()
                if (b < 0) return null
                value = (value shl 8).or(b.toLong())
            }
            length = value
        }
        val mask = if (masked) ByteArray(4) { input.read().toByte() } else null
        if (length > MAX_FRAME) return null
        val payload = ByteArray(length.toInt())
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n < 0) return null
            read += n
        }
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return Triple(opcode, payload, fin)
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
        return sb.toString()
    }

    companion object {
        /** Safety cap for a single frame (8 MB). */
        private const val MAX_FRAME = 8 * 1024 * 1024
    }
}
