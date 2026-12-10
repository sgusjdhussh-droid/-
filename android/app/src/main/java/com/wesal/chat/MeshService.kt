package com.wesal.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Foreground service that keeps the zero-cost offline mode alive: it listens
 * for nearby Wesal phones over Bluetooth, delivers the queued messages, and
 * forwards packets that belong to somebody else (store & forward).
 *
 * Nothing here touches the internet. If the phone has no data at all — flying
 * on roaming with an empty package, for example — messages still move.
 */
class MeshService : Service() {

    private lateinit var store: LocalStore
    private lateinit var mesh: MeshStore
    private var bt: MeshBluetooth? = null
    private val handler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)

    @Volatile
    private var peerCount = 0

    @Volatile
    private var lastLog: String = ""

    private val pumpTask = object : Runnable {
        override fun run() {
            pump()
            handler.postDelayed(this, PUMP_PERIOD_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = LocalStore(this)
        mesh = MeshStore(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            mesh.setEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        ensureStarted()
        if (intent?.action == ACTION_PUMP) pump()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            bt?.stop()
        } catch (_: Throwable) {
        }
        bt = null
        started.set(false)
        running = false
        publishState()
        super.onDestroy()
    }

    private fun ensureStarted() {
        if (started.get()) return
        started.set(true)
        running = true
        val transport = MeshBluetooth(this, object : MeshBluetooth.Listener {
            override fun onPeersChanged(peers: List<MeshPeer>) {
                peerCount = peers.count { it.connected }
                mesh.savePeers(peers)
                publishState()
                // A new phone just showed up: hand it everything we are holding.
                pump()
            }

            override fun onEnvelopes(envelopes: List<MeshEnvelope>) {
                handleBatch(envelopes)
            }

            override fun onAck(ids: List<String>) {
                handleAck(ids)
            }

            override fun onLog(line: String) {
                lastLog = line
                publishState()
            }
        })
        bt = transport
        transport.start()
        handler.removeCallbacks(pumpTask)
        handler.postDelayed(pumpTask, 2_500L)
        publishState()
    }

    private fun pump() {
        val transport = bt ?: return
        if (transport.connectedCount <= 0) return
        val outbox = mesh.outbox()
        val relay = mesh.relayBatch().filter { env -> outbox.none { it.id == env.id } }
        val all = (outbox + relay).filterNot { it.isExpired() }
        if (all.isEmpty()) return
        transport.push(all)
    }

    /** A batch of packets arrived from one nearby phone. */
    private fun handleBatch(envelopes: List<MeshEnvelope>) {
        val myHash = store.getMyPhoneHash()
        if (myHash.isBlank()) return
        val acks = ArrayList<String>()
        var delivered = 0
        var relayed = 0
        for (env in envelopes) {
            if (env.isExpired()) continue
            if (env.isFor(myHash)) {
                if (!mesh.markSeen(env.id)) {
                    acks.add(env.id)
                    continue
                }
                val opened = MeshProtocol.open(store, env)
                if (opened == null) continue
                val (room, payload) = opened
                val message = MeshProtocol.toChatMessage(env, payload) ?: continue
                mesh.archiveIncoming(room.roomHash, message)
                store.updateRoom(room.roomHash) { r ->
                    r.copy(
                        lastPreview = message.summaryPreview(),
                        lastMessageAt = message.createdAtMs,
                        lastMsgMine = false,
                        unreadCount = r.unreadCount + 1
                    )
                }
                val senderName = payload.optString("nm", "").ifBlank { room.effectiveTitle() }
                val freshRoom = store.getRoom(room.roomHash) ?: room
                try {
                    NotificationHelper.notifyNewMessage(
                        this,
                        freshRoom,
                        senderName,
                        message.summaryPreview(),
                        freshRoom.unreadCount
                    )
                } catch (_: Throwable) {
                }
                mesh.bumpDelivered()
                delivered++
                acks.add(env.id)
                sendBroadcast(
                    Intent(ACTION_MESH_INCOMING)
                        .setPackage(packageName)
                        .putExtra(EXTRA_ROOM, room.roomHash)
                )
            } else if (!env.isMine(myHash)) {
                // Not mine: keep it and forward it to other phones later.
                // (Our own packets echoing back from a peer are skipped.)
                if (!mesh.markSeen(env.id)) continue
                val next = env.relayed() ?: continue
                mesh.rememberForRelay(next)
                relayed++
            }
        }
        if (acks.isNotEmpty()) bt?.sendAck(acks)
        if (delivered > 0 || relayed > 0) {
            mesh.bumpRelayed()
            if (delivered > 0) lastLog = "وصلت $delivered رسالة بدون نت 📨"
            publishState()
        }
        pump()
    }

    /** The receiving phone confirmed delivery: drop from the queue and turn ⏱ into ✓. */
    private fun handleAck(ids: List<String>) {
        if (ids.isEmpty()) return
        mesh.removeQueued(ids)
        for (id in ids) {
            markChatMessageDelivered(id)
        }
        mesh.bumpDelivered()
        lastLog = "اتسلمت ${ids.size} رسالة عبر البلوتوث ✓"
        publishState()
    }

    private fun markChatMessageDelivered(clientMsgId: String) {
        for (room in store.getRooms()) {
            val cached = store.loadCachedMessages(room.roomHash)
            val idx = cached.indexOfFirst { it.clientMsgId == clientMsgId }
            if (idx < 0) continue
            val updated = cached.toMutableList()
            updated[idx] = updated[idx].copy(sendState = SendState.SENT)
            store.saveCachedMessages(room.roomHash, updated)
            store.updateRoom(room.roomHash) { r ->
                r.copy(
                    lastPreview = updated[idx].summaryPreview(),
                    lastMessageAt = updated[idx].createdAtMs,
                    lastMsgMine = true
                )
            }
        }
    }

    // ---------------- notification / state ----------------

    private fun startAsForeground() {
        ensureChannel()
        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Throwable) {
            try {
                startForeground(NOTIF_ID, notif)
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MeshActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, MeshService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val queued = mesh.outboxCount()
        val text = when {
            peerCount > 0 && queued > 0 -> "$peerCount جهاز قريب • $queued رسالة في الطابور"
            peerCount > 0 -> "$peerCount جهاز قريب — الإرسال مجاني بدون نت"
            queued > 0 -> "بندوّر على جهاز قريب • $queued رسالة مستنية"
            else -> "بنستنى أي جهاز وصال قريب — من غير نت ولا فلوس"
        }
        return NotificationCompat.Builder(this, CHANNEL_MESH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_primary))
            .setContentTitle("📡 وضع بدون إنترنت شغال")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_MESH) != null) return
        val channel = NotificationChannel(
            CHANNEL_MESH,
            "الوضع بدون إنترنت",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "إشعار ثابت بيقول إن الإرسال عبر البلوتوث شغال"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun publishState() {
        peerCount = bt?.connectedCount ?: 0
        updateNotification()
        sendBroadcast(
            Intent(ACTION_MESH_STATE)
                .setPackage(packageName)
                .putExtra(EXTRA_PEERS, peerCount)
                .putExtra(EXTRA_QUEUE, mesh.outboxCount())
                .putExtra(EXTRA_LOG, lastLog)
        )
    }

    companion object {
        const val ACTION_STOP = "com.wesal.chat.MESH_STOP"
        const val ACTION_PUMP = "com.wesal.chat.MESH_PUMP"
        const val ACTION_MESH_STATE = "com.wesal.chat.MESH_STATE"
        const val ACTION_MESH_INCOMING = "com.wesal.chat.MESH_INCOMING"
        const val EXTRA_PEERS = "mesh_peers"
        const val EXTRA_QUEUE = "mesh_queue"
        const val EXTRA_LOG = "mesh_log"
        const val EXTRA_ROOM = "mesh_room"
        const val CHANNEL_MESH = "wesal_mesh_v1"
        private const val NOTIF_ID = 4242
        private const val PUMP_PERIOD_MS = 25_000L

        @Volatile
        var running: Boolean = false

        fun start(context: Context) {
            try {
                val intent = Intent(context, MeshService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, MeshService::class.java))
            } catch (_: Throwable) {
            }
        }

        /** Ask an already-running service to push the queue now. */
        fun requestPump(context: Context) {
            try {
                context.startService(
                    Intent(context, MeshService::class.java).setAction(ACTION_PUMP)
                )
            } catch (_: Throwable) {
            }
        }

        fun startIfEnabled(context: Context) {
            val mesh = MeshStore(context)
            if (!mesh.isEnabled()) return
            if (!mesh.hasPendingWork() && !LocalStore(context).isPhoneRegistered()) return
            start(context)
        }
    }
}

