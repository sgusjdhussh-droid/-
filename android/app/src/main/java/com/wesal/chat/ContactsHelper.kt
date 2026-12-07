package com.wesal.chat

import android.content.Context
import android.provider.ContactsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads phone numbers from the Android Contacts book and hashes every number locally
 * with SHA-256 ("wesal:v3:phone:<E.164>") so raw contact numbers never leave the device.
 */
object ContactsHelper {

    data class LocalContactsIndex(
        val hashToName: Map<String, String>,
        val totalScanned: Int
    )

    suspend fun loadHashedContacts(
        context: Context,
        defaultCountryDial: String,
        myPhoneHash: String
    ): LocalContactsIndex = withContext(Dispatchers.IO) {
        val map = LinkedHashMap<String, String>()
        var count = 0
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val rawNum = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    val rawName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val e164 = CryptoManager.normalizePhoneE164(rawNum, defaultCountryDial) ?: continue
                    val hash = CryptoManager.derivePhoneHash(e164)
                    if (hash == myPhoneHash) continue
                    count++
                    if (!map.containsKey(hash) || (map[hash].isNullOrBlank() && rawName.isNotBlank())) {
                        map[hash] = rawName.ifBlank { CryptoManager.formatPhonePretty(e164) }
                    }
                    if (map.size >= 2000) break
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
        LocalContactsIndex(hashToName = map, totalScanned = count)
    }
}
