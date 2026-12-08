package com.wesal.chat

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Instant-delivery signal.
 *
 * Until v1.105 a message was only picked up by the polling loop (1.8 s
 * while a chat is open, 4.5–8 s otherwise). The server now broadcasts a
 * content-free "something new" ping on the private Realtime topic of the
 * room member it is meant for (`nt:<token>`), and this class listens to
 * those topics. A ping only says "there may be something new in room X" —
 * the message itself still travels through the normal encrypted sync, so
 * nothing about the content is exposed to the push layer.
 *
 * Wire protocol: Supabase Realtime speaks Phoenix v2, i.e. JSON arrays
 * `[join_ref, ref, topic, event, payload]`. The topic on the wire is
 * `realtime:<channel name>`. This was verified live against the real
 * server (see `scripts/realtime_probe.mjs` and the CI live test), it is
 * not guesswork.
 *
 * The class is deliberately free of Android APIs (OkHttp + org.json only)
 * so the exact same code can be exercised by a JVM test in CI.
 */
class RealtimeSignal(
    private val baseUrl: String = AppConfig.SUPABASE_URL,
    private val apiKey: String = AppConfig.SUPABASE_ANON_KEY,
    private val onPing: (roomHash: String) -> Unit,
    /** Raw frame hook — used by the live test to report what the server said. */
    private val onFrame: (String) -> Unit = {},
    /** Raw outbound hook — used by the live test to report what we sent. */
    private val onSend: (String) -> Unit = {}
) {

    /** channel name -> join ref */
    private val topics = LinkedHashMap<String, String>()
    private val refCounter = AtomicInteger(1)
    private var socket: WebSocket? = null
    private var heartbeat: ScheduledExecutorService? = null
    private var reconnectDelayMs = 5_000L
    @Volatile private var closed = false
    @Volatile private var connected = false

    /** True when the socket is currently open. */
    val isConnected: Boolean get() = connected

    /** Number of topics we are listening on. */
    val topicCount: Int get() = topics.size

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        // No read timeout: the socket is long-lived and idle between pings.
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Replace the set of topics we listen on. New topics are joined, gone
     * topics are left. Safe to call from any thread.
     */
    @Synchronized
    fun setTopics(newTopics: Set<String>) {
        val wanted = newTopics.filter { it.isNotBlank() }.toSet()
        val current = topics.keys.toSet()
        val toLeave = current - wanted
        val toJoin = wanted - current
        for (t in toLeave) topics.remove(t)
        for (t in toJoin) topics[t] = nextRef()
        if (toLeave.isNotEmpty() || toJoin.isNotEmpty()) {
            if (connected) {
                for (t in toLeave) sendLeave(t)
                for (t in toJoin) sendJoin(t)
            } else {
                connect()
            }
        }
    }

    /** Stop listening and close the socket. */
    @Synchronized
    fun shutdown() {
        closed = true
        connected = false
        topics.clear()
        socket?.close(1000, "bye")
        socket = null
        heartbeat?.shutdownNow()
        heartbeat = null
    }

    // ---------------- internals ----------------

    private fun nextRef(): String = refCounter.getAndIncrement().toString()

    private fun connect() {
        if (closed) return
        if (socket != null) return
        val wsUrl = baseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "wss://") +
            "/realtime/v1/websocket?apikey=$apiKey&vsn=1.0.0"
        val request = Request.Builder().url(wsUrl).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connected = true
                reconnectDelayMs = 5_000L
                synchronized(this@RealtimeSignal) {
                    for (topic in topics.keys) sendJoin(topic)
                }
                startHeartbeat()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleFrame(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleFrame(bytes.utf8())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected = false
                socket = null
                scheduleReconnect()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                socket = null
                if (!closed) scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (closed) return
        val delay = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(60_000L)
        heartbeat?.shutdownNow()
        heartbeat = null
        val exec = Executors.newSingleThreadScheduledExecutor()
        heartbeat = exec
        exec.schedule({ connect() }, delay, TimeUnit.MILLISECONDS)
    }

    private fun startHeartbeat() {
        heartbeat?.shutdownNow()
        val exec = Executors.newSingleThreadScheduledExecutor()
        heartbeat = exec
        exec.scheduleAtFixedRate({
            if (connected) sendRaw(JSONArray().apply {
                put(JSONObject.NULL)
                put(nextRef())
                put("phoenix")
                put("heartbeat")
                put(JSONObject())
            }.toString())
        }, 25, 25, TimeUnit.SECONDS)
    }

    private fun sendJoin(topic: String) {
        val ref = topics[topic] ?: nextRef().also { topics[topic] = it }
        // Exactly the join payload the official Supabase client sends
        // (verified live): no access_token key, and presence disabled.
        val payload = JSONObject().apply {
            put("config", JSONObject().apply {
                put("broadcast", JSONObject().apply {
                    put("ack", false)
                    put("self", false)
                })
                put("presence", JSONObject().apply {
                    put("key", "")
                    put("enabled", false)
                })
                put("postgres_changes", JSONArray())
                put("private", false)
            })
        }
        sendRaw(JSONArray().apply {
            put(ref)
            put(ref)
            put("realtime:$topic")
            put("phx_join")
            put(payload)
        }.toString())
    }

    private fun sendLeave(topic: String) {
        val ref = topics[topic] ?: return
        sendRaw(JSONArray().apply {
            put(ref)
            put(ref)
            put("realtime:$topic")
            put("phx_leave")
            put(JSONObject())
        }.toString())
    }

    private fun sendRaw(text: String) {
        try {
            onSend(text)
        } catch (_: Throwable) {
        }
        val ws = socket ?: return
        try {
            ws.send(text)
        } catch (_: Throwable) {
            // The listener's onFailure will schedule the reconnect.
        }
    }

    /** Parses one Realtime frame and reports the room of any broadcast. */
    private fun handleFrame(text: String) {
        try {
            onFrame(text)
        } catch (_: Throwable) {
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val root = try {
            JSONTokenerCompat.parse(trimmed)
        } catch (_: Throwable) {
            return
        }
        if (root is JSONArray) {
            if (root.length() < 5) return
            val event = root.optString(3, "")
            if (event != "broadcast") return
            val payload = root.optJSONObject(4) ?: return
            val room = payload.optJSONObject("payload")?.optString("room", "")
                ?: payload.optString("room", "")
            if (room.isNotBlank()) onPing(room)
            return
        }
        if (root is JSONObject) {
            if (root.optString("type", "") != "broadcast") return
            val room = root.optJSONObject("payload")?.optString("room", "")
                ?: root.optString("room", "")
            if (room.isNotBlank()) onPing(room)
        }
    }

    /** Tiny helper so the file does not depend on org.json internals. */
    private object JSONTokenerCompat {
        fun parse(text: String): Any? = org.json.JSONTokener(text).nextValue()
    }

    companion object {
        /** Every listener of every open screen. */
        private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

        /** Register a screen that wants instant pings. */
        fun addListener(listener: (String) -> Unit) {
            listeners.add(listener)
        }

        /** Unregister a screen. */
        fun removeListener(listener: (String) -> Unit) {
            listeners.remove(listener)
        }

        /** Fan a ping out to the open screens. */
        fun dispatch(roomHash: String) {
            for (l in listeners) {
                try {
                    l(roomHash)
                } catch (_: Throwable) {
                    // A broken screen must never kill the signal.
                }
            }
        }
    }
}
