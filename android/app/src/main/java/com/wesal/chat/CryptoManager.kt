package com.wesal.chat

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-End Encryption manager (cross-compatible with the Wesal Web Companion).
 *
 * Protocol v1:
 *  - normalizedSecret = canonical form of room code (+ optional "#PIN")
 *  - roomHash = hex(SHA-256("wesal:v1:room:" + normalizedSecret))
 *  - aesKey = PBKDF2-HMAC-SHA256(normalizedSecret, "wesal:v1:salt:" + roomHash, 10000, 32 bytes)
 *  - ciphertext string = Base64(iv_12_bytes) + ":" + Base64(aes_256_gcm_ct_plus_tag_16_bytes)
 */
object CryptoManager {

    private const val CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()
    private val autoCodeRegex = Regex(
        """WS[\s\-_]?([A-Za-z0-9]{4})[\s\-_]?([A-Za-z0-9]{4})[\s\-_]?([A-Za-z0-9]{4})""",
        RegexOption.IGNORE_CASE
    )
    private val keyCache = object : LinkedHashMap<String, SecretKeySpec>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SecretKeySpec>?): Boolean =
            size > 24
    }

    /** Generates a high-entropy, easy-to-read pairing code like WS-4K9M-X7P2-R3Q8 (~60 bits). */
    fun generatePairingCode(): String {
        val sb = StringBuilder("WS")
        repeat(3) {
            sb.append('-')
            repeat(4) {
                sb.append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)])
            }
        }
        return sb.toString()
    }

    /** Extracts a WS-XXXX-XXXX-XXXX code if pasted inside a full Arabic invite message. */
    fun extractCodeFromText(raw: String): String {
        val trimmed = raw.trim()
        val match = autoCodeRegex.find(trimmed)
        if (match != null) {
            val g1 = match.groupValues[1].uppercase()
            val g2 = match.groupValues[2].uppercase()
            val g3 = match.groupValues[3].uppercase()
            return "WS-$g1-$g2-$g3"
        }
        // Fallback: look for a line labeled "الكود:" or return cleaned single text
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            if (line.startsWith("الكود:") || line.startsWith("الكود :")) {
                return line.substringAfter(':').trim()
            }
        }
        return trimmed
    }

    /**
     * Converts Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩) to ASCII digits and canonicalizes code + optional PIN.
     */
    fun normalizeSecret(rawCode: String, rawPin: String = ""): String {
        val cleanCode = normalizeDigits(rawCode.trim())
            .replace(Regex("\\s+"), " ")
        val autoMatch = autoCodeRegex.matchEntire(cleanCode)
        val canonicalCode = if (autoMatch != null) {
            "WS-${autoMatch.groupValues[1].uppercase()}-${autoMatch.groupValues[2].uppercase()}-${autoMatch.groupValues[3].uppercase()}"
        } else {
            cleanCode.lowercase()
        }
        val cleanPin = normalizeDigits(rawPin.trim()).replace(" ", "")
        return if (cleanPin.isNotEmpty()) "$canonicalCode#$cleanPin" else canonicalCode
    }

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - 0x0660)).toChar())
                in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - 0x06F0)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun deriveRoomHash(normalizedSecret: String): String {
        val input = "wesal:v1:room:$normalizedSecret".toByteArray(StandardCharsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return bytesToHex(digest)
    }

    fun deriveAesKey(normalizedSecret: String, roomHash: String = deriveRoomHash(normalizedSecret)): SecretKeySpec {
        synchronized(keyCache) {
            keyCache[roomHash]?.let { return it }
        }
        val password = normalizedSecret.toByteArray(StandardCharsets.UTF_8)
        val salt = "wesal:v1:salt:$roomHash".toByteArray(StandardCharsets.UTF_8)
        val rawKey = pbkdf2HmacSha256(password, salt, AppConfig.PBKDF2_ITERATIONS, 32)
        val spec = SecretKeySpec(rawKey, "AES")
        synchronized(keyCache) {
            keyCache[roomHash] = spec
        }
        return spec
    }

    fun encryptString(plaintext: String, key: SecretKeySpec): String {
        val iv = ByteArray(GCM_IV_LEN)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return "${encodeBase64(iv)}:${encodeBase64(ct)}"
    }

    fun decryptString(encoded: String, key: SecretKeySpec): String? {
        if (encoded.isEmpty()) return null
        val sep = encoded.indexOf(':')
        if (sep <= 0 || sep >= encoded.length - 1) return null
        return try {
            val iv = decodeBase64(encoded.substring(0, sep))
            val ct = decodeBase64(encoded.substring(sep + 1))
            if (iv.size != GCM_IV_LEN || ct.size < 16) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = cipher.doFinal(ct)
            String(plain, StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    /** RFC 2898 PBKDF2-HMAC-SHA256 implemented directly with HmacSHA256 (works on API 24+ & JVM). */
    internal fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // In HMAC, an empty key is mathematically identical to a zero byte (block zero-padded)
        val keyBytes = if (password.isEmpty()) byteArrayOf(0) else password
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        val hLen = 32
        val blocks = (dkLen + hLen - 1) / hLen
        val out = ByteArray(dkLen)
        val blockBuf = ByteArray(salt.size + 4)
        System.arraycopy(salt, 0, blockBuf, 0, salt.size)

        var offset = 0
        for (i in 1..blocks) {
            blockBuf[salt.size] = (i ushr 24).toByte()
            blockBuf[salt.size + 1] = (i ushr 16).toByte()
            blockBuf[salt.size + 2] = (i ushr 8).toByte()
            blockBuf[salt.size + 3] = i.toByte()

            var u = mac.doFinal(blockBuf)
            val t = u.copyOf()
            for (c in 2..iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            val copyLen = minOf(hLen, dkLen - offset)
            System.arraycopy(t, 0, out, offset, copyLen)
            offset += copyLen
        }
        return out
    }

    fun bytesToHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    private const val B64_ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val b64Lookup = IntArray(128) { -1 }.apply {
        for (i in B64_ALPHA.indices) this[B64_ALPHA[i].code] = i
    }

    /** Pure RFC 4648 Base64 encoder (no line wraps, safe on API 24+ and JVM tests). */
    fun encodeBase64(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i++].toInt() and 0xFF
            val hasB1 = i < data.size
            val b1 = if (hasB1) data[i++].toInt() and 0xFF else 0
            val hasB2 = i < data.size
            val b2 = if (hasB2) data[i++].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(B64_ALPHA[(triple ushr 18) and 0x3F])
            out.append(B64_ALPHA[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) B64_ALPHA[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) B64_ALPHA[triple and 0x3F] else '=')
        }
        return out.toString()
    }

    /** Pure RFC 4648 Base64 decoder (ignores whitespace, safe on API 24+ and JVM tests). */
    fun decodeBase64(input: String): ByteArray {
        val cleaned = input.filter { !it.isWhitespace() }
        if (cleaned.isEmpty()) return ByteArray(0)
        require(cleaned.length % 4 == 0) { "Invalid Base64 length" }
        val pad = when {
            cleaned.endsWith("==") -> 2
            cleaned.endsWith("=") -> 1
            else -> 0
        }
        val out = ByteArray((cleaned.length / 4) * 3 - pad)
        var outIdx = 0
        var i = 0
        while (i < cleaned.length) {
            val c0 = b64Val(cleaned[i++])
            val c1 = b64Val(cleaned[i++])
            val ch2 = cleaned[i++]
            val ch3 = cleaned[i++]
            val c2 = if (ch2 == '=') 0 else b64Val(ch2)
            val c3 = if (ch3 == '=') 0 else b64Val(ch3)
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out[outIdx++] = (triple ushr 16).toByte()
            if (ch2 != '=' && outIdx < out.size) out[outIdx++] = (triple ushr 8).toByte()
            if (ch3 != '=' && outIdx < out.size) out[outIdx++] = triple.toByte()
        }
        return out
    }

    private fun b64Val(ch: Char): Int {
        val code = ch.code
        val v = if (code < 128) b64Lookup[code] else -1
        require(v >= 0) { "Invalid Base64 char: $ch" }
        return v
    }

    fun buildInviteMessage(displayCode: String, pin: String = ""): String {
        return buildString {
            append("انضم ليا في محادثة خاصة ومشفّرة على تطبيق وصال 🔒\n")
            append("الكود: ").append(displayCode)
            if (pin.isNotEmpty()) {
                append("\nالرقم السري (PIN): ").append(pin)
            }
            append("\nافتح تطبيق وصال واضغط «دخول بكود» والصق الرسالة.")
        }
    }
}
