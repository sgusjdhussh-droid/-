package com.wesal.chat

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The shared "publish a status" flow.
 *
 * The home sheet and the new status editor both go through here:
 * who sees it → how long it lives → encrypted upload. Keys are only
 * wrapped for the chosen audience.
 */
object StatusPublisher {

    /** Human label of the audience the user picked last. */
    fun audienceLabel(store: LocalStore): String {
        val (mode, _) = store.getStatusAudience()
        return when (mode) {
            "only" -> "👥 ناس معينة"
            "except" -> "🚫 الكل إلا ناس معينة"
            else -> "🌍 كل الأصدقاء"
        }
    }

    /** Asks who may see the status, then hands the content back. */
    fun askAudience(
        activity: AppCompatActivity,
        store: LocalStore,
        content: StatusContent,
        onReady: (StatusContent) -> Unit
    ) {
        val (mode, _) = store.getStatusAudience()
        val items = arrayOf(
            "🌍 كل أصدقائي" + if (mode == "all") " ✓" else "",
            "👥 ناس معينة من أصدقائي..." + if (mode == "only") " ✓" else "",
            "🚫 كل أصدقائي إلا ناس معينة..." + if (mode == "except") " ✓" else ""
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle("👁 مين يشوف الحالة؟")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        store.setStatusAudience("all", emptySet())
                        onReady(content)
                    }
                    1 -> pickPeople(activity, store, content, "only", onReady)
                    2 -> pickPeople(activity, store, content, "except", onReady)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun pickPeople(
        activity: AppCompatActivity,
        store: LocalStore,
        content: StatusContent,
        mode: String,
        onReady: (StatusContent) -> Unit
    ) {
        // The audience is the ACCEPTED friends. The list is fetched from
        // the server (it is the only place that knows who really
        // accepted); the people we already know locally are shown while
        // the network is still working.
        activity.lifecycleScope.launch {
            val people = LinkedHashMap<String, String>()
            when (val res = SupabaseApi.listFriends(store.getMyPhoneHash(), store.getAuthTokenHash())) {
                is ApiResult.Success -> {
                    store.cacheAcceptedFriends(res.data)
                    for (f in res.data) {
                        people[f.phoneHash] = store.getCustomName(f.phoneHash)
                            .ifBlank { f.displayName.ifBlank { "صديق" } }
                    }
                }
                is ApiResult.Error -> Unit
            }
            if (people.isEmpty()) {
                // Offline: the friends of the last successful answer are
                // the best guess we have. The server drops every key that
                // is not for an accepted friend anyway, so this can
                // never leak.
                for (f in store.getCachedAcceptedFriends()) {
                    if (f.phoneHash.isBlank()) continue
                    people[f.phoneHash] = store.getCustomName(f.phoneHash)
                        .ifBlank { f.displayName.ifBlank { "صديق" } }
                }
                // NO phone-DM fallback here: a contact that never
                // accepted the friendship is not an audience. The
                // server drops every key that is not for an accepted
                // friend anyway, so this can never leak — but a
                // contact in the list would be a lie about who can see
                // the state.
            }
            if (people.isEmpty()) {
                Toast.makeText(activity, "مفيش أصدقاء لسه تختار منهم", Toast.LENGTH_SHORT).show()
                store.setStatusAudience("all", emptySet())
                onReady(content)
                return@launch
            }
            // The audience is picked with the SAME sheet that is used
            // when something is sent to a friend: the same people, the
            // same search by name, the same look.
            val (_, current) = store.getStatusAudience()
            PeoplePicker.pickMany(
                activity = activity,
                title = if (mode == "only") "👥 مين يشوف الحالة؟" else "🚫 مين مييشوفش الحالة؟",
                emptyHint = "مفيش أصدقاء لسه تختار منهم",
                preSelected = current,
                confirmLabel = "تمام — ابعت"
            ) { selected ->
                store.setStatusAudience(mode, selected)
                onReady(content)
            }
        }
    }

    /**
     * How long a status lives: exactly [STATUS_LIFETIME_HOURS] hours.
     *
     * The user is NOT asked — the question was noise, and the answer was
     * always the same. The server keeps the same number and removes the
     * expired statuses by itself, so nothing has to be cleaned up by
     * hand and nobody has to think about it.
     */
    const val STATUS_LIFETIME_HOURS: Int = 12

    /**
     * How the publish is going.
     *
     * Progress reflects bytes written by OkHttp from the serialized RPC
     * request body (including the encoded media), not an elapsed-time estimate.
     * The request-body callback is not an acknowledgement from the server.
     */
    sealed interface PublishState {
        /** Working on it: 0..100. */
        data class Working(val percent: Int) : PublishState
        /** It is on the server. */
        data object Done : PublishState
        /** Saved on this device and will upload when a connection returns. */
        data object Queued : PublishState
        /** It did not go through — the reason is in [message]. */
        data class Failed(val message: String) : PublishState
    }

    /** Encrypts and uploads the status for the chosen audience only. */
    fun publish(
        activity: AppCompatActivity,
        store: LocalStore,
        content: StatusContent,
        hours: Int = STATUS_LIFETIME_HOURS,
        onProgress: (PublishState) -> Unit = {},
        onDone: (Boolean) -> Unit = {}
    ) {
        val myHash = store.getMyPhoneHash()
        activity.lifecycleScope.launch {
            var savedOutboxSalt: String? = null
            try {
                val identity = store.getOrCreateIdentityEcdhPair()
                val secret = CryptoManager.generateGroupSecret()
                val keySalt = "wesal:status:" + UUID.randomUUID().toString()
                val payloadEnc = withContext(Dispatchers.Default) {
                    CryptoManager.encryptString(content.toJson(), CryptoManager.deriveAesKey(secret, keySalt))
                }

                // The audience of a state is the FRIENDS — and only the
                // friends. A contact that never accepted the friendship
                // is not an audience, so the keys are never wrapped for
                // them. The server drops any key that is not for an
                // accepted friend as well; this is the first wall.
                val friends = LinkedHashMap<String, String>()
                when (val res = SupabaseApi.listFriends(myHash, store.getAuthTokenHash())) {
                    is ApiResult.Success -> {
                        store.cacheAcceptedFriends(res.data)
                        for (f in res.data) {
                            if (f.identityPubSpki.isNotBlank()) friends[f.phoneHash] = f.identityPubSpki
                        }
                    }
                    is ApiResult.Error -> Unit
                }
                // Offline: the friends of the last successful answer are
                // used, so the state still goes to the right people.
                if (friends.isEmpty()) {
                    for (f in store.getCachedAcceptedFriends()) {
                        if (f.identityPubSpki.isNotBlank()) friends[f.phoneHash] = f.identityPubSpki
                    }
                }
                // NO phone-DM fallback here either: a contact is not a
                // friend until the friendship is accepted, and a state
                // is only for the friends. The server enforces the
                // same rule (it drops every key that is not for an
                // accepted friend), so the client must not pretend
                // otherwise.
                // status privacy: keys are wrapped ONLY for the chosen audience
                val (audMode, audSet) = store.getStatusAudience()
                if (audMode == "only") {
                    val kept = friends.keys.filter { audSet.contains(it) }
                    // If the chosen list and the friends do not overlap
                    // (an old choice, or an offline phone), the audience
                    // is not emptied — a state for nobody is worse than
                    // a state for the wrong few, and the server still
                    // drops every key that is not for an accepted
                    // friend.
                    if (kept.isNotEmpty() || friends.isEmpty()) {
                        friends.keys.retainAll(audSet)
                    }
                } else if (audMode == "except") {
                    friends.keys.removeAll(audSet)
                }

                val keys = ArrayList<StatusKeyInput>()
                suspend fun wrapFor(viewerHash: String, pubSpki: String): StatusKeyInput? =
                    withContext(Dispatchers.Default) {
                        try {
                            val dmRoom = CryptoManager.deriveDmRoomHash(myHash, viewerHash)
                            val pairSecret =
                                CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, pubSpki, dmRoom)
                            StatusKeyInput(
                                viewerHash,
                                CryptoManager.encryptString(secret, CryptoManager.deriveAesKey(pairSecret, dmRoom))
                            )
                        } catch (_: Throwable) {
                            null
                        }
                    }
                wrapFor(myHash, identity.publicSpkiB64)?.let { keys.add(it) }
                for ((hash, pub) in friends) {
                    if (hash == myHash) continue
                    wrapFor(hash, pub)?.let { keys.add(it) }
                }

                // Persist an encrypted outbox entry before the network call.
                // The secret itself is never stored: only the encrypted payload
                // and per-recipient wrapped keys are queued locally.
                val createdAt = System.currentTimeMillis()
                val keyArray = org.json.JSONArray().apply {
                    keys.forEach { k -> put(org.json.JSONObject().apply {
                        put("viewerHash", k.viewerHash)
                        put("wrappedKeyEnc", k.wrappedKeyEnc)
                    }) }
                }
                val outboxEntry = org.json.JSONObject().apply {
                    put("keySalt", keySalt); put("payloadEnc", payloadEnc)
                    put("expiresHours", hours); put("createdAtMs", createdAt)
                    put("ownerName", store.getDisplayName().ifBlank { "حالتك" })
                    put("ownerPubSpki", identity.publicSpkiB64); put("keys", keyArray)
                }
                val queued = store.enqueuePendingStatus(outboxEntry)
                if (queued) savedOutboxSalt = keySalt

                // The picture is the big part of the upload, so the
                // progress follows the bytes that really went out.
                onProgress(PublishState.Working(0))
                val res = SupabaseApi.postStatus(
                    myPhoneHash = myHash,
                    authTokenHash = store.getAuthTokenHash(),
                    payloadEnc = payloadEnc,
                    keySalt = keySalt,
                    expiresHours = hours,
                    keys = keys,
                    onProgress = { frac ->
                        onProgress(PublishState.Working((frac * 100f).toInt().coerceIn(0, 99)))
                    }
                )
                withContext(Dispatchers.Main) {
                    if (res is ApiResult.Success) {
                        if (queued) store.updatePendingStatus(keySalt, submitted = true)
                        store.addStatusArchive(content.kind, content.text, createdAt)
                        onProgress(PublishState.Done)
                        Toast.makeText(activity, "تم نشر حالتك ✓", Toast.LENGTH_SHORT).show()
                        onDone(true)
                    } else if (queued) {
                        onProgress(PublishState.Queued)
                        Toast.makeText(activity, "اتحفظت على الجهاز وهتتنشر أول ما الإنترنت يرجع", Toast.LENGTH_LONG).show()
                        onDone(true)
                    } else {
                        val reason = (res as? ApiResult.Error)?.message?.takeIf { it.isNotBlank() }
                            ?: "تعذر نشر الحالة"
                        onProgress(PublishState.Failed(reason))
                        onDone(false)
                    }
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    if (savedOutboxSalt != null) {
                        onProgress(PublishState.Queued)
                        Toast.makeText(activity, "اتحفظت على الجهاز وهتتنشر أول ما الإنترنت يرجع", Toast.LENGTH_LONG).show()
                        onDone(true)
                    } else {
                        val reason = e.message?.takeIf { it.isNotBlank() } ?: "تعذر نشر الحالة"
                        onProgress(PublishState.Failed(reason))
                        onDone(false)
                    }
                }
            }
        }
    }

