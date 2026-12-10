package com.wesal.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One nearby phone as shown in the offline screen. */
data class MeshPeer(
    val name: String,
    val address: String,
    val connected: Boolean,
    val lastSeenMs: Long = System.currentTimeMillis()
)

/**
 * Local, preference-backed storage for the offline (Bluetooth) mode:
 * the outgoing queue, the relay cache used for store-and-forward, the
 * "already seen" ids that stop packets from looping forever, and an archive
 * of messages that arrived without internet so they survive the next sync.
 */
class MeshStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("wesal_mesh", Context.MODE_PRIVATE)
    private val meshDir = File(appContext.filesDir, MESH_DIR).apply { mkdirs() }

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isAutoFallback(): Boolean = prefs.getBoolean(KEY_AUTO_FALLBACK, true)

    fun setAutoFallback(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_FALLBACK, enabled).apply()
    }

    fun lastPeerName(phoneHash: String): String =
        prefs.getString("$KEY_PEER_NAME$phoneHash", "").orEmpty()

    fun setLastPeerName(phoneHash: String, name: String) {
        if (phoneHash.isBlank() || name.isBlank()) return
        prefs.edit().putString("$KEY_PEER_NAME$phoneHash", name).apply()
    }

    // ---------------- outgoing queue ----------------

    @Synchronized
    fun outbox(): List<MeshEnvelope> = readEnvelopeList(KEY_OUTBOX)

    @Synchronized
    fun outboxCount(): Int = outbox().size

    @Synchronized
    fun queue(env: MeshEnvelope) {
        val list = outbox().toMutableList()
        if (list.any { it.id == env.id }) return
        list.add(env)
        // Keep the queue bounded; drop the oldest expired packets first.
        val now = System.currentTimeMillis()
        val cleaned = list.filterNot { it.isExpired(now) }.ifEmpty { list }
        writeEnvelopeList(KEY_OUTBOX, cleaned.takeLast(MAX_QUEUE))
    }

    @Synchronized
    fun removeQueued(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val drop = ids.toHashSet()
        writeEnvelopeList(KEY_OUTBOX, outbox().filterNot { drop.contains(it.id) })
    }

    // ---------------- relay cache (store & forward) ----------------

    @Synchronized
    fun relayBatch(): List<MeshEnvelope> {
        val now = System.currentTimeMillis()
        val list = readEnvelopeList(KEY_RELAY).filterNot { it.isExpired(now) || it.ttl <= 0 }
        if (list.size != readEnvelopeList(KEY_RELAY).size) writeEnvelopeList(KEY_RELAY, list)
        return list
    }

    @Synchronized
    fun rememberForRelay(env: MeshEnvelope) {
        if (env.ttl <= 0 || env.isExpired()) return
        val list = relayBatch().toMutableList()
        if (list.any { it.id == env.id }) return
        list.add(env)
        writeEnvelopeList(KEY_RELAY, list.takeLast(MAX_RELAY))
    }

    // ---------------- loop protection ----------------

    /** Returns true only the first time a packet id is seen on this phone. */
    @Synchronized
    fun markSeen(id: String): Boolean {
        if (id.isBlank()) return false
        val seen = readStringList(KEY_SEEN).toMutableList()
        if (seen.contains(id)) return false
        seen.add(id)
        writeStringList(KEY_SEEN, seen.takeLast(MAX_SEEN))
        return true
    }

    @Synchronized
    fun hasSeen(id: String): Boolean = readStringList(KEY_SEEN).contains(id)

    // ---------------- counters (for the UI) ----------------

    fun bumpDelivered() {
        prefs.edit().putLong(KEY_DELIVERED, deliveredCount() + 1L).apply()
    }

    fun deliveredCount(): Long = prefs.getLong(KEY_DELIVERED, 0L)

    fun bumpRelayed() {
        prefs.edit().putLong(KEY_RELAYED, relayedCount() + 1L).apply()
    }

    fun relayedCount(): Long = prefs.getLong(KEY_RELAYED, 0L)

    fun savePeers(peers: List<MeshPeer>) {
        val arr = JSONArray()
        peers.forEach { p ->
            arr.put(JSONObject().apply {
                put("n", p.name)
                put("a", p.address)
                put("c", p.connected)
                put("ts", p.lastSeenMs)
            })
        }
        prefs.edit().putString(KEY_PEERS, arr.toString()).apply()
    }

    fun loadPeers(): List<MeshPeer> = try {
        val raw = prefs.getString(KEY_PEERS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    MeshPeer(
                        name = o.optString("n", "جهاز قريب"),
                        address = o.optString("a", ""),
                        connected = o.optBoolean("c", false),
                        lastSeenMs = o.optLong("ts", 0L)
                    )
                )
            }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    // ---------------- offline message archive ----------------

    /** Messages that arrived over Bluetooth, kept apart from the server cache. */
    @Synchronized
    fun archiveIncoming(roomHash: String, message: ChatMessage) {
        if (roomHash.isBlank() || message.clientMsgId.isBlank()) return
        val list = archived(roomHash).toMutableList()
        if (list.any { it.clientMsgId == message.clientMsgId }) return
        list.add(message)
        val arr = JSONArray()
        list.takeLast(MAX_ARCHIVE).forEach { arr.put(it.toCacheJson()) }
        try {
            archiveFile(roomHash).writeText(arr.toString())
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun archived(roomHash: String): List<ChatMessage> = try {
        val f = archiveFile(roomHash)
        if (!f.exists()) emptyList() else readMessages(f.readText())
    } catch (_: Throwable) {
        emptyList()
    }

    /** Keeps the newest offline message for the chat-list preview. */
    @Synchronized
    fun lastArchived(roomHash: String): ChatMessage? = archived(roomHash).lastOrNull()

    fun hasPendingWork(): Boolean = outboxCount() > 0 || relayBatch().isNotEmpty()

    private fun archiveFile(roomHash: String): File = File(meshDir, "$roomHash.json")

    private fun readMessages(raw: String): List<ChatMessage> = try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(ChatMessage.fromCacheJson(o))
            }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    // ---------------- raw helpers ----------------

    private fun readEnvelopeList(key: String): List<MeshEnvelope> = try {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val env = arr.optJSONObject(i)?.let { MeshEnvelope.fromJson(it) } ?: continue
                add(env)
            }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun writeEnvelopeList(key: String, list: List<MeshEnvelope>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun readStringList(key: String): List<String> = try {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotBlank()) add(v)
            }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun writeStringList(key: String, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    companion object {
        const val MESH_DIR = "mesh_rooms"

        private const val KEY_ENABLED = "mesh_enabled"
        private const val KEY_AUTO_FALLBACK = "mesh_auto_fallback"
        private const val KEY_OUTBOX = "mesh_outbox"
        private const val KEY_RELAY = "mesh_relay"
        private const val KEY_SEEN = "mesh_seen"
        private const val KEY_PEERS = "mesh_peers"
        private const val KEY_DELIVERED = "mesh_delivered"
        private const val KEY_RELAYED = "mesh_relayed"
        private const val KEY_PEER_NAME = "mesh_peer_name_"
        private const val MAX_QUEUE = 150
        private const val MAX_RELAY = 120
        private const val MAX_SEEN = 600
        private const val MAX_ARCHIVE = 300

        /** Archive file for a room, shared with [LocalStore] so the chat list can merge it. */
        fun archivePath(context: Context, roomHash: String): File =
            File(File(context.applicationContext.filesDir, MESH_DIR), "$roomHash.json")
    }
}
