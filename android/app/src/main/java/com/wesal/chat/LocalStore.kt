package com.wesal.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LocalStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("wesal_prefs", Context.MODE_PRIVATE)
    private val cacheDir = File(appContext.filesDir, "rooms_cache").apply { mkdirs() }

    @Synchronized
    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "and_" + UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun getDisplayName(): String = prefs.getString(KEY_DISPLAY_NAME, "")?.trim().orEmpty()

    fun setDisplayName(name: String) {
        prefs.edit().putString(KEY_DISPLAY_NAME, name.trim()).apply()
    }

    fun isDarkMode(): Boolean = prefs.getBoolean(KEY_DARK_MODE, true)

    fun setDarkMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_MODE, enabled).apply()
    }

    fun isLiveBgEnabled(): Boolean = prefs.getBoolean(KEY_LIVE_BG, true)

    fun setLiveBgEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_BG, enabled).apply()
    }

    fun isAutoOpenEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_OPEN, true)

    fun setAutoOpenEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_OPEN, enabled).apply()
    }

    @Synchronized
    fun getOrCreatePendingEcdhPair(): CryptoManager.EncodedEcdhPair {
        val priv = prefs.getString(KEY_PENDING_PRIV, null)
        val pub = prefs.getString(KEY_PENDING_PUB, null)
        if (!priv.isNullOrBlank() && !pub.isNullOrBlank()) {
            return CryptoManager.EncodedEcdhPair(priv, pub)
        }
        return rotatePendingEcdhPair()
    }

    @Synchronized
    fun rotatePendingEcdhPair(): CryptoManager.EncodedEcdhPair {
        val created = CryptoManager.generateEcdhKeyPair()
        prefs.edit()
            .putString(KEY_PENDING_PRIV, created.privatePkcs8B64)
            .putString(KEY_PENDING_PUB, created.publicSpkiB64)
            .apply()
        return created
    }

    fun getDraft(roomHash: String): String =
        prefs.getString("draft_$roomHash", "").orEmpty()

    fun setDraft(roomHash: String, text: String) {
        if (text.isEmpty()) {
            prefs.edit().remove("draft_$roomHash").apply()
        } else {
            prefs.edit().putString("draft_$roomHash", text).apply()
        }
    }

    @Synchronized
    fun getRooms(): List<SavedRoom> {
        val raw = prefs.getString(KEY_ROOMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<SavedRoom>()
            for (i in 0 until arr.length()) {
                list.add(SavedRoom.fromJson(arr.getJSONObject(i)))
            }
            list.sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun getRoom(roomHash: String): SavedRoom? = getRooms().firstOrNull { it.roomHash == roomHash }

    @Synchronized
    fun upsertRoom(room: SavedRoom) {
        val list = getRooms().toMutableList()
        val idx = list.indexOfFirst { it.roomHash == room.roomHash }
        if (idx >= 0) list[idx] = room else list.add(room)
        saveRooms(list)
    }

    @Synchronized
    fun updateRoom(roomHash: String, transform: (SavedRoom) -> SavedRoom) {
        val list = getRooms().toMutableList()
        val idx = list.indexOfFirst { it.roomHash == roomHash }
        if (idx >= 0) {
            list[idx] = transform(list[idx])
            saveRooms(list)
        }
    }

    @Synchronized
    fun deleteRoom(roomHash: String) {
        val list = getRooms().filterNot { it.roomHash == roomHash }
        saveRooms(list)
        File(cacheDir, "$roomHash.json").delete()
        prefs.edit().remove("draft_$roomHash").remove("rev_$roomHash").apply()
    }

    private fun saveRooms(rooms: List<SavedRoom>) {
        val arr = JSONArray()
        rooms.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ROOMS, arr.toString()).apply()
    }

    fun getLastRev(roomHash: String): Long = prefs.getLong("rev_$roomHash", 0L)

    fun setLastRev(roomHash: String, rev: Long) {
        prefs.edit().putLong("rev_$roomHash", rev).apply()
    }

    @Synchronized
    fun loadCachedMessages(roomHash: String): List<ChatMessage> {
        val f = File(cacheDir, "$roomHash.json")
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val out = ArrayList<ChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                out.add(ChatMessage.fromCacheJson(arr.getJSONObject(i)))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun saveCachedMessages(roomHash: String, messages: List<ChatMessage>) {
        try {
            // Keep latest 180 messages cached to keep app storage crisp and fast
            val slice = if (messages.size > 180) messages.takeLast(180) else messages
            val arr = JSONArray()
            slice.forEach { arr.put(it.toCacheJson()) }
            val tmp = File(cacheDir, "$roomHash.tmp")
            val dst = File(cacheDir, "$roomHash.json")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(dst)) {
                dst.writeText(arr.toString())
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    fun clearCachedMessages(roomHash: String) {
        File(cacheDir, "$roomHash.json").delete()
        setLastRev(roomHash, 0L)
    }

    companion object {
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_LIVE_BG = "live_bg"
        private const val KEY_AUTO_OPEN = "auto_open_chat"
        private const val KEY_PENDING_PRIV = "pending_ecdh_priv"
        private const val KEY_PENDING_PUB = "pending_ecdh_pub"
        private const val KEY_ROOMS = "saved_rooms_v1"

        fun avatarColorFor(seed: String): Int {
            val palette = intArrayOf(
                0xFF00897B.toInt(),
                0xFF1E88E5.toInt(),
                0xFF8E24AA.toInt(),
                0xFFD81B60.toInt(),
                0xFF3949AB.toInt(),
                0xFF00ACC1.toInt(),
                0xFFF4511E.toInt(),
                0xFF43A047.toInt()
            )
            val idx = (seed.hashCode() and 0x7FFFFFFF) % palette.size
            return palette[idx]
        }
    }
}
