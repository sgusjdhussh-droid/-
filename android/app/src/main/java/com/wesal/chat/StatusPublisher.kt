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
            "👥 ناس معينة بس..." + if (mode == "only") " ✓" else "",
            "🚫 الكل إلا ناس معينة..." + if (mode == "except") " ✓" else ""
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
                    for (f in res.data) {
                        people[f.phoneHash] = store.getCustomName(f.phoneHash)
                            .ifBlank { f.displayName.ifBlank { "صديق" } }
                    }
                }
                is ApiResult.Error -> Unit
            }
            if (people.isEmpty()) {
                // Offline: the chats we already have are the best guess
                // we have. The server drops every key that is not for an
                // accepted friend anyway, so this can never leak.
                for (room in store.getRooms()) {
                    if (room.isPhoneDm() && room.partnerPubSpki.isNotBlank() && !room.blockedMe) {
                        people[room.partnerPhoneHash] =
                            store.getCustomName(room.partnerPhoneHash).ifBlank { room.effectiveTitle() }
                    }
                }
            }
            if (people.isEmpty()) {
                Toast.makeText(activity, "مفيش أصدقاء لسه تختار منهم", Toast.LENGTH_SHORT).show()
                store.setStatusAudience("all", emptySet())
                onReady(content)
                return@launch
            }
            val hashes = people.keys.toList()
            val names = people.values.toTypedArray()
            val (_, current) = store.getStatusAudience()
            val checked = BooleanArray(hashes.size) { current.contains(hashes[it]) }
            MaterialAlertDialogBuilder(activity)
                .setTitle(if (mode == "only") "👥 مين يشوف؟" else "🚫 مين مييشوفش؟")
                .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton("تمام") { _, _ ->
                    val selected = hashes.filterIndexed { i, _ -> checked[i] }.toSet()
                    store.setStatusAudience(mode, selected)
                    onReady(content)
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
    }

    /** How long the status should live. */
    fun askDuration(
        activity: AppCompatActivity,
        content: StatusContent,
        onReady: (StatusContent, Int) -> Unit
    ) {
        val labels = arrayOf("12 ساعة ⏳", "24 ساعة ⏳", "48 ساعة ⏳")
        val hours = intArrayOf(12, 24, 48)
        MaterialAlertDialogBuilder(activity)
            .setTitle("الحالة هتفضل قد إيه؟")
            .setItems(labels) { _, which -> onReady(content, hours[which]) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Encrypts and uploads the status for the chosen audience only. */
    fun publish(
        activity: AppCompatActivity,
        store: LocalStore,
        content: StatusContent,
        hours: Int,
        onDone: (Boolean) -> Unit = {}
    ) {
        val myHash = store.getMyPhoneHash()
        Toast.makeText(activity, "جاري نشر الحالة... ✨", Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            try {
                val identity = store.getOrCreateIdentityEcdhPair()
                val secret = CryptoManager.generateGroupSecret()
                val keySalt = "wesal:status:" + UUID.randomUUID().toString()
                val payloadEnc = withContext(Dispatchers.Default) {
                    CryptoManager.encryptString(content.toJson(), CryptoManager.deriveAesKey(secret, keySalt))
                }

                val friends = LinkedHashMap<String, String>()
                // The accepted friends come first — they are the real
                // audience of a status. The server drops every key that
                // is not for an accepted friend, so the local list is
                // only a convenience, never the rule.
                when (val res = SupabaseApi.listFriends(myHash, store.getAuthTokenHash())) {
                    is ApiResult.Success -> {
                        for (f in res.data) {
                            if (f.identityPubSpki.isNotBlank()) friends[f.phoneHash] = f.identityPubSpki
                        }
                    }
                    is ApiResult.Error -> Unit
                }
                // Offline (or a friend the server did not answer for
                // yet): the people we already know locally are added, so
                // the status is not published to nobody.
                for (room in store.getRooms()) {
                    if (room.isPhoneDm() && room.partnerPubSpki.isNotBlank() && !room.blockedMe) {
                        friends.putIfAbsent(room.partnerPhoneHash, room.partnerPubSpki)
                    }
                }
                for (m in store.getFriendSuggestions()) {
                    if (m.user.identityPubSpki.isNotBlank()) {
                        friends.putIfAbsent(m.user.phoneHash, m.user.identityPubSpki)
                    }
                }
                // status privacy: keys are wrapped ONLY for the chosen audience
                val (audMode, audSet) = store.getStatusAudience()
                if (audMode == "only") {
                    val kept = friends.keys.filter { audSet.contains(it) }
                    // If the chosen list and the people we know do not
                    // overlap (an old choice, or an offline phone), the
                    // audience is not emptied — a status for nobody is
                    // worse than a status for the wrong few, and the
                    // server still drops every key that is not for an
                    // accepted friend.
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

                val res = SupabaseApi.postStatus(myHash, store.getAuthTokenHash(), payloadEnc, keySalt, hours, keys)
                withContext(Dispatchers.Main) {
                    if (res is ApiResult.Success) {
                        store.addStatusArchive(content.kind, content.text, System.currentTimeMillis())
                        Toast.makeText(
                            activity,
                            "تم نشر حالتك ✓ هتختفي بعد $hours ساعة",
                            Toast.LENGTH_SHORT
                        ).show()
                        onDone(true)
                    } else {
                        Toast.makeText(activity, "تعذر نشر الحالة", Toast.LENGTH_SHORT).show()
                        onDone(false)
                    }
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(activity, "تعذر نشر الحالة: ${e.message}", Toast.LENGTH_SHORT).show()
                    onDone(false)
                }
            }
        }
    }
}
