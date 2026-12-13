package com.wesal.chat

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted local backup (v1.61).
 *
 * Exports everything needed to rebuild this device's chats on a new
 * install — saved rooms (including their secrets), the cached messages
 * of every room, the AI buddy's name/memory/history and the profile —
 * as one JSON document encrypted with AES-256-GCM under a key derived
 * from a user-chosen password (PBKDF2-HMAC-SHA256, 120k iterations,
 * random salt). The backup file itself is a small JSON envelope:
 * {magic, v, iter, salt, data} where data is CryptoManager's
 * "b64(iv):b64(ciphertext)" string. Without the password the file is
 * indistinguishable from noise; nothing leaves the device unencrypted.
 */
object BackupManager {

    private const val MAGIC = "WESAL-BACKUP"
    private const val ITERATIONS = 120_000
    private const val MAX_BACKUP_BYTES = 40 * 1024 * 1024

    data class RestoreResult(val rooms: Int, val caches: Int)

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val raw = CryptoManager.pbkdf2HmacSha256(
            password.toByteArray(Charsets.UTF_8), salt, iterations, 32
        )
        return SecretKeySpec(raw, "AES")
    }

    /** Builds the encrypted backup file bytes. Blocking — call on IO. */
    fun buildBackup(store: LocalStore, password: String): ByteArray? {
        return try {
            val rooms = store.getRooms()
            val caches = JSONObject()
            var cacheCount = 0
            for (room in rooms) {
                // v1.69: one corrupt room cache must not kill the whole backup.
                try {
                    val raw = store.exportCacheRaw(room.roomHash) ?: continue
                    caches.put(room.roomHash, JSONArray(raw))
                    cacheCount++
                } catch (_: Throwable) {
                }
            }
            val plain = JSONObject()
                .put("app", "wesal")
                .put("v", 1)
                .put("createdAt", System.currentTimeMillis())
                .put("rooms", JSONArray(store.exportRoomsRaw()))
                // v1.69: clone the account itself — device id, auth token
                // and the ECDH identity pair. Without these, phone DMs
                // restored on a new device could never decrypt again
                // (the partner still encrypts to the OLD identity key).
                .put(
                    "account", JSONObject()
                        .put("deviceId", store.getOrCreateDeviceId())
                        .put("authToken", store.getOrCreateAuthToken())
                        .put("phoneHash", store.getMyPhoneHash())
                        .put("phoneE164", store.getMyPhoneE164())
                        .put("hasPin", store.hasRecoveryPin())
                        .put("idPriv", store.getOrCreateIdentityEcdhPair().privatePkcs8B64)
                        .put("idPub", store.getOrCreateIdentityEcdhPair().publicSpkiB64)
                )
                .put("caches", caches)
                .put(
                    "ai", JSONObject()
                        .put("name", store.getAiName())
                        .put("memory", store.getAiMemory())
                        .put("historyRaw", store.getAiHistoryRaw())
                )
                .put(
                    "profile", JSONObject()
                        .put("displayName", store.getDisplayName())
                        .put("about", store.getAbout())
                        .put("photoB64", profilePhotoB64(store))
                )
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val key = deriveKey(password, salt, ITERATIONS)
            val envelope = JSONObject()
                .put("magic", MAGIC)
                .put("v", 1)
                .put("iter", ITERATIONS)
                .put("salt", CryptoManager.encodeBase64(salt))
                .put("data", CryptoManager.encryptString(plain.toString(), key))
            envelope.toString().toByteArray(Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun profilePhotoB64(store: LocalStore): String = try {
        val f = store.profilePhotoFile()
        if (f.isFile && f.length() in 1..3_000_000L) {
            CryptoManager.encodeBase64(f.readBytes())
        } else {
            ""
        }
    } catch (_: Throwable) {
        ""
    }

    /**
     * Restores a backup built by [buildBackup]. Returns null (and changes
     * nothing) on any problem: wrong password, corrupt or foreign file.
     * Rooms are merged by roomHash — backup entries win, rooms that only
     * exist locally are kept. Blocking — call on IO.
     */
    fun restoreBackup(store: LocalStore, bytes: ByteArray, password: String): RestoreResult? {
        if (bytes.isEmpty() || bytes.size > MAX_BACKUP_BYTES) return null
        return try {
            val envelope = JSONObject(String(bytes, Charsets.UTF_8))
            if (envelope.optString("magic") != MAGIC) return null
            val iterations = envelope.optInt("iter", ITERATIONS).coerceIn(10_000, 1_000_000)
            val salt = CryptoManager.decodeBase64(envelope.optString("salt"))
            if (salt.isEmpty()) return null
            val key = deriveKey(password, salt, iterations)
            val plainText = CryptoManager.decryptString(envelope.optString("data"), key)
                ?: return null
            val plain = JSONObject(plainText)
            if (plain.optString("app") != "wesal") return null

            // Merge rooms: backup wins on conflict, local-only rooms stay.
            val backupRooms = plain.optJSONArray("rooms") ?: JSONArray()
            val merged = LinkedHashMap<String, JSONObject>()
            try {
                val local = JSONArray(store.exportRoomsRaw())
                for (i in 0 until local.length()) {
                    val o = local.getJSONObject(i)
                    o.optString("roomHash").takeIf { it.isNotBlank() }?.let { merged[it] = o }
                }
            } catch (_: Throwable) {
            }
            var roomCount = 0
            for (i in 0 until backupRooms.length()) {
                val o = backupRooms.getJSONObject(i)
                val hash = o.optString("roomHash")
                if (hash.isBlank()) continue
                merged[hash] = o
                roomCount++
            }
            val mergedArr = JSONArray()
            merged.values.forEach { mergedArr.put(it) }
            store.importRoomsRaw(mergedArr.toString())

            // v1.69: restore the account identity — but only when this
            // device is unregistered or already belongs to the same phone
            // number. Restoring someone else's backup onto a signed-in
            // device must never hijack the current account.
            val account = plain.optJSONObject("account")
            if (account != null) {
                val backupPhoneHash = account.optString("phoneHash")
                val currentPhoneHash = store.getMyPhoneHash()
                if (backupPhoneHash.isNotBlank() &&
                    (!store.isPhoneRegistered() || currentPhoneHash == backupPhoneHash)
                ) {
                    try {
                        store.restoreAccountIdentity(
                            deviceId = account.optString("deviceId"),
                            authToken = account.optString("authToken"),
                            phoneHash = backupPhoneHash,
                            phoneE164 = account.optString("phoneE164"),
                            hasPin = account.optBoolean("hasPin", false),
                            identityPrivPkcs8B64 = account.optString("idPriv"),
                            identityPubSpkiB64 = account.optString("idPub")
                        )
                    } catch (_: Throwable) {
                    }
                }
            }

            // Cached messages only for rooms that exist after the merge.
            val caches = plain.optJSONObject("caches")
            var cacheCount = 0
            if (caches != null) {
                val keys = caches.keys()
                while (keys.hasNext()) {
                    val hash = keys.next()
                    if (!merged.containsKey(hash)) continue
                    val arr = caches.optJSONArray(hash) ?: continue
                    store.importCacheRaw(hash, arr.toString())
                    cacheCount++
                }
            }

            val ai = plain.optJSONObject("ai")
            if (ai != null) {
                ai.optString("name").takeIf { it.isNotBlank() }?.let { store.setAiName(it) }
                if (ai.has("memory")) store.setAiMemory(ai.optString("memory"))
                if (ai.has("historyRaw")) store.setAiHistoryRaw(ai.optString("historyRaw"))
            }
            val profile = plain.optJSONObject("profile")
            if (profile != null) {
                profile.optString("displayName").takeIf { it.isNotBlank() }
                    ?.let { store.setDisplayName(it) }
                profile.optString("about").takeIf { it.isNotBlank() }
                    ?.let { store.setAbout(it) }
                val photoB64 = profile.optString("photoB64")
                if (photoB64.isNotBlank()) {
                    try {
                        val bytes = CryptoManager.decodeBase64(photoB64)
                        if (bytes.isNotEmpty() && bytes.size <= 3_000_000) {
                            val target = store.profilePhotoFile()
                            val tmp = java.io.File(target.parentFile, target.name + ".tmp")
                            tmp.writeBytes(bytes)
                            if (!tmp.renameTo(target)) {
                                tmp.copyTo(target, overwrite = true)
                                tmp.delete()
                            }
                            store.bumpProfilePhotoVersion()
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            RestoreResult(rooms = roomCount, caches = cacheCount)
        } catch (_: Throwable) {
            null
        }
    }
}
