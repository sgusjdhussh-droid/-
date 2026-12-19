package com.wesal.chat

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/** Strong local app-lock credential storage format. Raw credentials never leave this device. */
internal object AppLockCredential {
    const val MIN_LENGTH = 8
    const val MAX_LENGTH = 64
    private const val ITERATIONS = 120_000
    private const val KEY_BYTES = 32
    private const val VERSION = "v2"
    private val random = SecureRandom()

    fun isStrongEnough(value: String): Boolean {
        val password = value.trim()
        if (password.length !in MIN_LENGTH..MAX_LENGTH) return false
        val classes = listOf(
            password.any(Char::isLetter),
            password.any(Char::isDigit),
            password.any { !it.isLetterOrDigit() && !it.isWhitespace() }
        ).count { it }
        return classes >= 2 || password.length >= 14
    }

    fun createRecord(password: String): String {
        require(isStrongEnough(password))
        val salt = ByteArray(16).also(random::nextBytes)
        val hash = derive(password.trim(), salt)
        return "$VERSION:${CryptoManager.encodeBase64(salt)}:${CryptoManager.encodeBase64(hash)}"
    }

    fun verify(password: String, record: String): Boolean {
        val fields = record.split(':')
        if (fields.size != 3 || fields[0] != VERSION) return false
        return runCatching {
            val salt = CryptoManager.decodeBase64(fields[1])
            val expected = CryptoManager.decodeBase64(fields[2])
            if (salt.size != 16 || expected.size != KEY_BYTES) return false
            MessageDigest.isEqual(expected, derive(password.trim(), salt))
        }.getOrDefault(false)
    }

    fun derive(password: String, salt: ByteArray): ByteArray = CryptoManager.pbkdf2HmacSha256(
        password.toByteArray(StandardCharsets.UTF_8), salt, ITERATIONS, KEY_BYTES
    )
}
