package com.wesal.chat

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
 * Wire protocol: Supabase Realtime speaks Phoenix **v2** — the handshake
 * must ask for `vsn=2.0.0` and every message is a JSON array
 * `[join_ref, ref, topic, event, payload]`. The topic on the wire is
 * `realtime:<channel name>`.
 *
 * Why v2 and not v1: with `vsn=1.0.0` the server uses Phoenix's V1 JSON
 * serializer, which only understands the legacy object format
 * (`{"topic":…,"event":…}`). A V1 client that sends the array format is
 * answered with nothing at all — the socket stays open and the channel
 * never joins. The official JavaScript client uses `vsn=2.0.0`
 * (`DEFAULT_VSN = VSN_2_0_0` in `@supabase/realtime-js`) and that is what
 * the server answers. This was proven live against the real server by
 * `scripts/realtime_handshake_matrix.py`, which tries every combination
 * of serializer version and message shape.
 *
 * The transport is a hand-written WebSocket client ([RealtimeSocket])
 * because OkHttp always negotiates `permessage-deflate`, which the
 * Realtime server silently drops (see that class for the details).
 *
 * The class is deliberately free of Android APIs (only org.json and the
 * JDK) so the exact same code can be exercised by a JVM test in CI.
 */
class RealtimeSignal(
    private val baseUrl: String = AppConfig.SUPABASE_URL,
    private val apiKey: String = AppConfig.SUPABASE_ANON_KEY,
    private val onPing: (roomHash: String) -> Unit,
    /** The instant typing signal — content free, ordered, expiring. */
    private val onTyping: (TypingEvent) -> Unit = {},
    /** The read-receipt signal — content free. */
    private val onRead: (String) -> Unit = {},
    /** Raw frame hook — used by the live test to report what the server said. */
    private val onFrame: (String) -> Unit = {},
    /** Raw outbound hook — used by the live test to report what we sent. */
    private val onSend: (String) -> Unit = {}
) {

    /** channel name -> join ref */
    private val topics = LinkedHashMap<String, String>()
    private val refCounter = AtomicInteger(1)
    private var socket: RealtimeSocket? = null
    private var heartbeat: ScheduledExecutorService? = null
    private var reconnectDelayMs = 5_000L
    @Volatile private var closed = false
    @Volatile private var connected = false
    /** The ref of the heartbeat that is waiting for its answer. */
    @Volatile private var lastHeartbeatRef: String = ""

    /** True when the socket is currently open. */
    val isConnected: Boolean get() = connected

    /** Number of topics we are listening on. */
    val topicCount: Int get() = topics.size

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
        // The ref of a topic has to be read BEFORE the topic is
        // dropped: the leave frame needs it, and the old code removed
        // the topic first — so the leave frame was never built and the
        // server kept the channel joined for ever.
        val leaveRefs = HashMap<String, String>()
        for (t in toLeave) {
            topics[t]?.let { leaveRefs[t] = it }
            topics.remove(t)
        }
        for (t in toJoin) topics[t] = nextRef()
        if (toLeave.isNotEmpty() || toJoin.isNotEmpty()) {
            if (connected) {
                for (t in toLeave) leaveRefs[t]?.let { ref -> sendLeave(t, ref) }
                for (t in toJoin) sendJoin(t)
            } else {
                connect()
            }
        } else if (!connected && !closed) {
            // The topic set did not change, but the socket is not open:
            // the phone probably slept and the network dropped the
            // connection without a close frame. The ear has to be
            // opened again — otherwise the app stays on the slow
            // ordinary sync for good.
            connect()
        }
    }

    /** Stop listening and close the socket. */
    @Synchronized
    fun shutdown() {
        closed = true
        connected = false
        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        topics.clear()
        socket?.close()
        socket = null
        heartbeat?.shutdownNow()
        heartbeat = null
    }

    // ---------------- internals ----------------

    private fun nextRef(): String = refCounter.getAndIncrement().toString()

    private fun connect() {
        if (closed) return
        if (socket != null) {
            // A socket that is still around but not open is a dead one:
            // the phone slept, the network changed, and the connection
            // died without a close frame. It has to go, otherwise the
            // app never opens the ear again.
            if (connected) return
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
            socket = null
        }
        val host = baseUrl
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
        val path = "/realtime/v1/websocket?apikey=$apiKey&vsn=2.0.0"
        val created = RealtimeSocket(
            host = host,
            port = 443,
            path = path,
            onFrame = { opcode, payload -> handleFrame(opcode, payload) },
            onClosed = { error ->
                connected = false
                socket = null
                DeliveryHealth.onState(
                    if (closed) DeliveryHealth.State.OFF else DeliveryHealth.State.CONNECTING
                )
                if (!closed) scheduleReconnect()
            }
        )
        socket = created
        try {
            created.connect()
            connected = true
            DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
            reconnectDelayMs = 5_000L
            synchronized(this) {
                for (topic in topics.keys) sendJoin(topic)
            }
            startHeartbeat()
        } catch (_: Throwable) {
            connected = false
            socket = null
            DeliveryHealth.onState(DeliveryHealth.State.CONNECTING)
            scheduleReconnect()
        }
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
            if (connected) {
                val ref = nextRef()
                lastHeartbeatRef = ref
                sendRaw(JSONArray().apply {
                    put(JSONObject.NULL)
                    put(ref)
                    put(heartbeatTopic())
                    put("heartbeat")
                    put(JSONObject())
                }.toString())
            } else if (!closed) {
                // The ear is closed: open it again. The heartbeat is
                // the only thing that runs for as long as the app
                // lives, so it is the natural watchdog.
                scheduleReconnect()
            }
        }, 25, 25, TimeUnit.SECONDS)
    }

    /**
     * The topic the heartbeat is sent on.
     *
     * THIS WAS THE BUG: the heartbeat used to go to the bare
     * "phoenix" topic, and the server answers a heartbeat on a
     * CHANNEL topic with a "phx_reply" — but a heartbeat on the
     * "phoenix" topic itself is swallowed without an answer.
     *
     * So the reply never came, the app never got a proof that the
     * fast path was alive, and after one minute it declared "التوصيل
     * الفوري مش متاح" and fell back to the slow path — while the
     * socket was open and working the whole time.
     *
     * The heartbeat now goes to one of the joined channel topics
     * (the topic the server really answers on), and the answer is
     * matched by its ref, so the answer to a JOIN is not mistaken
     * for the answer to a heartbeat.
     */
    private fun heartbeatTopic(): String = RealtimeHeartbeat.topicFor(topics.keys)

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

    private fun sendLeave(topic: String, ref: String) {
        if (ref.isBlank()) return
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
        socket?.send(text)
    }

    /** Parses one Realtime frame and reports the room of any broadcast. */
    private fun handleFrame(opcode: Int, payload: ByteArray) {
        val decoded = RealtimeFrame.decode(opcode, payload)
        try {
            onFrame(
                if (decoded == null) {
                    "op=$opcode raw=" + payload.size + "B"
                } else {
                    "op=$opcode topic=${decoded.topic} event=${decoded.event} raw=${decoded.raw}"
                }
            )
        } catch (_: Throwable) {
        }
        if (decoded == null) return
        // ANY frame from the server proves the socket is alive and the
        // server is talking to us — the heartbeat is the best proof,
        // but a join answer or a ping says the same thing.
        DeliveryHealth.onFrame()
        // The server answers our heartbeat with a "phx_reply" that
        // carries the ref of the heartbeat. That answer is the proof
        // that the fast path is really alive.
        //
        // The ref matters: the answer to a JOIN is a "phx_reply" too,
        // and counting it would prove nothing after the first join.
        if (RealtimeHeartbeat.isHeartbeatReply(
                decoded.topic, decoded.event, decoded.ref, lastHeartbeatRef)) {
            DeliveryHealth.onHeartbeat()
            return
        }
        // The other side read something: the tick under my message has
        // to appear now, not on the next safety net.
        if (RealtimeFrame.isReadEvent(decoded)) {
            val room = RealtimeFrame.roomOf(decoded) ?: return
            if (room.isNotBlank()) {
                DeliveryHealth.recordReadEvent()
                onRead(room)
            }
            return
        }
        // The typing signal shares the topic with the message ping, so
        // the event name is what tells them apart. A typing event must
        // never trigger a full sync — it says nothing about messages.
        if (decoded.event == RealtimeFrame.EVENT_TYPING) {
            val typing = RealtimeFrame.typingOf(decoded) ?: return
            DeliveryHealth.recordTypingEvent()
            onTyping(
                TypingEvent(
                    roomHash = typing.roomHash,
                    typing = typing.typing,
                    seq = typing.seq,
                    expiresAtMs = typing.expiresAtMs,
                    serverNowMs = typing.serverNowMs
                )
            )
            return
        }
        // Only a real message ping counts as one: a join reply or any
        // other frame must not be mistaken for "there is something new".
        if (!RealtimeFrame.isMessagePing(decoded)) return
        // A ping carries the room it refers to and nothing else — the
        // message itself still travels through the normal encrypted sync.
        val room = RealtimeFrame.roomOf(decoded) ?: return
        if (room.isNotBlank()) {
            DeliveryHealth.recordPing()
            onPing(room)
        }
    }

    companion object {
        /** Every listener of every open screen. */
        private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

        /** Every screen that wants the instant typing signal. */
        private val typingListeners = CopyOnWriteArrayList<(TypingEvent) -> Unit>()

        /** Every screen that wants the read-receipt signal. */
        private val readListeners = CopyOnWriteArrayList<(String) -> Unit>()

        /** Register a screen that wants instant pings. */
        fun addListener(listener: (String) -> Unit) {
            listeners.add(listener)
        }

        /** Unregister a screen. */
        fun removeListener(listener: (String) -> Unit) {
            listeners.remove(listener)
        }

        /** Register a screen that wants the instant typing signal. */
        fun addTypingListener(listener: (TypingEvent) -> Unit) {
            typingListeners.add(listener)
        }

        /** Unregister a screen. */
        fun removeTypingListener(listener: (TypingEvent) -> Unit) {
            typingListeners.remove(listener)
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

        /** Register a screen that wants the read-receipt signal. */
        fun addReadListener(listener: (String) -> Unit) {
            readListeners.add(listener)
        }

        /** Unregister a screen. */
        fun removeReadListener(listener: (String) -> Unit) {
            readListeners.remove(listener)
        }

        /** Fan a read-receipt event out to the open screens. */
        fun dispatchRead(roomHash: String) {
            for (l in readListeners) {
                try {
                    l(roomHash)
                } catch (_: Throwable) {
                }
            }
        }

        /** Fan a typing event out to the open screens. */
        fun dispatchTyping(event: TypingEvent) {
            for (l in typingListeners) {
                try {
                    l(event)
                } catch (_: Throwable) {
                    // A broken screen must never kill the signal.
                }
            }
        }
    }
}
