package com.wesal.chat

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Shared phone-DM launcher for Home, Friends and Discover. The server is the
 * authority: a new private DM opens only after accepted friendship; older
 * pre-cutover DMs remain available for compatibility.
 */
object DmLauncher {

    /** Last open-DM failure code (e.g. "private_account"), for caller messaging. */
    @Volatile
    var lastErrorCode: String? = null

    /** Returns the room hash on success, or null (caller shows [errorMessage]). */
    suspend fun ensureDmRoom(store: LocalStore, target: PhoneUser, alias: String): String? {
        lastErrorCode = null
        val existing = store.getRooms().firstOrNull { it.partnerPhoneHash == target.phoneHash }
        if (existing != null) return existing.roomHash
        if (target.identityPubSpki.isBlank()) return null
        val myPhoneHash = store.getMyPhoneHash()
        val authTokenHash = store.getAuthTokenHash()
        if (myPhoneHash.isBlank() || authTokenHash.isBlank()) return null
        return try {
            val roomHash = CryptoManager.deriveDmRoomHash(myPhoneHash, target.phoneHash)
            val secret = CryptoManager.deriveEcdhRoomSecret(
                store.getOrCreateIdentityEcdhPair().privatePkcs8B64,
                target.identityPubSpki,
                roomHash
            )
            val key = CryptoManager.deriveAesKey(secret, roomHash)
            val myNameEnc = CryptoManager.encryptString(store.getDisplayName().ifBlank { "مستخدم" }, key)
            val targetNameEnc = CryptoManager.encryptString(target.displayName.ifBlank { "صديق" }, key)
            when (val res = SupabaseApi.openDmByPhone(myPhoneHash, authTokenHash, target.phoneHash, myNameEnc, targetNameEnc)) {
                is ApiResult.Success -> {
                    val partner = res.data
                    val finalRoomHash = partner.roomHash.ifBlank { roomHash }
                    store.upsertRoom(
                        SavedRoom(
                            roomHash = finalRoomHash,
                            displayCode = "",
                            normalizedSecret = secret,
                            customLabel = alias.ifBlank { partner.displayName },
                            partnerName = partner.displayName,
                            partnerPhoneHash = partner.phoneHash,
                            partnerPhoneDisplay = partner.phoneDisplay,
                            partnerAbout = partner.about,
                            partnerPubSpki = partner.identityPubSpki,
                            iBlocked = partner.iBlocked,
                            blockedMe = partner.blockedMe,
                            partnerOnline = partner.isOnline
                        )
                    )
                    finalRoomHash
                }
                is ApiResult.Error -> {
                    lastErrorCode = res.code
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Explains the private-account gate and offers to send a friend request instead. */
    fun showPrivateBlock(activity: androidx.appcompat.app.AppCompatActivity, store: LocalStore, target: PhoneUser) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle("🔒 حساب خاص")
            .setMessage("حساب «${target.displayName.ifBlank { "المستخدم" }}» خاص. ابعت طلب صداقة، ولما يقبله هتقدر تراسله على طول.")
            .setPositiveButton("📩 إرسال طلب صداقة") { _, _ ->
                activity.lifecycleScope.launch {
                    when (SupabaseApi.sendFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), target.phoneHash)) {
                        is ApiResult.Success -> android.widget.Toast.makeText(
                            activity, "اتبعت الطلب 📩 — هيوصله في الإشعارات", android.widget.Toast.LENGTH_LONG
                        ).show()
                        is ApiResult.Error -> android.widget.Toast.makeText(
                            activity, "تعذر إرسال الطلب — يمكن بعت طلب قبل كده أو مفيش نت", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    fun openChat(context: Context, roomHash: String, draftText: String? = null) {
        val intent = Intent(context, ChatActivity::class.java)
            .putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
        if (!draftText.isNullOrBlank()) intent.putExtra(ChatActivity.EXTRA_DRAFT_TEXT, draftText)
        context.startActivity(intent)
    }
}
