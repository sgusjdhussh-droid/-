package app.hamama.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/**
 * The device secret IS the account.
 *
 * There is no password, phone number, or email to recover with, so this value
 * gets the strongest protection Android offers: a hardware-backed Keystore key
 * wrapping an EncryptedSharedPreferences file. It is never logged and never
 * leaves the device except as a bearer token to our own API.
 *
 * If it is lost (app data cleared, device wiped) the account is unrecoverable.
 * That is the deliberate cost of the anonymity guarantee, and the onboarding copy
 * says so plainly.
 */
class IdentityStore(context: Context) {

    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ) as SharedPreferences
    }.getOrElse {
        // Keystore can be unavailable on a few broken OEM builds. Degrading to
        // private prefs is bad, but crashing on launch is worse — and Android's
        // per-app sandbox still applies. We note it without leaking the value.
        Log.w(TAG, "encrypted prefs unavailable, falling back to private prefs")
        context.getSharedPreferences(PREFS_FILE_FALLBACK, Context.MODE_PRIVATE)
    }

    /** The persisted anonymous identity, or null on first launch. */
    val deviceSecret: String?
        get() = prefs.getString(KEY_DEVICE_SECRET, null)

    var token: String?
        get() = prefs.getString(KEY_TOKEN, null)
        private set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_TOKEN) else putString(KEY_TOKEN, value) }.apply()
        }

    var cachedPseudonym: String?
        get() = prefs.getString(KEY_PSEUDONYM, null)
        private set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_PSEUDONYM) else putString(KEY_PSEUDONYM, value)
            }.apply()
        }

    /** True once the user has read the explainer — we never show it twice. */
    var hasSeenIntro: Boolean
        get() = prefs.getBoolean(KEY_SEEN_INTRO, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEN_INTRO, value).apply()

    /**
     * Stores the session handed back by POST /api/session.
     * [newSecret] is only non-null on the very first call.
     */
    fun saveSession(token: String, pseudonym: String, newSecret: String?) {
        prefs.edit().apply {
            putString(KEY_TOKEN, token)
            putString(KEY_PSEUDONYM, pseudonym)
            if (newSecret != null) putString(KEY_DEVICE_SECRET, newSecret)
        }.apply()
    }

    fun updatePseudonym(pseudonym: String) {
        cachedPseudonym = pseudonym
    }

    fun clearSession() {
        token = null
    }

    /**
     * Generates a strong secret client-side. 32 bytes from SecureRandom, encoded
     * URL-safe without padding — the same shape the server mints.
     */
    fun newSecret(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )
    }

    private companion object {
        const val TAG = "IdentityStore"
        const val PREFS_FILE = "hamama_secure"
        const val PREFS_FILE_FALLBACK = "hamama_plain"
        const val KEY_DEVICE_SECRET = "device_secret"
        const val KEY_TOKEN = "session_token"
        const val KEY_PSEUDONYM = "pseudonym"
        const val KEY_SEEN_INTRO = "seen_intro"
    }
}
