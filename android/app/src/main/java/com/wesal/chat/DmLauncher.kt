package com.wesal.chat

import android.content.Context
import android.content.Intent

/**
 * Shared "open a phone DM and jump into it" flow used by Home, Friends and
 * Discover. Messaging never waits for a friend request to be accepted — the
 * request is only a social signal; the DM room opens immediately.
 */
object DmLauncher {

    /** Returns the room hash on success, or null (caller shows [errorMessage]). */
    suspend fun ensureDmRoom(store: LocalStore, target: PhoneUser, alias: String): String? {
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
                is ApiResult.Error -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun openChat(context: Context, roomHash: String, draftText: String? = null) {
        val intent = Intent(context, ChatActivity::class.java)
            .putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
        if (!draftText.isNullOrBlank()) intent.putExtra(ChatActivity.EXTRA_DRAFT_TEXT, draftText)
        context.startActivity(intent)
    }
}