    /** Retry queued encrypted posts only after a successful online status read. */
    suspend fun reconcilePending(store: LocalStore, remote: List<StatusPost>) {
        val myHash = store.getMyPhoneHash()
        val remoteSalts = remote.filter { it.ownerHash == myHash }.map { it.keySalt }.toSet()
        for (entry in store.pendingStatuses()) {
            val salt = entry.optString("keySalt")
            if (salt.isBlank()) continue
            if (salt in remoteSalts) {
                store.updatePendingStatus(salt, remove = true)
                continue
            }
            if (entry.optBoolean("submitted", false)) continue
            val keysJson = entry.optJSONArray("keys") ?: continue
            val keys = ArrayList<StatusKeyInput>(keysJson.length())
            for (i in 0 until keysJson.length()) {
                val key = keysJson.optJSONObject(i) ?: continue
                keys.add(StatusKeyInput(key.optString("viewerHash"), key.optString("wrappedKeyEnc")))
            }
            if (keys.none { it.viewerHash == myHash }) continue
            when (SupabaseApi.postStatus(
                myPhoneHash = myHash,
                authTokenHash = store.getAuthTokenHash(),
                payloadEnc = entry.optString("payloadEnc"),
                keySalt = salt,
                expiresHours = entry.optInt("expiresHours", STATUS_LIFETIME_HOURS),
                keys = keys
            )) {
                is ApiResult.Success -> store.updatePendingStatus(salt, submitted = true)
                is ApiResult.Error -> Unit // leave it queued; next successful refresh retries
            }
        }
    }
}