/** Small helper that puts a chat message into the offline queue. */
object MeshQueue {

    /** Queues a text message for Bluetooth delivery. Returns false when the room cannot go offline. */
    fun enqueueChatMessage(context: Context, room: SavedRoom, message: ChatMessage): Boolean {
        if (message.msgType != "text" || message.text.isBlank()) return false
        if (room.isGroup || room.partnerPhoneHash.isBlank() || room.partnerPubSpki.isBlank()) return false
        val store = LocalStore(context)
        val messageId = message.clientMsgId.ifBlank { java.util.UUID.randomUUID().toString() }
        val payload = message.toPayloadJson()
        val withMeta = try {
            org.json.JSONObject(payload).apply {
                put("nm", store.getDisplayName().ifBlank { "صديق على وصال" })
                put("pn", store.getMyPhoneE164())
                put("ts", if (message.createdAtMs > 0L) message.createdAtMs else System.currentTimeMillis())
            }.toString()
        } catch (_: Throwable) {
            payload
        }
        val env = MeshProtocol.seal(store, room, withMeta, messageId) ?: return false
        val mesh = MeshStore(context)
        mesh.setEnabled(true)
        mesh.queue(env)
        MeshService.start(context)
        MeshService.requestPump(context)
        return true
    }

    /** Composes a fresh offline text message for a room (used by the offline screen). */
    fun enqueueText(context: Context, room: SavedRoom, text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank()) return false
        if (room.isGroup || room.partnerPhoneHash.isBlank() || room.partnerPubSpki.isBlank()) return false
        val store = LocalStore(context)
        val messageId = java.util.UUID.randomUUID().toString()
        val payload = MeshProtocol.textPayload(store, clean)
        val env = MeshProtocol.seal(store, room, payload, messageId) ?: return false
        val mesh = MeshStore(context)
        mesh.setEnabled(true)
        mesh.queue(env)
        val now = System.currentTimeMillis()
        val message = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = messageId,
            senderDeviceId = store.getOrCreateDeviceId(),
            msgType = "text",
            text = clean,
            createdAtMs = now,
            sendState = SendState.SENDING
        )
        val cached = store.loadCachedMessages(room.roomHash).toMutableList()
        cached.add(message)
        store.saveCachedMessages(room.roomHash, cached)
        store.updateRoom(room.roomHash) { r ->
            r.copy(lastPreview = clean, lastMessageAt = now, lastMsgMine = true)
        }
        MeshService.start(context)
        MeshService.requestPump(context)
        return true
    }
}
