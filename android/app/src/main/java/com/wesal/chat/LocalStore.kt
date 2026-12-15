package com.wesal.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LocalStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("wesal_prefs", Context.MODE_PRIVATE)

    // Decoded-avatar memory cache: without it, every room/person row bind
    // re-decoded Base64 + JPEG on the main thread (visible scroll jank).
    // Bounded; entries are evicted explicitly when a new avatar lands.
    private val avatarBmpCache = android.util.LruCache<String, android.graphics.Bitmap>(48)
    private val cacheDir = File(appContext.filesDir, "rooms_cache").apply { mkdirs() }

    @Synchronized
    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "and_" + UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    @Synchronized
    fun setDeviceId(accountId: String) {
        prefs.edit().putString(KEY_DEVICE_ID, accountId).apply()
    }

    fun getDisplayName(): String = prefs.getString(KEY_DISPLAY_NAME, "")?.trim().orEmpty()

    fun isRoomsSearchAtBottom(): Boolean = prefs.getBoolean("rooms_search_at_bottom", false)

    fun setRoomsSearchAtBottom(value: Boolean) {
        prefs.edit().putBoolean("rooms_search_at_bottom", value).apply()
    }

    fun setDisplayName(name: String) {
        prefs.edit().putString(KEY_DISPLAY_NAME, name.trim()).apply()
    }

    // --- Public avatars cache (hash -> version + base64), filled on demand ---
    fun getAvatarEntry(phoneHash: String): Pair<Long, String>? {
        if (phoneHash.isBlank()) return null
        val raw = prefs.getString(KEY_AVATARS, null) ?: return null
        return try {
            val entry = org.json.JSONObject(raw).optJSONObject(phoneHash) ?: return null
            val b64 = entry.optString("b", "")
            if (b64.isBlank()) null else entry.optLong("v", 0L) to b64
        } catch (_: Throwable) {
            null
        }
    }

    fun putAvatarEntry(phoneHash: String, ver: Long, base64: String) {
        if (phoneHash.isBlank() || base64.isBlank()) return
        try {
            val root = prefs.getString(KEY_AVATARS, null)?.let { org.json.JSONObject(it) } ?: org.json.JSONObject()
            root.put(phoneHash, org.json.JSONObject().apply {
                put("v", ver)
                put("b", base64)
            })
            // keep the cache bounded: drop oldest-ish entries beyond 60 people
            if (root.length() > 60) {
                val keys = root.keys()
                while (root.length() > 60 && keys.hasNext()) root.remove(keys.next())
            }
            prefs.edit().putString(KEY_AVATARS, root.toString()).apply()
            avatarBmpCache.remove(phoneHash)
        } catch (_: Throwable) {
        }
    }

    /** Decoded avatar bitmap for a user hash, or null (letter avatar then). */
    fun avatarBitmap(phoneHash: String): android.graphics.Bitmap? {
        avatarBmpCache.get(phoneHash)?.let { return it }
        val b64 = getAvatarEntry(phoneHash)?.second ?: return null
        val bmp = try {
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
        if (bmp != null) avatarBmpCache.put(phoneHash, bmp)
        return bmp
    }

    /** Local profile photo (my avatar). JPEG lives in filesDir/profile_photo.jpg; version busts caches. */
    fun profilePhotoFile(): File = File(appContext.filesDir, "profile_photo.jpg")

    fun setProfilePhotoOwner(phoneHash: String) {
        if (phoneHash.isNotBlank()) prefs.edit().putString(KEY_PROFILE_PHOTO_OWNER, phoneHash).apply()
    }

    /** Bind an older local photo to the currently signed-in account once, before logout can occur. */
    fun bindLegacyProfilePhotoToCurrentAccount() {
        if (profilePhotoFile().isFile && prefs.getString(KEY_PROFILE_PHOTO_OWNER, "").isNullOrBlank()) {
            setProfilePhotoOwner(getMyPhoneHash())
        }
    }

    fun hasProfilePhoto(): Boolean {
        if (!profilePhotoFile().isFile || profilePhotoFile().length() <= 0L) return false
        val current = getMyPhoneHash()
        val owner = prefs.getString(KEY_PROFILE_PHOTO_OWNER, "").orEmpty()
        return current.isNotBlank() && owner == current
    }

    fun getProfilePhotoVersion(): Long = prefs.getLong(KEY_PROFILE_PHOTO_VER, 0L)

    fun bumpProfilePhotoVersion() {
        prefs.edit().putLong(KEY_PROFILE_PHOTO_VER, System.currentTimeMillis()).apply()
    }

    fun clearProfilePhoto() {
        runCatching { profilePhotoFile().delete() }
        bumpProfilePhotoVersion()
    }

    /** Voice playback speed: 0=1×, 1=1.5×, 2=2×. */
    fun getVoiceSpeedIndex(): Int = prefs.getInt(KEY_VOICE_SPEED, 0).coerceIn(0, 2)

    fun setVoiceSpeedIndex(index: Int) {
        prefs.edit().putInt(KEY_VOICE_SPEED, index.coerceIn(0, 2)).apply()
    }

    /** User-picked app accent key (violet is the original Wesal identity). */
    fun getAccentKey(): String = prefs.getString(KEY_ACCENT, "violet") ?: "violet"

    fun setAccentKey(key: String) {
        prefs.edit().putString(KEY_ACCENT, key).apply()
    }

    /** Private account: strangers must be accepted friends before DMing me. */
    fun isAccountPrivate(): Boolean = prefs.getBoolean(KEY_ACCOUNT_PRIVATE, false)

    fun setAccountPrivate(value: Boolean) {
        prefs.edit().putBoolean(KEY_ACCOUNT_PRIVATE, value).apply()
    }

    /** Paper day-cycle: 0 = follows the clock, 1 = permanent warm day. */
    fun getDayCycleMode(): Int = prefs.getInt(KEY_DAY_CYCLE, 0)

    fun setDayCycleMode(mode: Int) {
        prefs.edit().putInt(KEY_DAY_CYCLE, mode).apply()
    }

    /** Ghost mode: invisible to non-friends everywhere (server-enforced). */
    fun isGhostMode(): Boolean = prefs.getBoolean(KEY_GHOST_MODE, false)

    fun setGhostMode(value: Boolean) {
        prefs.edit().putBoolean(KEY_GHOST_MODE, value).apply()
    }

    fun isSendSoundEnabled(): Boolean = prefs.getBoolean(KEY_SEND_SOUND, true)

    /**
     * Thread roots hidden on THIS device only (their replies stay intact
     * for everyone else — hiding is not deleting). Stored entries are
     * "rootId|replyCountAtHide": if the count later grows, the thread
     * resurfaces as «خيط مخفي — رد جديد» instead of staying buried.
     */
    fun getHiddenThreadRoots(roomHash: String): Set<String> =
        (prefs.getStringSet("hidden_threads_$roomHash", emptySet()) ?: emptySet())
            .map { it.substringBefore('|') }
            .toSet()

    fun getHiddenThreadBaseline(roomHash: String, rootClientId: String): Int {
        val raw = prefs.getStringSet("hidden_threads_$roomHash", emptySet()) ?: emptySet()
        val entry = raw.firstOrNull { it.substringBefore('|') == rootClientId }
            ?: return 0
        return entry.substringAfter('|', "0").toIntOrNull() ?: 0
    }

    fun hideThreadRoot(roomHash: String, rootClientId: String, replyCount: Int) {
        val key = "hidden_threads_$roomHash"
        val cur = (prefs.getStringSet(key, emptySet()) ?: emptySet())
            .filter { it.substringBefore('|') != rootClientId }
            .toMutableSet()
        cur.add("$rootClientId|$replyCount")
        prefs.edit().putStringSet(key, cur).apply()
    }

    fun unhideThreadRoot(roomHash: String, rootClientId: String) {
        val key = "hidden_threads_$roomHash"
        val cur = (prefs.getStringSet(key, emptySet()) ?: emptySet())
            .filter { it.substringBefore('|') != rootClientId }
            .toSet()
        prefs.edit().putStringSet(key, cur).apply()
    }

    /** Group pulse («النبض الجماعي»): 0=everyone, 1=contacts only,
     *  2=nobody (mutual: I neither see nor am seen in group stats). */
    fun getGroupPulseMode(): Int = prefs.getInt(KEY_GROUP_PULSE_MODE, 0)

    fun setGroupPulseMode(value: Int) {
        prefs.edit().putInt(KEY_GROUP_PULSE_MODE, value).apply()
    }

    /** Cached TURN iceServers JSON + fetch time (12 h cache). */
    fun getTurnCache(): Pair<String, Long> =
        (prefs.getString("turn_ice_servers", "") ?: "") to
            prefs.getLong("turn_ice_servers_at", 0L)

    fun setTurnCache(json: String, atMs: Long) {
        prefs.edit()
            .putString("turn_ice_servers", json)
            .putLong("turn_ice_servers_at", atMs)
            .apply()
    }

    /** Last call's role on this device (for offline log reconciliation). */
    fun setCallRole(roomHash: String, callId: String, isCaller: Boolean) {
        prefs.edit().putString("call_role_$roomHash", "$callId|${if (isCaller) 1 else 0}").apply()
    }

    fun getCallRole(roomHash: String, callId: String): Boolean? {
        val raw = prefs.getString("call_role_$roomHash", null) ?: return null
        if (raw.substringBefore('|') != callId) return null
        return raw.substringAfter('|') == "1"
    }

    /** «المزاج»: on-device conversation weather (opt-in, default off). */
    fun isMoodEnabled(): Boolean = prefs.getBoolean(KEY_MOOD_ENABLED, false)

    fun setMoodEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_MOOD_ENABLED, value).apply()
    }

    /**
     * One daily mood bucket per room (date -> band). Nothing finer.
     * Retention: 90 days max — older buckets are pruned on every write.
     */
    fun recordMoodBucket(roomHash: String, dayKey: String, band: String) {
        val editor = prefs.edit()
        editor.putString("mood_b_${roomHash}_$dayKey", band)
        val cutoff = System.currentTimeMillis() - 90L * 24 * 60 * 60 * 1000
        val prefix = "mood_b_${roomHash}_"
        for (key in prefs.all.keys) {
            if (!key.startsWith(prefix)) continue
            val parts = key.removePrefix(prefix).split("-")
            val year = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val doy = parts.getOrNull(1)?.toIntOrNull() ?: continue
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.YEAR, year)
                set(java.util.Calendar.DAY_OF_YEAR, doy)
            }
            if (cal.timeInMillis < cutoff) editor.remove(key)
        }
        editor.apply()
    }

    /** Opting out wipes every stored mood bucket (privacy promise). */
    fun clearMoodData() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith("mood_b_")) editor.remove(key)
        }
        editor.apply()
    }

    // --- daily digest («ملخص اللي فاتك امبارح») ---------------------
    // Everything here stays on the device: the summary is built from the
    // cached messages the phone already holds, and it is deleted from the
    // device the moment the user asks for it.

    /** Is the scheduled daily summary on? */
    fun isDailyDigestEnabled(): Boolean = prefs.getBoolean(KEY_DIGEST_ENABLED, true)

    fun setDailyDigestEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_DIGEST_ENABLED, value).apply()
    }

    /** The local hour the summary is delivered at (0..23). */
    fun getDigestHour(): Int = prefs.getInt(KEY_DIGEST_HOUR, 9).coerceIn(0, 23)

    fun setDigestHour(hour: Int) {
        prefs.edit().putInt(KEY_DIGEST_HOUR, hour.coerceIn(0, 23)).apply()
    }

    /**
     * The day that was already summarized — the guard that keeps the
     * summary to one per day, no matter how often the worker fires.
     */
    fun getLastDigestDayKey(): String = prefs.getString(KEY_DIGEST_LAST_DAY, "") ?: ""

    fun setLastDigestDayKey(dayKey: String) {
        prefs.edit().putString(KEY_DIGEST_LAST_DAY, dayKey).apply()
    }

    /**
     * The key of what was summarized last, per period ("day", "week",
     * "month"). It is what stops the same period from being summarized
     * twice.
     */
    fun getDigestPeriodKey(periodId: String): String =
        prefs.getString(KEY_DIGEST_PERIOD_PREFIX + periodId, "") ?: ""

    fun setDigestPeriodKey(periodId: String, key: String) {
        prefs.edit().putString(KEY_DIGEST_PERIOD_PREFIX + periodId, key).apply()
    }

    /** The weekday the weekly summary is delivered on (1 = Sunday). */
    fun getDigestWeekday(): Int = prefs.getInt(KEY_DIGEST_WEEKDAY, 2).coerceIn(1, 7)

    fun setDigestWeekday(weekday: Int) {
        prefs.edit().putInt(KEY_DIGEST_WEEKDAY, weekday.coerceIn(1, 7)).apply()
    }

    /** Is the scheduled weekly summary on? */
    fun isWeeklyDigestEnabled(): Boolean = prefs.getBoolean(KEY_DIGEST_WEEKLY_ENABLED, false)

    fun setWeeklyDigestEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_DIGEST_WEEKLY_ENABLED, value).apply()
    }

    /** The stored summary itself (JSON), kept on the device only. */
    fun getLastDigestJson(): String? = prefs.getString(KEY_DIGEST_LAST_JSON, null)

    fun setLastDigestJson(json: String) {
        prefs.edit().putString(KEY_DIGEST_LAST_JSON, json).apply()
    }

    /** Wipes every stored summary from the device. */
    fun clearDigestData() {
        val editor = prefs.edit()
        editor.remove(KEY_DIGEST_LAST_DAY).remove(KEY_DIGEST_LAST_JSON)
        for (key in prefs.all.keys) {
            if (key.startsWith(KEY_DIGEST_PERIOD_PREFIX)) editor.remove(key)
        }
        editor.apply()
    }

    // --- instant delivery (Realtime) ---------------------------------
    // Each room gets a random token that only this device (and the
    // server) knows. The server pushes a content-free "something new"
    // ping on the topic `nt:<token>`, so nobody else can listen in.

    fun getNotifyToken(roomHash: String): String {
        val map = notifyTokens()
        return map.optString(roomHash, "")
    }

    fun setNotifyToken(roomHash: String, token: String) {
        val map = notifyTokens()
        map.put(roomHash, token)
        prefs.edit().putString(KEY_NOTIFY_TOKENS, map.toString()).apply()
    }

    fun removeNotifyToken(roomHash: String) {
        val map = notifyTokens()
        map.remove(roomHash)
        prefs.edit().putString(KEY_NOTIFY_TOKENS, map.toString()).apply()
    }

    /** The device id the tokens were last registered with. */
    fun getNotifyTokenDevice(): String = prefs.getString(KEY_NOTIFY_TOKEN_DEVICE, "") ?: ""

    fun setNotifyTokenDevice(deviceId: String) {
        prefs.edit().putString(KEY_NOTIFY_TOKEN_DEVICE, deviceId).apply()
    }

    // --- the account signal ------------------------------------------
    //
    // ONE token PER PHONE: the phone listens on the single Realtime topic
    // `nt:<token>` and the server announces every room of the account
    // there. The per-room tokens above cannot reach a conversation the
    // phone has not discovered yet (the first message of a brand-new
    // contact), so the account signal is what makes the delivery truly
    // event-driven.
    //
    // The token belongs to THIS phone, not to the account: a second
    // phone of the same account gets its own token and its own topic,
    // so registering on the new phone can never silence the old one.

    fun getAccountNotifyToken(): String = prefs.getString(KEY_ACCOUNT_NOTIFY_TOKEN, "") ?: ""

    fun setAccountNotifyToken(token: String) {
        prefs.edit().putString(KEY_ACCOUNT_NOTIFY_TOKEN, token).apply()
    }

    /** The install the account token was last registered for. */
    fun getAccountNotifyTokenDevice(): String = prefs.getString(KEY_ACCOUNT_TOKEN_DEVICE, "") ?: ""

    fun setAccountNotifyTokenDevice(deviceId: String) {
        prefs.edit().putString(KEY_ACCOUNT_TOKEN_DEVICE, deviceId).apply()
    }

    /**
     * The id of THIS installation — never the account id.
     *
     * The account id is shared by every phone of the account, so it
     * cannot tell two phones apart: when the second one registered its
     * signal, it would have overwritten the first one. The install id
     * is random, local and permanent, so the server can keep one signal
     * row per phone.
     */
    @Synchronized
    fun getInstallId(): String {
        val existing = prefs.getString(KEY_INSTALL_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "inst_" + UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_INSTALL_ID, created).apply()
        return created
    }

    // --- the push token (Firebase Cloud Messaging) --------------------
    //
    // Only used when the app was built with a Firebase project. It is
    // the token that lets a phone that is not running at all be woken
    // up when a message lands.

    fun getPushToken(): String = prefs.getString(KEY_PUSH_TOKEN, "") ?: ""

    fun getPushTokenAccountId(): String = prefs.getString("push_token_account_id", "") ?: ""

    fun setPushToken(token: String, accountId: String) {
        prefs.edit().putString(KEY_PUSH_TOKEN, token).putString("push_token_account_id", accountId).apply()
    }

    fun clearPushToken() {
        prefs.edit().remove(KEY_PUSH_TOKEN).remove("push_token_account_id").apply()
    }

    private fun notifyTokens(): JSONObject {
        val raw = prefs.getString(KEY_NOTIFY_TOKENS, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    /**
     * Last measured cold start: process start -> first frame, in ms.
     * Measured on the user's own device, so the claim is real.
     */
    fun getLastStartMs(): Long = prefs.getLong(KEY_LAST_START_MS, 0L)

    fun setLastStartMs(ms: Long) {
        if (ms <= 0L) return
        prefs.edit().putLong(KEY_LAST_START_MS, ms).apply()
    }

    /** In-app reduced motion (Telegram-style power saving for effects). */
    fun isReducedMotion(): Boolean = prefs.getBoolean(KEY_REDUCED_MOTION, false)

    fun setReducedMotion(value: Boolean) {
        prefs.edit().putBoolean(KEY_REDUCED_MOTION, value).apply()
    }

    /** Tactile tick on button presses (default on). */
    fun isPressHapticsEnabled(): Boolean = prefs.getBoolean(KEY_PRESS_HAPTICS, true)

    fun setPressHapticsEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_PRESS_HAPTICS, value).apply()
    }

    /** «الخيط»: show thread badges under root messages (default on). */
    fun isThreadBadgesEnabled(): Boolean = prefs.getBoolean(KEY_THREAD_BADGES, true)

    fun setThreadBadgesEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_THREAD_BADGES, value).apply()
    }

    /** Data saver: lighter images + slower status refresh = less mobile data. */
    fun isDataSaver(): Boolean = prefs.getBoolean(KEY_DATA_SAVER, false)

    // ---- voice-note transcripts (record -> text), per message ----
    fun getVoiceTranscript(key: String): String {
        val obj = try { JSONObject(prefs.getString("voice_transcripts", "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
        return obj.optString(key, "")
    }

    fun setVoiceTranscript(key: String, text: String) {
        val obj = try { JSONObject(prefs.getString("voice_transcripts", "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
        obj.put(key, text)
        prefs.edit().putString("voice_transcripts", obj.toString()).apply()
    }

    fun getAllVoiceTranscripts(): Map<String, String> {
        val obj = try { JSONObject(prefs.getString("voice_transcripts", "{}") ?: "{}") } catch (_: Throwable) { return emptyMap() }
        val out = HashMap<String, String>()
        val it = obj.keys()
        while (it.hasNext()) { val k = it.next(); out[k] = obj.optString(k, "") }
        return out
    }

    // ---- away auto-reply ("I'm offline now", once per chat) ----
    fun isAwayMode(): Boolean = prefs.getBoolean("away_mode", false)
    fun setAwayMode(v: Boolean) { prefs.edit().putBoolean("away_mode", v).apply() }
    fun getAwayText(): String = prefs.getString("away_text", "🌙 صاحب الحساب قافل دلوقتي، هيرد عليك أول ما يفتح التطبيق") ?: "🌙 صاحب الحساب قافل دلوقتي"
    fun setAwayText(v: String) { prefs.edit().putString("away_text", v).apply() }
    fun getAwayReplied(): Map<String, Long> {
        val obj = try { JSONObject(prefs.getString("away_replied", "{}") ?: "{}") } catch (_: Throwable) { return emptyMap() }
        val out = HashMap<String, Long>()
        val it = obj.keys()
        while (it.hasNext()) { val k = it.next(); out[k] = obj.optLong(k, 0L) }
        return out
    }
    fun setAwayReplied(roomHash: String, lastMsgId: Long) {
        val obj = try { JSONObject(prefs.getString("away_replied", "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
        obj.put(roomHash, lastMsgId)
        prefs.edit().putString("away_replied", obj.toString()).apply()
    }
    fun clearAwayReplied(roomHash: String) {
        val obj = try { JSONObject(prefs.getString("away_replied", "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
        obj.remove(roomHash)
        prefs.edit().putString("away_replied", obj.toString()).apply()
    }
    fun clearAllAwayReplied() { prefs.edit().remove("away_replied").apply() }

    // ---- update prompt throttling ----
    fun updatePromptHandled(version: String): Boolean =
        prefs.getString("upd_prompted_ver", "") == version &&
            System.currentTimeMillis() - prefs.getLong("upd_prompted_at", 0L) < 24 * 3600_000L
    fun markUpdatePrompted(version: String) {
        prefs.edit().putString("upd_prompted_ver", version).putLong("upd_prompted_at", System.currentTimeMillis()).apply()
    }

    // ---- file sending settings ----
    fun getFileMaxMb(): Int = prefs.getInt("file_max_mb", 50)
    fun setFileMaxMb(v: Int) { prefs.edit().putInt("file_max_mb", v).apply() }
    fun isFileWifiOnly(): Boolean = prefs.getBoolean("file_wifi_only", false)
    fun setFileWifiOnly(v: Boolean) { prefs.edit().putBoolean("file_wifi_only", v).apply() }

    fun getLastUpdateCheckAt(): Long = prefs.getLong("upd_last_check_at", 0L)
    fun setLastUpdateCheckAt(v: Long) { prefs.edit().putLong("upd_last_check_at", v).apply() }

    // ---- one-notification-per-version + downloadable update state ----
    fun getUpdateNotifiedVersion(): String = prefs.getString("upd_notified_ver", "") ?: ""
    fun setUpdateNotifiedVersion(v: String) { prefs.edit().putString("upd_notified_ver", v).apply() }
    fun getUpdateReadyVersion(): String = prefs.getString("upd_ready_ver", "") ?: ""
    fun setUpdateReadyVersion(v: String) { prefs.edit().putString("upd_ready_ver", v).apply() }
    fun saveUpdateInfo(info: UpdateChecker.UpdateInfo) {
        prefs.edit()
            .putString("upd_info_ver", info.version)
            .putString("upd_info_url", info.downloadUrl)
            .putString("upd_info_sha", info.expectedSha256)
            .putLong("upd_info_size", info.expectedSize)
            .apply()
    }
    fun getSavedUpdateInfo(): UpdateChecker.UpdateInfo? {
        val url = prefs.getString("upd_info_url", "") ?: ""
        if (url.isBlank()) return null
        return UpdateChecker.UpdateInfo(
            version = prefs.getString("upd_info_ver", "") ?: "",
            downloadUrl = url,
            notes = "",
            expectedSize = prefs.getLong("upd_info_size", -1L),
            expectedSha256 = prefs.getString("upd_info_sha", "") ?: ""
        )
    }

    fun isAiVoiceReplies(): Boolean = prefs.getBoolean("ai_voice_replies", false)
    fun setAiVoiceReplies(v: Boolean) { prefs.edit().putBoolean("ai_voice_replies", v).apply() }

    // ---- persistent in-chat AI companion (explicitly enabled per room) ----
    fun isAiCompanionEnabled(roomHash: String): Boolean =
        prefs.getBoolean("ai_companion_enabled_$roomHash", false)

    fun setAiCompanionEnabled(roomHash: String, enabled: Boolean) {
        prefs.edit().putBoolean("ai_companion_enabled_$roomHash", enabled).apply()
    }

    fun getAiCompanionLastHandledId(roomHash: String): Long =
        prefs.getLong("ai_companion_handled_$roomHash", 0L)

    fun setAiCompanionLastHandledId(roomHash: String, messageId: Long) {
        val current = getAiCompanionLastHandledId(roomHash)
        if (messageId > current) {
            prefs.edit().putLong("ai_companion_handled_$roomHash", messageId).apply()
        }
    }

    fun getAiCompanionRoomHashes(): List<String> = prefs.all.keys
        .filter { it.startsWith("ai_companion_enabled_") }
        .map { it.removePrefix("ai_companion_enabled_") }
        .filter { isAiCompanionEnabled(it) }

    fun setDataSaver(value: Boolean) {
        prefs.edit().putBoolean(KEY_DATA_SAVER, value).apply()
        accountSettingChanged()
    }

    fun setSendSoundEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_SEND_SOUND, value).apply()
    }

    /** Status owners whose stories I already watched (grey ring, WhatsApp-style). */
    fun isStatusOwnerSeen(ownerHash: String): Boolean =
        prefs.getStringSet(KEY_SEEN_STATUS_OWNERS, emptySet())?.contains(ownerHash) == true

    fun markStatusOwnerSeen(ownerHash: String) {
        if (ownerHash.isBlank()) return
        val set = HashSet(prefs.getStringSet(KEY_SEEN_STATUS_OWNERS, emptySet()) ?: emptySet())
        set.add(ownerHash)
        prefs.edit().putStringSet(KEY_SEEN_STATUS_OWNERS, set).apply()
    }

    /** Highest status id actually opened for this owner. Newer posts glow again. */
    fun statusSeenThroughId(ownerHash: String): Long =
        prefs.getLong("status_seen_through_$ownerHash", 0L)

    fun markStatusOwnerSeen(ownerHash: String, throughId: Long) {
        if (ownerHash.isBlank() || throughId <= 0L) return
        prefs.edit().putLong("status_seen_through_$ownerHash", maxOf(statusSeenThroughId(ownerHash), throughId)).apply()
        markStatusOwnerSeen(ownerHash)
    }

    /** Encrypted server status payloads only; private app storage keeps the offline feed. */
    fun cacheStatusPostsJson(json: String) {
        if (json.length > 8_000_000) return
        runCatching {
            File(appContext.filesDir, "status_feed_cache.json").writeText(json, Charsets.UTF_8)
        }
    }

    fun getCachedStatusPostsJson(): String? = runCatching {
        File(appContext.filesDir, "status_feed_cache.json").takeIf { it.isFile && it.length() <= 8_000_000L }
            ?.readText(Charsets.UTF_8)
    }.getOrNull()

    @Synchronized
    fun enqueuePendingStatus(entry: JSONObject): Boolean = runCatching {
        val file = File(appContext.filesDir, "status_outbox.json")
        if (file.isFile && file.length() > 8_000_000L) return false
        val arr = if (file.isFile) JSONArray(file.readText()) else JSONArray()
        val salt = entry.optString("keySalt")
        for (i in arr.length() - 1 downTo 0) if (arr.optJSONObject(i)?.optString("keySalt") == salt) arr.remove(i)
        if (arr.length() >= 10) return false
        arr.put(entry)
        file.writeText(arr.toString(), Charsets.UTF_8)
        true
    }.getOrDefault(false)

    fun pendingStatuses(): List<JSONObject> = runCatching {
        val file = File(appContext.filesDir, "status_outbox.json")
        if (!file.isFile || file.length() > 8_000_000L) return emptyList()
        val arr = JSONArray(file.readText())
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }.getOrDefault(emptyList())

    @Synchronized
    fun updatePendingStatus(keySalt: String, submitted: Boolean? = null, remove: Boolean = false) {
        runCatching {
            val file = File(appContext.filesDir, "status_outbox.json")
            if (!file.isFile || file.length() > 8_000_000L) return
            val old = JSONArray(file.readText())
            val next = JSONArray()
            for (i in 0 until old.length()) {
                val item = old.optJSONObject(i) ?: continue
                if (item.optString("keySalt") != keySalt) next.put(item)
                else if (!remove) {
                    if (submitted != null) item.put("submitted", submitted)
                    next.put(item)
                }
            }
            if (next.length() == 0) file.delete() else file.writeText(next.toString(), Charsets.UTF_8)
        }
    }

    fun getAbout(): String = prefs.getString(KEY_ABOUT, "متاح على وصال 💬")?.trim().orEmpty().ifBlank { "متاح على وصال 💬" }

    fun setAbout(about: String) {
        prefs.edit().putString(KEY_ABOUT, about.trim()).apply()
    }

    fun isPhoneRegistered(): Boolean =
        getMyPhoneHash().length == 64 && getMyPhoneE164().startsWith("+")

    fun getMyPhoneE164(): String = prefs.getString(KEY_PHONE_E164, "").orEmpty()

    fun getMyPhoneHash(): String = prefs.getString(KEY_PHONE_HASH, "").orEmpty()

    fun hasRecoveryPin(): Boolean = prefs.getBoolean(KEY_HAS_PIN, false)

    fun setHasRecoveryPin(hasPin: Boolean) {
        prefs.edit().putBoolean(KEY_HAS_PIN, hasPin).apply()
    }

    fun getDefaultCountryDial(): String = prefs.getString(KEY_COUNTRY_DIAL, "20").orEmpty().ifBlank { "20" }

    fun setDefaultCountryDial(dial: String) {
        prefs.edit().putString(KEY_COUNTRY_DIAL, dial).apply()
    }

    fun isCountryCustomized(): Boolean = prefs.getBoolean(KEY_COUNTRY_CUSTOMIZED, false)

    fun setCountryCustomized(customized: Boolean) {
        prefs.edit().putBoolean(KEY_COUNTRY_CUSTOMIZED, customized).apply()
    }

    fun getLastContactsSyncMs(): Long = prefs.getLong(KEY_CONTACTS_SYNC_MS, 0L)

    fun setLastContactsSyncMs(ms: Long) {
        prefs.edit().putLong(KEY_CONTACTS_SYNC_MS, ms).apply()
    }

    fun getLastPhoneInput(): String = prefs.getString(KEY_LAST_PHONE_INPUT, "").orEmpty()

    fun setLastPhoneInput(phone: String) {
        prefs.edit().putString(KEY_LAST_PHONE_INPUT, phone.trim()).apply()
    }

    @Synchronized
    fun saveFriendSuggestions(matches: List<ContactMatch>) {
        val arr = JSONArray()
        for (m in matches) {
            val u = m.user
            arr.put(JSONObject().apply {
                put("phoneHash", u.phoneHash)
                put("phoneDisplay", u.phoneDisplay)
                put("displayName", u.displayName)
                put("about", u.about)
                put("identityPubSpki", u.identityPubSpki)
                put("isOnline", u.isOnline)
                put("lastSeenAtMs", u.lastSeenAtMs)
                put("roomHash", u.roomHash)
                put("isFriend", u.isFriend)
                put("iBlocked", u.iBlocked)
                put("blockedMe", u.blockedMe)
                put("localContactName", m.localContactName)
            })
        }
        prefs.edit().putString(KEY_FRIEND_SUGGESTIONS, arr.toString()).apply()
    }

    // Same idea as the rooms cache: this list is re-read on every home poll,
    // so it is parsed only when the stored JSON actually changed.
    private var suggestionsCacheRaw: String? = null
    private var suggestionsCache: List<ContactMatch> = emptyList()

    fun getFriendSuggestions(): List<ContactMatch> {
        val raw = prefs.getString(KEY_FRIEND_SUGGESTIONS, null) ?: return emptyList()
        val cachedRaw = suggestionsCacheRaw
        if (cachedRaw != null && (raw === cachedRaw || raw == cachedRaw)) {
            suggestionsCacheRaw = raw
            return suggestionsCache
        }
        val parsed = parseFriendSuggestions(raw)
        suggestionsCacheRaw = raw
        suggestionsCache = parsed
        return parsed
    }

    private fun parseFriendSuggestions(raw: String): List<ContactMatch> = try {
            val arr = JSONArray(raw)
            val out = ArrayList<ContactMatch>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    ContactMatch(
                        user = PhoneUser(
                            phoneHash = o.getString("phoneHash"),
                            phoneDisplay = o.optString("phoneDisplay", ""),
                            displayName = o.optString("displayName", ""),
                            about = o.optString("about", ""),
                            identityPubSpki = o.optString("identityPubSpki", ""),
                            isOnline = o.optBoolean("isOnline", false),
                            lastSeenAtMs = o.optLong("lastSeenAtMs", 0L),
                            roomHash = o.optString("roomHash", ""),
                            isFriend = o.optBoolean("isFriend", false),
                            iBlocked = o.optBoolean("iBlocked", false),
                            blockedMe = o.optBoolean("blockedMe", false)
                        ),
                        localContactName = o.optString("localContactName", "")
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }

    @Synchronized
    fun getOrCreateAuthToken(): String {
        val existing = prefs.getString(KEY_AUTH_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val created = CryptoManager.generateAuthToken()
        prefs.edit().putString(KEY_AUTH_TOKEN, created).apply()
        return created
    }

    fun getAuthTokenHash(): String = CryptoManager.deriveAuthTokenHash(getOrCreateAuthToken())

    /**
     * v1.69 (backup): restores the account identity cloned from an encrypted
     * backup — same device id, auth token and ECDH identity pair, so phone
     * DMs keep decrypting on the new device. Callers MUST only apply this
     * when the device is unregistered or registered to the same phone hash.
     */
    @Synchronized
    fun restoreAccountIdentity(
        deviceId: String,
        authToken: String,
        phoneHash: String,
        phoneE164: String,
        hasPin: Boolean,
        identityPrivPkcs8B64: String,
        identityPubSpkiB64: String
    ) {
        val e = prefs.edit()
        if (deviceId.isNotBlank()) e.putString(KEY_DEVICE_ID, deviceId)
        if (authToken.isNotBlank()) e.putString(KEY_AUTH_TOKEN, authToken)
        if (phoneHash.isNotBlank()) e.putString(KEY_PHONE_HASH, phoneHash)
        if (phoneE164.isNotBlank()) e.putString(KEY_PHONE_E164, phoneE164)
        e.putBoolean(KEY_HAS_PIN, hasPin)
        e.apply()
        if (identityPrivPkcs8B64.isNotBlank() && identityPubSpkiB64.isNotBlank()) {
            setIdentityEcdhPair(
                CryptoManager.EncodedEcdhPair(identityPrivPkcs8B64, identityPubSpkiB64)
            )
        }
    }

    @Synchronized
    fun getOrCreateIdentityEcdhPair(): CryptoManager.EncodedEcdhPair {
        val priv = prefs.getString(KEY_ID_PRIV, null)
        val pub = prefs.getString(KEY_ID_PUB, null)
        if (!priv.isNullOrBlank() && !pub.isNullOrBlank()) {
            return CryptoManager.EncodedEcdhPair(priv, pub)
        }
        val created = CryptoManager.generateEcdhKeyPair()
        setIdentityEcdhPair(created)
        return created
    }

    @Synchronized
    fun setIdentityEcdhPair(pair: CryptoManager.EncodedEcdhPair) {
        prefs.edit()
            .putString(KEY_ID_PRIV, pair.privatePkcs8B64)
            .putString(KEY_ID_PUB, pair.publicSpkiB64)
            .apply()
    }

    @Synchronized
    fun savePhoneAccount(
        phoneE164: String,
        phoneHash: String,
        accountId: String,
        displayName: String,
        about: String,
        hasPin: Boolean,
        countryDial: String
    ) {
        prefs.edit()
            .putString(KEY_PHONE_E164, phoneE164)
            .putString(KEY_PHONE_HASH, phoneHash)
            .putString(KEY_DEVICE_ID, accountId)
            .putString(KEY_DISPLAY_NAME, displayName.trim())
            .putString(KEY_ABOUT, about.trim().ifBlank { "متاح على وصال 💬" })
            .putBoolean(KEY_HAS_PIN, hasPin)
            .putString(KEY_COUNTRY_DIAL, countryDial.ifBlank { "20" })
            .apply()
    }

    @Synchronized
    fun logoutPhoneAccount() {
        // Keep the local avatar available if this same account signs in again,
        // but never let a different account inherit it.
        if (hasProfilePhoto()) setProfilePhotoOwner(getMyPhoneHash())
        val nonDmRooms = getRooms().filterNot { it.isPhoneDm() }
        getRooms().filter { it.isPhoneDm() }.forEach { r ->
            File(cacheDir, "${r.roomHash}.json").delete()
            prefs.edit().remove("draft_${r.roomHash}").remove("rev_${r.roomHash}").apply()
        }
        saveRooms(nonDmRooms)
        prefs.edit()
            .remove(KEY_PHONE_E164)
            .remove(KEY_PHONE_HASH)
            .remove(KEY_HAS_PIN)
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_ID_PRIV)
            .remove(KEY_ID_PUB)
            .putString(KEY_DEVICE_ID, "and_" + UUID.randomUUID().toString().replace("-", ""))
            .apply()
    }

    @Synchronized
    fun saveContactNames(map: Map<String, String>) {
        if (map.isEmpty()) return
        val existing = getContactNamesMap().toMutableMap()
        existing.putAll(map)
        val obj = JSONObject()
        for ((k, v) in existing) obj.put(k, v)
        prefs.edit().putString(KEY_CONTACT_NAMES, obj.toString()).apply()
    }

    @Synchronized
    fun getContactNamesMap(): Map<String, String> {
        val raw = prefs.getString(KEY_CONTACT_NAMES, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val out = HashMap<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = obj.optString(k, "")
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun getContactName(phoneHash: String): String =
        getContactNamesMap()[phoneHash].orEmpty()

    fun isDarkMode(): Boolean = prefs.getBoolean(KEY_DARK_MODE, true)

    fun setDarkMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_MODE, enabled).apply()
        accountSettingChanged()
    }

    // --- Privacy controls ---
    fun isHideLastSeen(): Boolean = prefs.getBoolean(KEY_HIDE_LAST_SEEN, false)

    fun setHideLastSeen(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_LAST_SEEN, enabled).apply()
    }

    // --- How eager the phone is about checking by itself ---
    /**
     * The sync speed the user picked. "FAST" is the default: the whole
     * point of the setting is that the messages must not wait for the
     * ordinary sync.
     */
    fun getSyncSpeed(): DeliveryPolicy.Speed {
        val raw = prefs.getString(KEY_SYNC_SPEED, null).orEmpty()
        return try {
            if (raw.isBlank()) DeliveryPolicy.Speed.FAST
            else DeliveryPolicy.Speed.valueOf(raw)
        } catch (_: Throwable) {
            DeliveryPolicy.Speed.FAST
        }
    }

    fun setSyncSpeed(speed: DeliveryPolicy.Speed) {
        prefs.edit().putString(KEY_SYNC_SPEED, speed.name).apply()
        accountSettingChanged()
    }

    // --- The preferences that live in the account ---
    /** True while the settings of the account are being applied. */
    @Volatile
    private var applyingAccountSettings: Boolean = false

    /**
     * Called when a preference that belongs to the account changes, so
     * the account can be updated. The PIN of the app lock and the key
     * of the chat lock never come through here: they stay on the
     * device.
     */
    private fun accountSettingChanged() {
        // While the account's own settings are being applied, the
        // change must NOT be pushed back: a pull that pushes again is
        // a ping-pong, and it is the reason the app used to write to
        // the server right after it read from it.
        if (applyingAccountSettings) return
        onAccountSettingChanged?.invoke()
    }

    /**
     * Runs [block] without the account being notified of a change.
     *
     * It is what a pull uses: the values come FROM the account, so
     * sending them back would be a waste.
     */
    @Synchronized
    fun <T> withoutAccountPush(block: () -> T): T {
        applyingAccountSettings = true
        try {
            return block()
        } finally {
            applyingAccountSettings = false
        }
    }

    // --- The colour of the status bubbles ---
    /** The colour the user picked for the clouds that rise from the photo. */
    fun getStatusBubbleColor(): Int =
        prefs.getInt(KEY_STATUS_BUBBLE_COLOR, StatusBubbleView.DEFAULT_COLOR)

    fun setStatusBubbleColor(color: Int) {
        prefs.edit().putInt(KEY_STATUS_BUBBLE_COLOR, color).apply()
        accountSettingChanged()
    }

    /**
     * The colour of the clouds of ONE person. Your own clouds use the
     * colour you picked for yourself; the clouds of a friend keep the
     * colour you chose for that friend, so every person can have their
     * own clouds.
     */
    fun getStatusBubbleColor(ownerHash: String): Int {
        if (ownerHash.isBlank()) return getStatusBubbleColor()
        val key = KEY_STATUS_BUBBLE_COLOR + "_" + ownerHash
        return prefs.getInt(key, getStatusBubbleColor())
    }

    fun setStatusBubbleColor(ownerHash: String, color: Int) {
        if (ownerHash.isBlank()) {
            setStatusBubbleColor(color)
            return
        }
        prefs.edit().putInt(KEY_STATUS_BUBBLE_COLOR + "_" + ownerHash, color).apply()
    }

    // --- The colours of the status ring ---
    /**
     * The colours that turn around the ring of a status that was not
     * watched yet.
     *
     * They are the user's: picked once, remembered on the device and
     * used everywhere the ring appears. The list is stored as plain
     * hex numbers joined by commas, so it survives an app update and
     * a backup of the preferences.
     */
    fun getStatusRingPalette(): IntArray {
        val raw = prefs.getString(KEY_STATUS_RING_PALETTE, "").orEmpty()
        if (raw.isBlank()) return StatusRingDrawable.DEFAULT_PALETTE.copyOf()
        val colors = raw.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it != 0 }
        if (colors.isEmpty()) return StatusRingDrawable.DEFAULT_PALETTE.copyOf()
        return colors.toIntArray()
    }

    fun setStatusRingPalette(colors: IntArray) {
        if (colors.isEmpty()) {
            prefs.edit().remove(KEY_STATUS_RING_PALETTE).apply()
            accountSettingChanged()
            return
        }
        prefs.edit().putString(KEY_STATUS_RING_PALETTE, colors.joinToString(",")).apply()
        accountSettingChanged()
    }

    fun isHideTyping(): Boolean = prefs.getBoolean(KEY_HIDE_TYPING, false)

    fun setHideTyping(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_TYPING, enabled).apply()
        accountSettingChanged()
    }

    /**
     * Blocks screenshots and screen recording inside the conversations.
     *
     * Android's FLAG_SECURE does three things at once: the screenshot
     * button does nothing, a screen recording shows a black window, and
     * the recent-apps thumbnail shows nothing either. The last one is
     * what stops an on-device AI assistant (Siri, Gemini, a screen
     * reader overlay) from reading the conversation off the display.
     *
     * On by default: this app's whole promise is that the message is
     * readable by the two devices only.
     */
    fun isScreenCaptureBlocked(): Boolean = prefs.getBoolean(KEY_BLOCK_SCREEN_CAPTURE, true)

    fun setScreenCaptureBlocked(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BLOCK_SCREEN_CAPTURE, enabled).apply()
    }

    // --- App lock (local PIN, hashed; never leaves the device) ---
    fun isAppLockEnabled(): Boolean = prefs.getString(KEY_APP_LOCK_PIN_HASH, null).orEmpty().isNotBlank()

    fun setAppLockPin(pin: String) {
        val record = AppLockCredential.createRecord(pin)
        prefs.edit().putString(KEY_APP_LOCK_PIN_HASH, record).apply()
    }

    fun verifyAppLockPin(pin: String): Boolean {
        val stored = prefs.getString(KEY_APP_LOCK_PIN_HASH, null).orEmpty()
        if (stored.isBlank()) return false
        if (stored.startsWith("v2:")) return AppLockCredential.verify(pin, stored)
        // Backward compatibility for existing installs; newly set credentials
        // always use a salted, deliberately expensive PBKDF2 verifier.
        return stored == CryptoManager.sha256Hex("wesal:applock:v1:$pin")
    }

    fun clearAppLock() {
        prefs.edit().remove(KEY_APP_LOCK_PIN_HASH).apply()
    }

    // --- Runtime-permission bookkeeping (grant-all hub) ---
    fun wasPermissionAsked(permission: String): Boolean =
        prefs.getBoolean("perm_asked_" + permission, false)

    fun markPermissionAsked(permission: String) {
        prefs.edit().putBoolean("perm_asked_" + permission, true).apply()
    }

    // --- Music libraries (local, per user) ---
    /** Music: favorite tracks + recently sent + recent searches. */
    fun getFavoriteTracks(): List<MusicTrack> =
        readTracks("fav_tracks")

    fun setFavoriteTrack(track: MusicTrack, favorite: Boolean) {
        val current = getFavoriteTracks().filter { it.trackId != track.trackId }
        val next = if (favorite) (listOf(track) + current).take(40) else current
        writeTracks("fav_tracks", next)
    }

    fun getRecentTracks(): List<MusicTrack> = readTracks("recent_tracks")

    fun addRecentTrack(track: MusicTrack) {
        val current = getRecentTracks().filter { it.trackId != track.trackId }
        writeTracks("recent_tracks", (listOf(track) + current).take(12))
    }

    private fun readTracks(key: String): List<MusicTrack> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull {
                arr.optJSONObject(it)?.let { o -> MusicTrack.fromJson(o) }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeTracks(key: String, tracks: List<MusicTrack>) {
        val arr = org.json.JSONArray()
        for (item in tracks) arr.put(item.toJson())
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun getRecentMusicSearches(): List<String> {
        val raw = prefs.getString("recent_music_searches", null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun addRecentMusicSearch(term: String) {
        val clean = term.trim()
        if (clean.isBlank()) return
        val current = getRecentMusicSearches().filter { !it.equals(clean, ignoreCase = true) }
        val next = (listOf(clean) + current).take(8)
        val arr = org.json.JSONArray()
        for (item in next) arr.put(item)
        prefs.edit().putString("recent_music_searches", arr.toString()).apply()
    }

    // --- Wesal AI (free by default; optional own API key) ---
    // --- AI buddy name (user-renamable) ---
    fun getAiName(): String = prefs.getString(KEY_AI_NAME, "وصال AI").orEmpty().ifBlank { "وصال AI" }

    /** AI voice style: 0 natural model voice, 1 higher (female-ish), 2 deeper (male-ish). */
    fun getAiVoiceStyle(): Int = prefs.getInt("ai_voice_style", 0).coerceIn(0, 2)
    fun setAiVoiceStyle(v: Int) { prefs.edit().putInt("ai_voice_style", v.coerceIn(0, 2)).apply() }

    /** Facts the AI buddy remembers about the user across sessions. */
    fun getAiMemory(): String = prefs.getString("ai_memory", "").orEmpty()
    fun setAiMemory(v: String) { prefs.edit().putString("ai_memory", v.take(2_000)).apply() }
    fun appendAiMemory(fact: String) {
        val clean = fact.trim().take(300)
        if (clean.isBlank()) return
        val current = getAiMemory()
        if (current.contains(clean)) return
        setAiMemory((current + "\n" + clean).trim().takeLast(2_000))
    }

    fun setAiName(name: String) {
        prefs.edit().putString(KEY_AI_NAME, name.trim().take(24)).apply()
    }

    // --- The accepted friends (the audience of a status) ---
    /**
     * The accepted friends, cached from the last successful call of
     * the server. The status audience is built from this list, so a
     * state goes to FRIENDS and to nobody else — not to a stranger
     * that happens to be in the contacts.
     */
    fun cacheAcceptedFriends(list: List<StatusFriend>) {
        val arr = JSONArray()
        for (f in list) {
            arr.put(JSONObject().apply {
                put("phoneHash", f.phoneHash)
                put("displayName", f.displayName)
                put("identityPubSpki", f.identityPubSpki)
                put("phoneDisplay", f.phoneDisplay)
            })
        }
        prefs.edit().putString(KEY_ACCEPTED_FRIENDS, arr.toString()).apply()
    }

    fun getCachedAcceptedFriends(): List<StatusFriend> = try {
        val raw = prefs.getString(KEY_ACCEPTED_FRIENDS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        val out = ArrayList<StatusFriend>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                StatusFriend(
                    phoneHash = o.optString("phoneHash", ""),
                    displayName = o.optString("displayName", ""),
                    phoneDisplay = o.optString("phoneDisplay", ""),
                    identityPubSpki = o.optString("identityPubSpki", ""),
                    isOnline = false,
                    lastSeenAtMs = 0L,
                    activeStatuses = 0
                )
            )
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }

    // --- The pinned conversations ---
    /**
     * The conversations that are pinned: they stay at the top of the
     * list, whatever happened since. ANY conversation can be pinned —
     * not only the ones with a special message.
     */
    fun getPinnedChats(): Set<String> {
        return try {
            val arr = org.json.JSONArray(prefs.getString(KEY_PINNED_CHATS, "[]"))
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    fun isChatPinned(roomHash: String): Boolean =
        roomHash.isNotBlank() && getPinnedChats().contains(roomHash)

    fun setChatPinned(roomHash: String, pinned: Boolean) {
        if (roomHash.isBlank()) return
        val set = getPinnedChats().toMutableSet()
        if (pinned) set.add(roomHash) else set.remove(roomHash)
        val arr = org.json.JSONArray()
        for (h in set) arr.put(h)
        prefs.edit().putString(KEY_PINNED_CHATS, arr.toString()).apply()
    }

    // --- The people that were removed for good ---
    /**
     * The friends that were removed. They stay out of the friends
     * list, out of the suggestions and out of the chats list — a
     * removed friend does not come back.
     */
    fun getRemovedFriends(): Set<String> {
        return try {
            val arr = org.json.JSONArray(prefs.getString(KEY_REMOVED_FRIENDS, "[]"))
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    fun isRemovedFriend(phoneHash: String): Boolean =
        phoneHash.isNotBlank() && getRemovedFriends().contains(phoneHash)

    fun addRemovedFriend(phoneHash: String) {
        if (phoneHash.isBlank()) return
        val set = getRemovedFriends().toMutableSet()
        set.add(phoneHash)
        val arr = org.json.JSONArray()
        for (h in set) arr.put(h)
        prefs.edit().putString(KEY_REMOVED_FRIENDS, arr.toString()).apply()
    }

    fun removeRemovedFriend(phoneHash: String) {
        val set = getRemovedFriends().toMutableSet()
        if (!set.remove(phoneHash)) return
        val arr = org.json.JSONArray()
        for (h in set) arr.put(h)
        prefs.edit().putString(KEY_REMOVED_FRIENDS, arr.toString()).apply()
    }

    // --- My own names for friends (local override, never sent anywhere) ---
    fun getCustomName(phoneHash: String): String {
        if (phoneHash.isBlank()) return ""
        return try {
            val raw = prefs.getString(KEY_CUSTOM_NAMES, null) ?: return ""
            org.json.JSONObject(raw).optString(phoneHash, "")
        } catch (_: Throwable) { "" }
    }

    fun setCustomName(phoneHash: String, name: String) {
        if (phoneHash.isBlank()) return
        try {
            val root = prefs.getString(KEY_CUSTOM_NAMES, null)?.let { org.json.JSONObject(it) } ?: org.json.JSONObject()
            if (name.isBlank()) root.remove(phoneHash) else root.put(phoneHash, name.trim().take(40))
            prefs.edit().putString(KEY_CUSTOM_NAMES, root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // --- Hidden friends/chats (behind the app-lock PIN) ---
    fun isHiddenContact(phoneHash: String): Boolean =
        phoneHash.isNotBlank() && getHiddenContacts().contains(phoneHash)

    fun getHiddenContacts(): Set<String> {
        return try {
            val arr = org.json.JSONArray(prefs.getString(KEY_HIDDEN_CONTACTS, "[]"))
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    fun setHiddenContact(phoneHash: String, hidden: Boolean) {
        if (phoneHash.isBlank()) return
        val set = getHiddenContacts().toMutableSet()
        if (hidden) set.add(phoneHash) else set.remove(phoneHash)
        val arr = org.json.JSONArray()
        for (h in set) arr.put(h)
        prefs.edit().putString(KEY_HIDDEN_CONTACTS, arr.toString()).apply()
    }

    // --- Per-chat lock (PIN of the app lock) ---
    fun isChatLocked(roomHash: String): Boolean =
        roomHash.isNotBlank() && getLockedChats().contains(roomHash)

    fun getLockedChats(): Set<String> {
        return try {
            val arr = org.json.JSONArray(prefs.getString(KEY_LOCKED_CHATS, "[]"))
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    fun setChatLocked(roomHash: String, locked: Boolean) {
        if (roomHash.isBlank()) return
        val set = getLockedChats().toMutableSet()
        if (locked) set.add(roomHash) else set.remove(roomHash)
        val arr = org.json.JSONArray()
        for (h in set) arr.put(h)
        prefs.edit().putString(KEY_LOCKED_CHATS, arr.toString()).apply()
        if (!locked) unlockedSessionChats.add(roomHash)
    }

    /** Chats unlocked during this app session (in-memory only). */
    val unlockedSessionChats: MutableSet<String> = HashSet()

    // --- The credential of the chat lock (its own, not the app lock) ---
    /**
     * The chat lock has its OWN key: a number code or a pattern. It is
     * not the app lock and it does not share anything with it — the
     * user asked for exactly that.
     *
     * @return "pin" or "pattern".
     */
    fun getChatLockKind(): String = prefs.getString(KEY_CHAT_LOCK_KIND, "") ?: ""

    fun isChatLockCredentialSet(): Boolean = getChatLockKind().isNotBlank()

    private fun chatLockHashOf(value: String): String =
        CryptoManager.sha256Hex("wesal:chatlock:v1:${value.trim()}")

    /** Saves a number code for the chat lock. */
    fun setChatLockPin(pin: String) {
        val clean = pin.trim()
        if (clean.isEmpty()) return
        prefs.edit()
            .putString(KEY_CHAT_LOCK_HASH, chatLockHashOf(clean))
            .putString(KEY_CHAT_LOCK_KIND, "pin")
            .apply()
    }

    /** Saves a pattern for the chat lock ("0-1-4-7"). */
    fun setChatLockPattern(pattern: String) {
        val clean = pattern.trim()
        if (clean.isEmpty()) return
        prefs.edit()
            .putString(KEY_CHAT_LOCK_HASH, chatLockHashOf(clean))
            .putString(KEY_CHAT_LOCK_KIND, "pattern")
            .apply()
    }

    /**
     * Checks a code or a pattern against the chat lock. The kind has to
     * match: a pattern is not a number code.
     */
    fun verifyChatLock(input: String): Boolean {
        val kind = getChatLockKind()
        if (kind.isBlank()) return false
        val clean = input.trim()
        if (clean.isEmpty()) return false
        val stored = prefs.getString(KEY_CHAT_LOCK_HASH, null).orEmpty()
        if (stored.isBlank()) return false
        return stored == chatLockHashOf(clean)
    }

    fun clearChatLockCredential() {
        prefs.edit()
            .remove(KEY_CHAT_LOCK_HASH)
            .remove(KEY_CHAT_LOCK_KIND)
            .apply()
    }

    // --- The privacy of a locked chat ---
    /** What a locked chat shows instead of the message. */
    fun lockedChatPreview(): String = "🔒 محادثة مقفولة"

    /**
     * The preview that may be shown for a room. A locked chat never
     * shows its content — not in the recents, not in the search, not
     * in the notification.
     */
    fun safePreview(roomHash: String, raw: String): String =
        if (isChatLocked(roomHash)) lockedChatPreview() else raw

    // --- Per-chat theme: (wallpaper, bubble preset) ---
    fun getChatTheme(roomHash: String): Pair<String, String> {
        if (roomHash.isBlank()) return "default" to "violet"
        return try {
            val root = org.json.JSONObject(prefs.getString(KEY_CHAT_THEMES, "{}"))
            val o = root.optJSONObject(roomHash) ?: return "default" to "violet"
            o.optString("bg", "default") to o.optString("bubble", "violet")
        } catch (_: Throwable) { "default" to "violet" }
    }

    fun setChatTheme(roomHash: String, bg: String, bubble: String) {
        if (roomHash.isBlank()) return
        try {
            val root = org.json.JSONObject(prefs.getString(KEY_CHAT_THEMES, "{}"))
            root.put(roomHash, org.json.JSONObject().apply { put("bg", bg); put("bubble", bubble) })
            prefs.edit().putString(KEY_CHAT_THEMES, root.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun chatBgFile(roomHash: String): java.io.File = java.io.File(appContext.filesDir, "chat_bg_$roomHash.jpg")

    // --- Starred (favorite) messages per room, by clientMsgId ---
    fun isStarred(roomHash: String, clientMsgId: String): Boolean =
        getStarredIds(roomHash).contains(clientMsgId)

    fun getStarredIds(roomHash: String): Set<String> {
        if (roomHash.isBlank()) return emptySet()
        return try {
            val root = org.json.JSONObject(prefs.getString(KEY_STARRED, "{}"))
            val arr = root.optJSONArray(roomHash) ?: return emptySet()
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    fun setStarred(roomHash: String, clientMsgId: String, starred: Boolean) {
        if (roomHash.isBlank() || clientMsgId.isBlank()) return
        try {
            val set = getStarredIds(roomHash).toMutableSet()
            if (starred) set.add(clientMsgId) else set.remove(clientMsgId)
            val root = org.json.JSONObject(prefs.getString(KEY_STARRED, "{}"))
            val arr = org.json.JSONArray()
            for (id in set) arr.put(id)
            root.put(roomHash, arr)
            prefs.edit().putString(KEY_STARRED, root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // --- Status privacy audience: mode all|only|except + hash set ---
    fun getStatusAudience(): Pair<String, Set<String>> {
        val mode = prefs.getString(KEY_STATUS_AUDIENCE_MODE, "all").orEmpty().ifBlank { "all" }
        val set = try {
            val arr = org.json.JSONArray(prefs.getString(KEY_STATUS_AUDIENCE_SET, "[]"))
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        } catch (_: Throwable) { emptySet() }
        return mode to set
    }

    fun setStatusAudience(mode: String, hashes: Set<String>) {
        val arr = org.json.JSONArray()
        for (h in hashes) arr.put(h)
        prefs.edit().putString(KEY_STATUS_AUDIENCE_MODE, mode).putString(KEY_STATUS_AUDIENCE_SET, arr.toString()).apply()
    }

    // --- My status archive (local history of what I posted) ---
    fun addStatusArchive(kind: String, text: String, createdAtMs: Long) {
        try {
            val arr = org.json.JSONArray(prefs.getString(KEY_STATUS_ARCHIVE, "[]"))
            arr.put(org.json.JSONObject().apply {
                put("kind", kind)
                put("text", text.take(500))
                put("at", createdAtMs)
            })
            while (arr.length() > 60) arr.remove(0)
            prefs.edit().putString(KEY_STATUS_ARCHIVE, arr.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun getStatusArchive(): List<Triple<String, String, Long>> {
        return try {
            val arr = org.json.JSONArray(prefs.getString(KEY_STATUS_ARCHIVE, "[]"))
            (0 until arr.length()).map {
                val o = arr.optJSONObject(it)
                Triple(o?.optString("kind", "text").orEmpty(), o?.optString("text", "").orEmpty(), o?.optLong("at", 0L) ?: 0L)
            }.reversed()
        } catch (_: Throwable) { emptyList() }
    }

    fun clearStatusArchive() {
        prefs.edit().remove(KEY_STATUS_ARCHIVE).apply()
    }

    fun getAiProvider(): String = prefs.getString(KEY_AI_PROVIDER, AiHelper.PROVIDER_POLLINATIONS).orEmpty()
        .ifBlank { AiHelper.PROVIDER_POLLINATIONS }

    fun setAiProvider(provider: String) {
        prefs.edit().putString(KEY_AI_PROVIDER, provider).apply()
    }

    /** Personal AI Horde key (faster image queue). Empty = anonymous. */
    fun getAiHordeKey(): String = prefs.getString(KEY_AI_HORDE_KEY, "").orEmpty()

    fun setAiHordeKey(key: String) {
        prefs.edit().putString(KEY_AI_HORDE_KEY, key.trim()).apply()
    }

    fun getAiApiKey(): String = prefs.getString(KEY_AI_API_KEY, "").orEmpty()

    /**
     * The exact model the user picked for their own key (Gemini / Groq).
     * Falls back to the proven default when nothing was chosen.
     */
    fun getAiModel(provider: String, defaultModel: String): String {
        val key = when (provider) {
            AiHelper.PROVIDER_GEMINI -> KEY_AI_MODEL_GEMINI
            AiHelper.PROVIDER_GROQ -> KEY_AI_MODEL_GROQ
            else -> return defaultModel
        }
        return prefs.getString(key, defaultModel).orEmpty().ifBlank { defaultModel }
    }

    fun setAiModel(provider: String, model: String) {
        if (model.isBlank()) return
        val key = when (provider) {
            AiHelper.PROVIDER_GEMINI -> KEY_AI_MODEL_GEMINI
            AiHelper.PROVIDER_GROQ -> KEY_AI_MODEL_GROQ
            else -> return
        }
        prefs.edit().putString(key, model).apply()
    }

    fun setAiApiKey(key: String) {
        prefs.edit().putString(KEY_AI_API_KEY, key.trim()).apply()
    }

    /** Local AI chat history: list of [role, text] pairs (role = "user" | "ai"). */
    fun getAiHistory(): List<Pair<String, String>> {
        val raw = prefs.getString(KEY_AI_HISTORY, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<Pair<String, String>>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(o.optString("r", "user") to o.optString("t", ""))
            }
            out.filter { it.second.isNotBlank() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveAiHistory(history: List<Pair<String, String>>) {
        val arr = org.json.JSONArray()
        for ((role, text) in history.takeLast(60)) {
            arr.put(org.json.JSONObject().apply {
                put("r", role)
                put("t", text)
            })
        }
        prefs.edit().putString(KEY_AI_HISTORY, arr.toString()).apply()
    }

    // --- Scheduled messages (local, sent when due) ---
    fun getScheduledMessages(): List<ScheduledMessage> {
        val raw = prefs.getString(KEY_SCHEDULED, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<ScheduledMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    ScheduledMessage(
                        roomHash = o.optString("roomHash", ""),
                        clientMsgId = o.optString("clientMsgId", ""),
                        text = o.optString("text", ""),
                        sendAtMs = o.optLong("sendAtMs", 0L)
                    )
                )
            }
            out.filter { it.roomHash.isNotBlank() && it.text.isNotBlank() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveScheduledMessages(list: List<ScheduledMessage>) {
        val arr = org.json.JSONArray()
        for (s in list) {
            arr.put(org.json.JSONObject().apply {
                put("roomHash", s.roomHash)
                put("clientMsgId", s.clientMsgId)
                put("text", s.text)
                put("sendAtMs", s.sendAtMs)
            })
        }
        prefs.edit().putString(KEY_SCHEDULED, arr.toString()).apply()
    }

    fun addScheduledMessage(item: ScheduledMessage) {
        saveScheduledMessages(getScheduledMessages() + item)
    }

    fun removeScheduledMessage(clientMsgId: String) {
        saveScheduledMessages(getScheduledMessages().filter { it.clientMsgId != clientMsgId })
    }

    fun isLiveBgEnabled(): Boolean = prefs.getBoolean(KEY_LIVE_BG, true)

    fun setLiveBgEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_BG, enabled).apply()
        accountSettingChanged()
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

    // Parsed-rooms cache: getRooms() used to re-parse the whole JSON array
    // (and re-sort it) on EVERY call — several times per app start and once
    // per home poll, all on the main thread. Now it parses only when the
    // stored JSON actually changed.
    private var roomsCacheRaw: String? = null
    private var roomsCache: List<SavedRoom> = emptyList()

    @Synchronized
    fun getRooms(): List<SavedRoom> {
        val raw = prefs.getString(KEY_ROOMS, null) ?: return emptyList()
        val cachedRaw = roomsCacheRaw
        if (cachedRaw != null && (raw === cachedRaw || raw == cachedRaw)) {
            roomsCacheRaw = raw
            return roomsCache
        }
        val parsed = parseRooms(raw)
        roomsCacheRaw = raw
        roomsCache = parsed
        return parsed
    }

    private fun parseRooms(raw: String): List<SavedRoom> = try {
            val arr = JSONArray(raw)
            val list = mutableListOf<SavedRoom>()
            for (i in 0 until arr.length()) {
                // v1.69: per-item resilience — ONE corrupt room entry used
                // to make getRooms() return empty, and the next upsertRoom
                // then saved that emptiness over the whole list: total,
                // silent loss of every conversation. Skip bad items only.
                try {
                    list.add(SavedRoom.fromJson(arr.getJSONObject(i)))
                } catch (_: Throwable) {
                }
            }
            list.sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        } catch (_: Throwable) {
            emptyList()
        }

    @Synchronized
    fun getRoom(roomHash: String): SavedRoom? = getRooms().firstOrNull { it.roomHash == roomHash }

    /** Stored rooms JSON exists and is non-empty, yet nothing parses. */
    private fun roomsRawUnparseable(): Boolean {
        val raw = prefs.getString(KEY_ROOMS, null) ?: return false
        if (raw.isBlank()) return false
        return try {
            JSONArray(raw).length() > 0 && getRooms().isEmpty()
        } catch (_: Throwable) {
            true
        }
    }

    @Synchronized
    fun upsertRoom(room: SavedRoom) {
        // v1.69: never let a writer persist an "empty" view over stored
        // data it failed to parse — that turns corruption into deletion.
        if (roomsRawUnparseable()) return
        val list = getRooms().toMutableList()
        val idx = list.indexOfFirst { it.roomHash == room.roomHash }
        if (idx >= 0) {
            // v1.68 CRITICAL FIX: room-rebuild sites (background/DM sync)
            // construct SavedRoom from remote payloads and MUST NOT wipe
            // device-local state. Before this fix every poll un-archived
            // rooms, removed pins and reset disappearing-message timers.
            val prev = list[idx]
            list[idx] = room.copy(
                archived = room.archived || prev.archived,
                pinnedMsgId = if (room.pinnedMsgId != 0L) room.pinnedMsgId else prev.pinnedMsgId,
                pinnedPreview = if (room.pinnedMsgId != 0L) room.pinnedPreview else prev.pinnedPreview,
                disappearingHours = if (room.disappearingHours != 0) room.disappearingHours else prev.disappearingHours,
                // v1.69: trust the incoming ticks only when it carries a
                // genuinely newer last message; otherwise keep the local
                // ones (rebuilds don't model read receipts at all).
                lastMsgMine = if (room.lastMessageId > prev.lastMessageId) room.lastMsgMine else prev.lastMsgMine,
                lastMsgRead = if (room.lastMessageId > prev.lastMessageId) room.lastMsgRead else prev.lastMsgRead
            )
        } else list.add(room)
        saveRooms(list)
    }

    @Synchronized
    fun updateRoom(roomHash: String, transform: (SavedRoom) -> SavedRoom) {
        if (roomsRawUnparseable()) return
        val list = getRooms().toMutableList()
        val idx = list.indexOfFirst { it.roomHash == roomHash }
        if (idx >= 0) {
            list[idx] = transform(list[idx])
            saveRooms(list)
        }
    }

    @Synchronized
    fun deleteRoom(roomHash: String) {
        if (roomsRawUnparseable()) return
        val list = getRooms().filterNot { it.roomHash == roomHash }
        saveRooms(list)
        File(cacheDir, "$roomHash.json").delete()
        prefs.edit().remove("draft_$roomHash").remove("rev_$roomHash").apply()
    }

    // ---- encrypted backup (v1.61): raw snapshots, encrypted by BackupManager
    fun exportRoomsRaw(): String = prefs.getString(KEY_ROOMS, "[]").orEmpty()

    fun importRoomsRaw(raw: String) {
        prefs.edit().putString(KEY_ROOMS, raw).apply()
    }

    fun exportCacheRaw(roomHash: String): String? = try {
        val f = File(cacheDir, "$roomHash.json")
        if (f.isFile) f.readText() else null
    } catch (_: Throwable) {
        null
    }

    fun importCacheRaw(roomHash: String, raw: String) {
        try {
            val tmp = File(cacheDir, "$roomHash.tmp")
            val dst = File(cacheDir, "$roomHash.json")
            tmp.writeText(raw)
            if (!tmp.renameTo(dst)) {
                dst.writeText(raw)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    fun getAiHistoryRaw(): String = prefs.getString(KEY_AI_HISTORY, "").orEmpty()

    fun setAiHistoryRaw(raw: String) {
        if (raw.isBlank()) prefs.edit().remove(KEY_AI_HISTORY).apply()
        else prefs.edit().putString(KEY_AI_HISTORY, raw).apply()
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

    /**
     * The cached media of a room lives in its own folder: one file per
     * message.
     *
     * The cache JSON itself stays small this way. It used to carry the
     * whole picture inside it, so a chat with a few dozen pictures
     * wrote a file of hundreds of megabytes — and every open of that
     * chat had to read the whole thing into memory in one piece,
     * which is exactly what made the chat look like it "reloads from
     * scratch" (and sometimes crash the app).
     */
    private fun mediaDir(roomHash: String): File = File(cacheDir, "media_$roomHash")

    /**
     * The name of the media file of one message.
     *
     * The content is part of the name: an edited picture gets its own
     * file, and the old one is removed with the rest.
     */
    private fun mediaKey(m: ChatMessage): String {
        val raw = m.clientMsgId.ifBlank { "id_${m.id}_${m.createdAtMs}" }
        val base = raw.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(60)
        val tag = "${m.mediaBase64.length}_${Integer.toHexString(m.mediaBase64.hashCode())}"
        return "${base}_$tag"
    }

    /** The cached media of one message, read from its own file. */
    fun cachedMediaBytes(roomHash: String, mediaFile: String): ByteArray? {
        if (mediaFile.isBlank()) return null
        return try {
            val f = File(mediaDir(roomHash), mediaFile)
            if (f.exists() && f.length() > 0L) f.readBytes() else null
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun loadCachedMessages(roomHash: String): List<ChatMessage> {
        val f = File(cacheDir, "$roomHash.json")
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val out = ArrayList<ChatMessage>(arr.length())
            val dir = mediaDir(roomHash)
            // The media of the NEWEST messages is put back into memory;
            // the rest stays on the disk and is read when it is shown.
            // The newest ones are picked first — that is what the user
            // is looking at when the chat opens.
            val eager = HashSet<Int>()
            var budget = CACHE_MEDIA_MEMORY_BYTES
            for (i in arr.length() - 1 downTo 0) {
                try {
                    val o = arr.getJSONObject(i)
                    val name = o.optString("mediaFile", "")
                    if (name.isBlank()) continue
                    val mf = File(dir, name)
                    if (!mf.exists() || mf.length() <= 0L) continue
                    val size = mf.length().toInt()
                    if (size <= budget) {
                        budget -= size
                        eager.add(i)
                    }
                } catch (_: Throwable) {
                }
            }
            for (i in 0 until arr.length()) {
                // v1.69: skip a single corrupt cached message instead of
                // dropping the room's whole cached history.
                try {
                    val o = arr.getJSONObject(i)
                    val msg = ChatMessage.fromCacheJson(o)
                    val name = o.optString("mediaFile", "")
                    if (name.isBlank()) {
                        out.add(msg)
                        continue
                    }
                    val mf = File(dir, name)
                    if (!mf.exists() || mf.length() <= 0L) {
                        out.add(msg.copy(mediaFile = ""))
                        continue
                    }
                    if (eager.contains(i)) {
                        out.add(
                            msg.copy(
                                mediaBase64 = android.util.Base64.encodeToString(
                                    mf.readBytes(),
                                    android.util.Base64.NO_WRAP
                                ),
                                mediaFile = name
                            )
                        )
                    } else {
                        out.add(msg.copy(mediaFile = name))
                    }
                } catch (_: Throwable) {
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun saveCachedMessages(roomHash: String, messages: List<ChatMessage>) {
        try {
            // Keep latest 300 messages cached to keep app storage crisp and fast
            val slice = if (messages.size > 300) messages.takeLast(300) else messages
            val dir = mediaDir(roomHash)
            val used = HashSet<String>()
            val arr = JSONArray()
            for (m in slice) {
                val obj = m.toCacheJson()
                if (m.mediaBase64.isNotEmpty()) {
                    val key = mediaKey(m)
                    val saved = try {
                        dir.mkdirs()
                        val mf = File(dir, key)
                        if (!mf.exists() || mf.length() == 0L) {
                            // Write-then-rename: a process kill in the
                            // middle can never leave a truncated
                            // picture behind.
                            val tmp = File(dir, key + ".part")
                            tmp.writeBytes(CryptoManager.decodeBase64(m.mediaBase64))
                            if (!tmp.renameTo(mf)) {
                                tmp.copyTo(mf, overwrite = true)
                                tmp.delete()
                            }
                        }
                        mf.length() > 0L
                    } catch (_: Throwable) {
                        false
                    }
                    if (saved) {
                        used.add(key)
                        obj.put("mediaFile", key)
                        // The bytes are in their own file now.
                        obj.put("mediaBase64", "")
                    } else if (m.mediaFile.isNotBlank()) {
                        // The file could not be written: the old one
                        // stays, and the bytes stay in the JSON too.
                        used.add(m.mediaFile)
                    }
                } else if (m.mediaFile.isNotBlank()) {
                    // The picture is on the disk only (it was too big to
                    // keep in memory): its file must survive.
                    used.add(m.mediaFile)
                }
                arr.put(obj)
            }
            // The media of messages that are not in the list any more is
            // removed: the folder must not grow without an end.
            try {
                dir.listFiles()?.forEach { f ->
                    if (!used.contains(f.name)) f.delete()
                }
            } catch (_: Throwable) {
            }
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
        try {
            mediaDir(roomHash).deleteRecursively()
        } catch (_: Throwable) {
        }
        setLastRev(roomHash, 0L)
    }

    companion object {
        /**
         * Set by the app: it is called when a preference of the
         * account changes, so the change is saved in the account and
         * follows the user to the other phone.
         */
        @Volatile
        @JvmStatic
        var onAccountSettingChanged: (() -> Unit)? = null

        /**
         * How many bytes of cached media are put back into memory when
         * a chat is opened. The rest stays on the disk and is read when
         * the picture is really shown — a chat with a long history of
         * pictures must not cost hundreds of megabytes of RAM.
         */
        private const val CACHE_MEDIA_MEMORY_BYTES = 16 * 1024 * 1024

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_ABOUT = "about_bio"
        private const val KEY_PHONE_E164 = "phone_e164"
        private const val KEY_PHONE_HASH = "phone_hash"
        private const val KEY_HAS_PIN = "has_recovery_pin"
        private const val KEY_COUNTRY_DIAL = "default_country_dial"
        private const val KEY_COUNTRY_CUSTOMIZED = "country_customized"
        private const val KEY_CONTACTS_SYNC_MS = "contacts_sync_ms"
        private const val KEY_LAST_PHONE_INPUT = "last_phone_input"
        private const val KEY_FRIEND_SUGGESTIONS = "friend_suggestions_cache"
        private const val KEY_ACCEPTED_FRIENDS = "accepted_friends_cache"
        private const val KEY_REMOVED_FRIENDS = "removed_friends_cache"
        private const val KEY_PINNED_CHATS = "pinned_chats_cache"
        private const val KEY_AUTH_TOKEN = "account_auth_token"
        private const val KEY_ID_PRIV = "identity_ecdh_priv"
        private const val KEY_ID_PUB = "identity_ecdh_pub"
        private const val KEY_CONTACT_NAMES = "contact_names_cache"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_LIVE_BG = "live_bg"
        private const val KEY_HIDE_LAST_SEEN = "privacy_hide_last_seen"
        private const val KEY_HIDE_TYPING = "privacy_hide_typing"
        private const val KEY_SYNC_SPEED = "delivery_sync_speed"
        private const val KEY_STATUS_BUBBLE_COLOR = "status_bubble_color"
        private const val KEY_STATUS_RING_PALETTE = "status_ring_palette_v1"
        private const val KEY_BLOCK_SCREEN_CAPTURE = "privacy_block_screen_capture"
        private const val KEY_APP_LOCK_PIN_HASH = "app_lock_pin_hash"
        private const val KEY_SCHEDULED = "scheduled_messages_v1"
        private const val KEY_AI_PROVIDER = "ai_provider"
        private const val KEY_AI_API_KEY = "ai_api_key"
        private const val KEY_AI_MODEL_GEMINI = "ai_model_gemini"
        private const val KEY_AI_MODEL_GROQ = "ai_model_groq"
        private const val KEY_AI_HORDE_KEY = "ai_horde_key"
        private const val KEY_GHOST_MODE = "ghost_mode"
        private const val KEY_DAY_CYCLE = "paper_day_cycle"
        private const val KEY_AI_HISTORY = "ai_chat_history"
        private const val KEY_PROFILE_PHOTO_VER = "profile_photo_ver"
        private const val KEY_PROFILE_PHOTO_OWNER = "profile_photo_owner_hash"
        private const val KEY_VOICE_SPEED = "voice_speed_idx"
        private const val KEY_ACCOUNT_PRIVATE = "account_private"
        private const val KEY_ACCENT = "accent_key"
        private const val KEY_SEND_SOUND = "send_sound_enabled"
        private const val KEY_THREAD_BADGES = "thread_badges_enabled"
        private const val KEY_REDUCED_MOTION = "reduced_motion"
        private const val KEY_LAST_START_MS = "last_start_ms"
        private const val KEY_NOTIFY_TOKENS = "notify_tokens"
        private const val KEY_NOTIFY_TOKEN_DEVICE = "notify_token_device"
        private const val KEY_ACCOUNT_NOTIFY_TOKEN = "account_notify_token"
        private const val KEY_ACCOUNT_TOKEN_DEVICE = "account_notify_token_device"
        private const val KEY_INSTALL_ID = "install_id"
        private const val KEY_PUSH_TOKEN = "push_token"
        private const val KEY_PRESS_HAPTICS = "press_haptics"
        private const val KEY_GROUP_PULSE_MODE = "group_pulse_mode"
        private const val KEY_MOOD_ENABLED = "mood_enabled"
        private const val KEY_DATA_SAVER = "data_saver"
        private const val KEY_SEEN_STATUS_OWNERS = "seen_status_owners"
        private const val KEY_AVATARS = "public_avatars_v1"
        private const val KEY_AI_NAME = "ai_buddy_name"
        private const val KEY_CUSTOM_NAMES = "custom_friend_names_v1"
        private const val KEY_HIDDEN_CONTACTS = "hidden_contacts_v1"
        private const val KEY_LOCKED_CHATS = "locked_chats_v1"
        private const val KEY_CHAT_LOCK_HASH = "chat_lock_hash"
        private const val KEY_CHAT_LOCK_KIND = "chat_lock_kind"
        private const val KEY_CHAT_THEMES = "chat_themes_v1"
        private const val KEY_STARRED = "starred_messages_v1"
        private const val KEY_STATUS_AUDIENCE_MODE = "status_audience_mode"
        private const val KEY_STATUS_AUDIENCE_SET = "status_audience_set"
        private const val KEY_STATUS_ARCHIVE = "status_archive_v1"
        private const val KEY_AUTO_OPEN = "auto_open_chat"
        private const val KEY_PENDING_PRIV = "pending_ecdh_priv"
        private const val KEY_PENDING_PUB = "pending_ecdh_pub"
        private const val KEY_ROOMS = "saved_rooms_v1"
        private const val KEY_DIGEST_ENABLED = "daily_digest_enabled"
        private const val KEY_DIGEST_HOUR = "daily_digest_hour"
        private const val KEY_DIGEST_LAST_DAY = "daily_digest_last_day"
        private const val KEY_DIGEST_LAST_JSON = "daily_digest_last_json"
        private const val KEY_DIGEST_PERIOD_PREFIX = "daily_digest_period_"
        private const val KEY_DIGEST_WEEKDAY = "daily_digest_weekday"
        private const val KEY_DIGEST_WEEKLY_ENABLED = "weekly_digest_enabled"

        fun avatarColorFor(seed: String): Int {
            val palette = intArrayOf(
                0xFF7C3AED.toInt(),
                0xFF6366F1.toInt(),
                0xFFA855F7.toInt(),
                0xFFD946EF.toInt(),
                0xFF8B5CF6.toInt(),
                0xFF6D28D9.toInt(),
                0xFF9333EA.toInt(),
                0xFF5B5BD6.toInt()
            )
            val idx = (seed.hashCode() and 0x7FFFFFFF) % palette.size
            return palette[idx]
        }
    }
}
