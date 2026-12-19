package com.wesal.chat

import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.io.InputStream
import java.io.OutputStream

/**
 * End-to-End Encryption manager (cross-compatible with the Wesal Web Companion).
 *
 * Supports two seamless room key modes:
 *  1. v2 Automatic ECDH P-256 ("ecdh:<base64_32_byte_key>"):
 *     - Keypair generated per pairing session using secp256r1 (P-256).
 *     - Public key exchanged as X.509 SPKI Base64.
 *     - Shared secret normalized to 32 big-endian bytes.
 *     - aesKey = SHA-256("wesal:v2:ecdh:" + hex(shared32) + ":" + roomHash)
 *  2. v1 Passphrase / Code (PBKDF2-HMAC-SHA256, 10,000 iterations) — backward compatible.
 *
 * Ciphertext format: Base64(iv_12_bytes) + ":" + Base64(aes_256_gcm_ct_plus_tag_16_bytes)
 */
object CryptoManager {

    const val ECDH_PREFIX = "ecdh:"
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

    data class EncodedEcdhPair(
        val privatePkcs8B64: String,
        val publicSpkiB64: String
    )

    /** Generates a P-256 (secp256r1) ECDH keypair encoded as PKCS#8 (private) & X.509 SPKI (public). */
    fun generateEcdhKeyPair(): EncodedEcdhPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val kp = kpg.generateKeyPair()
        return EncodedEcdhPair(
            privatePkcs8B64 = encodeBase64(kp.private.encoded),
            publicSpkiB64 = encodeBase64(kp.public.encoded)
        )
    }

    /** Generates a cryptographically random 64-char hex room hash (256-bit). */
    fun generateRandomRoomHash(): String {
        val buf = ByteArray(32)
        secureRandom.nextBytes(buf)
        return bytesToHex(buf)
    }

    /** Generates an easy 4-digit numeric PIN (1000..9999) for optional short-PIN pairing. */
    fun generateShortPin(): String = (1000 + secureRandom.nextInt(9000)).toString()

    /**
     * Computes the exact same 256-bit AES room secret on both Android and Web Crypto API:
     *   "ecdh:" + Base64(SHA-256("wesal:v2:ecdh:" + hex(shared32) + ":" + roomHash))
     */
    fun deriveEcdhRoomSecret(
        myPrivatePkcs8B64: String,
        peerPublicSpkiB64: String,
        roomHash: String
    ): String {
        val kf = KeyFactory.getInstance("EC")
        val privKey = kf.generatePrivate(PKCS8EncodedKeySpec(decodeBase64(myPrivatePkcs8B64)))
        val peerPub = kf.generatePublic(X509EncodedKeySpec(decodeBase64(peerPublicSpkiB64)))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privKey)
        ka.doPhase(peerPub, true)
        val shared32 = normalizeTo32Bytes(ka.generateSecret())
        val material = "wesal:v2:ecdh:${bytesToHex(shared32)}:$roomHash".toByteArray(StandardCharsets.UTF_8)
        val aesRaw = MessageDigest.getInstance("SHA-256").digest(material)
        return ECDH_PREFIX + encodeBase64(aesRaw)
    }

    /**
     * Raw AES-256 key bytes for a phone-number DM. MUST stay identical to the
     * bytes encoded by [deriveEcdhRoomSecret] (SHA-256 of the ECDH material),
     * which NotificationHelper uses to decrypt DM previews — otherwise the two
     * phones would derive different keys and could not read each other.
     */
    fun deriveDmSecret(
        myPrivatePkcs8B64: String,
        peerPublicSpkiB64: String,
        roomHash: String
    ): ByteArray {
        val secret = deriveEcdhRoomSecret(myPrivatePkcs8B64, peerPublicSpkiB64, roomHash)
        return decodeBase64(secret.removePrefix(ECDH_PREFIX))
    }

    fun encryptPrivBackup(privPkcs8B64: String, pin: String, phoneHash: String): String {
        return encryptPrivateKeyBackup(privPkcs8B64, phoneHash, pin)
    }

    internal fun normalizeTo32Bytes(raw: ByteArray): ByteArray {
        if (raw.size == 32) return raw
        val out = ByteArray(32)
        if (raw.size > 32) {
            // Strip any leading zero sign byte(s) while preserving the lowest 32 big-endian bytes
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            // Left-pad with zeros to 32 big-endian bytes
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }

    /** Generates a high-entropy pairing code like WS-4K9M-X7P2-R3Q8 (legacy/optional). */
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
        val cacheKey = "$roomHash:${normalizedSecret.hashCode()}"
        synchronized(keyCache) {
            keyCache[cacheKey]?.let { return it }
        }
        val rawKey = if (normalizedSecret.startsWith(ECDH_PREFIX)) {
            val decoded = decodeBase64(normalizedSecret.removePrefix(ECDH_PREFIX))
            require(decoded.size == 32) { "Invalid ECDH AES key length: ${decoded.size}" }
            decoded
        } else {
            val password = normalizedSecret.toByteArray(StandardCharsets.UTF_8)
            val salt = "wesal:v1:salt:$roomHash".toByteArray(StandardCharsets.UTF_8)
            pbkdf2HmacSha256(password, salt, AppConfig.PBKDF2_ITERATIONS, 32)
        }
        val spec = SecretKeySpec(rawKey, "AES")
        synchronized(keyCache) {
            keyCache[cacheKey] = spec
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

    /**
     * Streaming AES-256-GCM file encryption. Format: raw 12-byte IV followed
     * by ciphertext+tag. Returns the number of plaintext bytes consumed, so
     * large audio/video files never need to fit in memory or in Base64.
     */
    fun encryptStream(input: InputStream, output: OutputStream, key: SecretKeySpec, maxPlainBytes: Long): Long {
        val iv = ByteArray(GCM_IV_LEN)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        output.write(iv)
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            require(total <= maxPlainBytes) { "file_too_large" }
            val encrypted = cipher.update(buffer, 0, read)
            if (encrypted.isNotEmpty()) output.write(encrypted)
        }
        val tail = cipher.doFinal()
        if (tail.isNotEmpty()) output.write(tail)
        output.flush()
        return total
    }

    /** Streaming counterpart of [encryptStream]; GCM tag failure throws. */
    fun decryptStream(input: InputStream, output: OutputStream, key: SecretKeySpec): Long {
        val iv = ByteArray(GCM_IV_LEN)
        var offset = 0
        while (offset < iv.size) {
            val read = input.read(iv, offset, iv.size - offset)
            require(read > 0) { "invalid_encrypted_file" }
            offset += read
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            val plain = cipher.update(buffer, 0, read)
            if (plain.isNotEmpty()) {
                output.write(plain)
                total += plain.size
            }
        }
        val tail = cipher.doFinal()
        if (tail.isNotEmpty()) {
            output.write(tail)
            total += tail.size
        }
        output.flush()
        return total
    }

    /** RFC 2898 PBKDF2-HMAC-SHA256 implemented directly with HmacSHA256 (works on API 24+ & JVM). */
    internal fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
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

    fun decodeBase64(input: String): ByteArray {
        val cleaned = input.filter { !it.isWhitespace() }
        if (cleaned.isEmpty()) return ByteArray(0)
        require(cleaned.length % 4 == 0) { "Invalid Base64 length" }
        val pad = when {
            cleaned.endsWith("==") -> 2
            cleaned.endsWith("=") -> 1
            else -> 0
        }
        val decoded = ByteArray((cleaned.length / 4) * 3 - pad)
        var outIdx = 0
        var i = 0
        while (i < cleaned.length) {
            val c0 = b64Val(cleaned[i++])
            val c1 = b64Val(cleaned[i++])
            val ch2 = cleaned[i++]
            val ch3 = cleaned[i++]
            val finalBlock = i == cleaned.length
            require(ch2 != '=' || ch3 == '=') { "Invalid Base64 padding" }
            require(finalBlock || (ch2 != '=' && ch3 != '=')) { "Invalid Base64 padding" }
            val c2 = if (ch2 == '=') 0 else b64Val(ch2)
            val c3 = if (ch3 == '=') 0 else b64Val(ch3)
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            decoded[outIdx++] = (triple ushr 16).toByte()
            if (ch2 != '=' && outIdx < decoded.size) decoded[outIdx++] = (triple ushr 8).toByte()
            if (ch3 != '=' && outIdx < decoded.size) decoded[outIdx++] = triple.toByte()
        }
        return decoded
    }

    private fun b64Val(ch: Char): Int {
        val code = ch.code
        val v = if (code < 128) b64Lookup[code] else -1
        require(v >= 0) { "Invalid Base64 char: $ch" }
        return v
    }

    data class CountryDial(val flag: String, val nameAr: String, val dial: String) {
        override fun toString(): String = "$flag +$dial  $nameAr"
        fun shortLabel(): String = "$flag +$dial"
    }

    val COUNTRIES: List<CountryDial> = listOf(
        CountryDial("🇪🇬", "مصر", "20"),
        CountryDial("🇸🇦", "السعودية", "966"),
        CountryDial("🇦🇪", "الإمارات", "971"),
        CountryDial("🇰🇼", "الكويت", "965"),
        CountryDial("🇶🇦", "قطر", "974"),
        CountryDial("🇯🇴", "الأردن", "962"),
        CountryDial("🇵🇸", "فلسطين", "970"),
        CountryDial("🇮🇶", "العراق", "964"),
        CountryDial("🇱🇧", "لبنان", "961"),
        CountryDial("🇸🇾", "سوريا", "963"),
        CountryDial("🇸🇩", "السودان", "249"),
        CountryDial("🇱🇾", "ليبيا", "218"),
        CountryDial("🇲🇦", "المغرب", "212"),
        CountryDial("🇩🇿", "الجزائر", "213"),
        CountryDial("🇹🇳", "تونس", "216"),
        CountryDial("🇾🇪", "اليمن", "967"),
        CountryDial("🇴🇲", "عُمان", "968"),
        CountryDial("🇧🇭", "البحرين", "973"),
        CountryDial("🇹🇷", "تركيا", "90"),
        CountryDial("🇺🇸", "أمريكا / كندا", "1"),
        CountryDial("🇬🇧", "بريطانيا", "44"),
        CountryDial("🇩🇪", "ألمانيا", "49"),
        CountryDial("🇫🇷", "فرنسا", "33")
    )

    private val e164Regex = Regex("""^\+[1-9][0-9]{7,14}$""")

    /**
     * Normalizes local or international phone input (including Arabic-Indic digits) into canonical E.164,
     * e.g. "010 1234-5678" with defaultCountryDial="20" -> "+201012345678".
     */
    fun normalizePhoneE164(raw: String, defaultCountryDial: String = "20"): String? {
        val cleaned = normalizeDigits(raw.trim())
        if (cleaned.isEmpty()) return null
        val cleanDial = normalizeDigits(defaultCountryDial).filter { it.isDigit() }.ifEmpty { "20" }
        val hasPlus = cleaned.startsWith("+")
        val digits = cleaned.filter { it.isDigit() }
        if (digits.length < 7) return null

        val candidate = when {
            hasPlus -> "+$digits"
            digits.startsWith("00") && digits.length >= 10 -> "+${digits.substring(2)}"
            digits.startsWith("0") -> {
                val stripped = digits.trimStart('0')
                if (stripped.isEmpty()) return null
                "+$cleanDial$stripped"
            }
            digits.startsWith(cleanDial) && digits.length >= cleanDial.length + 8 -> "+$digits"
            else -> "+$cleanDial$digits"
        }
        return if (e164Regex.matches(candidate)) candidate else null
    }

    /** Formats canonical E.164 nicely for LTR display (e.g. "+20 101 234 5678"). */
    fun formatPhonePretty(e164: String): String {
        if (!e164.startsWith("+")) return e164
        val d = e164.substring(1)
        if (d.startsWith("20") && d.length == 12) {
            return "+20 ${d.substring(2, 5)} ${d.substring(5, 8)} ${d.substring(8)}"
        }
        val matchedDial = COUNTRIES.firstOrNull { d.startsWith(it.dial) }?.dial
        if (matchedDial != null && d.length > matchedDial.length + 4) {
            val rest = d.substring(matchedDial.length)
            return "+$matchedDial ${rest.chunked(3).joinToString(" ")}"
        }
        return "+${d.chunked(3).joinToString(" ")}"
    }

    fun countryFlag(dial: String): String {
        return COUNTRIES.firstOrNull { it.dial == normalizeDigits(dial) }?.flag ?: "🌐"
    }

    private val countryIsoToDial = mapOf(
        "EG" to "20", "SA" to "966", "AE" to "971", "KW" to "965", "QA" to "974",
        "JO" to "962", "PS" to "970", "IQ" to "964", "LB" to "961", "SY" to "963",
        "SD" to "249", "LY" to "218", "MA" to "212", "DZ" to "213", "TN" to "216",
        "YE" to "967", "OM" to "968", "BH" to "973", "TR" to "90", "US" to "1",
        "CA" to "1", "GB" to "44", "DE" to "49", "FR" to "33"
    )

    /** Best-effort dial code from a SIM/locale ISO country (e.g. "EG" -> "20"), or null if unsupported. */
    fun dialForCountryIso(iso: String?): String? =
        countryIsoToDial[iso?.trim()?.uppercase()]

    /**
     * Pulls the first dialable phone number out of arbitrary text (clipboard,
     * shared messages, invites) and returns it as canonical E.164, or null.
     */
    fun extractPhoneCandidate(text: String, defaultCountryDial: String = "20"): String? {
        // Search digit runs first: whole-text normalization would glue a
        // country dial onto an already-international number buried in text.
        val candidates = Regex("""\+?[0-9][0-9\s\-()]{6,}[0-9]""").findAll(normalizeDigits(text))
        for (m in candidates) {
            normalizePhoneE164(m.value, defaultCountryDial)?.let { return it }
        }
        return normalizePhoneE164(text, defaultCountryDial)
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytesToHex(digest)
    }

    fun derivePhoneHash(e164: String): String = sha256Hex("wesal:v3:phone:$e164")

    /**
     * Stable backend account key for a verified Supabase Auth user. The
     * subject must be the UUID from the validated Auth session (never an
     * email address or an unverified Google profile field). The legacy
     * `phone_hash` database column currently carries this opaque key until
     * the reviewed backend identity migration can rename/generalize it.
     */
    fun deriveAuthUserAccountHash(authUserId: String): String {
        val canonicalId = authUserId.trim().lowercase()
        require(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(canonicalId)) {
            "Supabase Auth user id must be a UUID"
        }
        return sha256Hex("wesal:v4:auth-user:$canonicalId")
    }

    fun deriveDmRoomHash(phoneHashA: String, phoneHashB: String): String {
        val a = if (phoneHashA <= phoneHashB) phoneHashA else phoneHashB
        val b = if (phoneHashA <= phoneHashB) phoneHashB else phoneHashA
        return sha256Hex("wesal:v3:dm:$a:$b")
    }

    /** Random shared key for a group chat, in the standard "ecdh:<b64>" secret form. */
    fun generateGroupSecret(): String {
        val buf = ByteArray(32)
        secureRandom.nextBytes(buf)
        return ECDH_PREFIX + encodeBase64(buf)
    }

    fun generateAuthToken(): String {
        val buf = ByteArray(32)
        secureRandom.nextBytes(buf)
        return bytesToHex(buf)
    }

    fun deriveAuthTokenHash(rawAuthToken: String): String = sha256Hex("wesal:v3:auth:$rawAuthToken")

    fun derivePinVerifierHash(phoneHash: String, pin: String): String =
        sha256Hex("wesal:v3:pinauth:$phoneHash:${normalizeDigits(pin.trim())}")

    internal fun derivePinBackupKey(phoneHash: String, pin: String): SecretKeySpec {
        val cleanPin = normalizeDigits(pin.trim()).toByteArray(StandardCharsets.UTF_8)
        val salt = "wesal:v3:pinsalt:$phoneHash".toByteArray(StandardCharsets.UTF_8)
        val raw = pbkdf2HmacSha256(cleanPin, salt, AppConfig.PBKDF2_ITERATIONS, 32)
        return SecretKeySpec(raw, "AES")
    }

    fun encryptPrivateKeyBackup(privPkcs8B64: String, phoneHash: String, pin: String): String =
        encryptString(privPkcs8B64, derivePinBackupKey(phoneHash, pin))

    fun decryptPrivateKeyBackup(backupEnc: String, phoneHash: String, pin: String): String? =
        decryptString(backupEnc, derivePinBackupKey(phoneHash, pin))

    fun buildAppInviteMessage(myName: String, myPhoneE164: String): String = buildString {
        append("كلّمني على تطبيق وصال (رسائل مجانية ومشفّرة طرف لطرف) 💬🔒\n")
        if (myPhoneE164.isNotBlank()) {
            append("رقمي: ").append(formatPhonePretty(myPhoneE164)).append('\n')
        }
        if (myName.isNotBlank()) {
            append("اسمي: ").append(myName).append('\n')
        }
        append("حمّل التطبيق (APK): ").append(AppConfig.APK_DOWNLOAD_URL).append('\n')
        append("سجّل برقم تليفونك وابعتلي فوراً!")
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
