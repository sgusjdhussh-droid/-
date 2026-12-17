package com.wesal.chat

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class CryptoManagerTest {

    @Test
    fun pairingCodeFormatIsValid() {
        val c1 = CryptoManager.generatePairingCode()
        val c2 = CryptoManager.generatePairingCode()
        assertTrue("Expected WS-XXXX-XXXX-XXXX, got $c1", c1.matches(Regex("^WS-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$")))
        assertNotEquals(c1, c2)
    }

    @Test
    fun extractCodeFromArabicInviteWorks() {
        val invite = CryptoManager.buildInviteMessage("WS-4K9M-X7P2-R3Q8")
        assertEquals("WS-4K9M-X7P2-R3Q8", CryptoManager.extractCodeFromText(invite))
        assertEquals("WS-4K9M-X7P2-R3Q8", CryptoManager.extractCodeFromText("  ws 4k9m x7p2 r3q8  "))
        assertEquals("cairo2026", CryptoManager.extractCodeFromText("انضم\nالكود: cairo2026\nشكراً"))
    }

    @Test
    fun normalizeSecretHandlesArabicDigitsAndCase() {
        assertEquals(
            CryptoManager.normalizeSecret("WS-4K9M-X7P2-R3Q8"),
            CryptoManager.normalizeSecret("ws-4k9m-x7p2-r3q8")
        )
        assertEquals(
            "cairo2026#4829",
            CryptoManager.normalizeSecret("Cairo٢٠٢٦", "٤٨٢٩")
        )
    }

    @Test
    fun pbkdf2HmacSha256MatchesRfcVector() {
        // Known PBKDF2-HMAC-SHA256 test vector: password="password", salt="salt", c=1, dkLen=32
        val dk = CryptoManager.pbkdf2HmacSha256(
            "password".toByteArray(StandardCharsets.UTF_8),
            "salt".toByteArray(StandardCharsets.UTF_8),
            1,
            32
        )
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            CryptoManager.bytesToHex(dk)
        )

        // Known vector c=2
        val dk2 = CryptoManager.pbkdf2HmacSha256(
            "password".toByteArray(StandardCharsets.UTF_8),
            "salt".toByteArray(StandardCharsets.UTF_8),
            2,
            32
        )
        assertEquals(
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            CryptoManager.bytesToHex(dk2)
        )
    }

    @Test
    fun base64MatchesStandardPaddingVectors() {
        assertEquals("f", String(CryptoManager.decodeBase64("Zg=="), StandardCharsets.UTF_8))
        assertEquals("fo", String(CryptoManager.decodeBase64("Zm8="), StandardCharsets.UTF_8))
        assertEquals("foo", String(CryptoManager.decodeBase64("Zm9v"), StandardCharsets.UTF_8))
        assertEquals("", CryptoManager.encodeBase64(byteArrayOf()))
        assertEquals("Zg==", CryptoManager.encodeBase64("f".toByteArray(StandardCharsets.UTF_8)))
        assertEquals("Zm8=", CryptoManager.encodeBase64("fo".toByteArray(StandardCharsets.UTF_8)))
        assertEquals("Zm9v", CryptoManager.encodeBase64("foo".toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun base64RoundTripAllLengths() {
        for (len in 0..100) {
            val raw = ByteArray(len) { (it * 37 + 13).toByte() }
            val enc = CryptoManager.encodeBase64(raw)
            val dec = CryptoManager.decodeBase64(enc)
            assertArrayEquals("Mismatch at length $len", raw, dec)
        }
    }

    @Test
    fun base64DecoderIgnoresWhitespaceAndRejectsMalformedInput() {
        assertArrayEquals(byteArrayOf(), CryptoManager.decodeBase64(" "))
        assertArrayEquals(byteArrayOf(1, 2, 3), CryptoManager.decodeBase64("AQ\nID"))
        assertThrows(IllegalArgumentException::class.java) {
            CryptoManager.decodeBase64("AQ?D")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CryptoManager.decodeBase64("AQI")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CryptoManager.decodeBase64("AQ=Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CryptoManager.decodeBase64("AQ==AAAA")
        }
    }

    @Test
    fun aesGcmRoundTripArabicEmojiAndTamperCheck() {
        val secret = CryptoManager.normalizeSecret("WS-4K9M-X7P2-R3Q8")
        val hash = CryptoManager.deriveRoomHash(secret)
        assertEquals(64, hash.length)
        val key = CryptoManager.deriveAesKey(secret, hash)

        val message = "أهلاً يا صاحبي 👋 إزيك عامل إيه؟ Test 123 ❤️🔒"
        val enc1 = CryptoManager.encryptString(message, key)
        val enc2 = CryptoManager.encryptString(message, key)
        assertNotEquals("Random IV must produce unique ciphertexts", enc1, enc2)
        assertEquals(message, CryptoManager.decryptString(enc1, key))
        assertEquals(message, CryptoManager.decryptString(enc2, key))

        // Wrong key must return null
        val wrongKey = CryptoManager.deriveAesKey(CryptoManager.normalizeSecret("WS-AAAA-BBBB-CCCC"))
        assertNull(CryptoManager.decryptString(enc1, wrongKey))

        // Tampered ciphertext must return null
        val parts = enc1.split(":")
        val ctBytes = CryptoManager.decodeBase64(parts[1])
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        val tampered = "${parts[0]}:${CryptoManager.encodeBase64(ctBytes)}"
        assertNull(CryptoManager.decryptString(tampered, key))
    }

    @Test
    fun crossPlatformKeyDerivationDeterministic() {
        val secret = CryptoManager.normalizeSecret("WS-TEST-2026-CHAT")
        val hash = CryptoManager.deriveRoomHash(secret)
        val keyHex = CryptoManager.bytesToHex(CryptoManager.deriveAesKey(secret, hash).encoded)
        assertEquals("c118e1b025450cd141130e7d2158d8f692b265505569b4cb6a2110990410abc9", hash)
        assertEquals("9c5e8a3af510ad8baa51a3318e26f56914f77ef1c7d02fbb3956ea7340f3d982", keyHex)
    }

    @Test
    fun ecdhP256KeyExchangeRoundTripAndEncrypt() {
        val alice = CryptoManager.generateEcdhKeyPair()
        val bob = CryptoManager.generateEcdhKeyPair()
        val roomHash = CryptoManager.generateRandomRoomHash()
        assertEquals(64, roomHash.length)

        val secretAlice = CryptoManager.deriveEcdhRoomSecret(alice.privatePkcs8B64, bob.publicSpkiB64, roomHash)
        val secretBob = CryptoManager.deriveEcdhRoomSecret(bob.privatePkcs8B64, alice.publicSpkiB64, roomHash)
        assertEquals(secretAlice, secretBob)
        assertTrue(secretAlice.startsWith(CryptoManager.ECDH_PREFIX))

        val keyAlice = CryptoManager.deriveAesKey(secretAlice, roomHash)
        val keyBob = CryptoManager.deriveAesKey(secretBob, roomHash)
        val ct = CryptoManager.encryptString("دخول تلقائي مشفّر ⚡🔒", keyAlice)
        assertEquals("دخول تلقائي مشفّر ⚡🔒", CryptoManager.decryptString(ct, keyBob))

        val pin = CryptoManager.generateShortPin()
        assertTrue(pin.matches(Regex("^[1-9][0-9]{3}$")))
    }

    @Test
    fun ecdhP256MatchesWebCryptoVector() {
        // Generated using Node.js Web Crypto API (ECDH P-256 PKCS#8 + SPKI)
        val pkcs8 = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgQFanDFgfYIAEYAqXaXo43Z2Z7oj7OJFa7oI2tdWf2UyhRANCAATUUKPuP0YYPtvGkFfOKw8JZi3sPcWb6QK3VG58K9a9u/ZiSMhGS2vRGFnfUUaCoyitSbN79J7EJStMch07RxGO"
        val peerSpki = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE//jW/QLpW87FCgEhv4VcxwUgtFdN02PszPgsNGPlbdriDUwH1HblvDR/5c7obFE3CJ2b807gMURobRaCtNK59w=="
        val roomHash = "a".repeat(64)
        val secret = CryptoManager.deriveEcdhRoomSecret(pkcs8, peerSpki, roomHash)
        val key = CryptoManager.deriveAesKey(secret, roomHash)
        assertEquals(
            "2109c8e2d01ba987d435545dc7de1649f4f43b54a2dd0eca0257291fa3100147",
            CryptoManager.bytesToHex(key.encoded)
        )
    }

    @Test
    fun normalizeTo32BytesHandlesShortAndSignByte() {
        val short = byteArrayOf(1, 2, 3)
        val padded = CryptoManager.normalizeTo32Bytes(short)
        assertEquals(32, padded.size)
        assertEquals(0, padded[0].toInt())
        assertEquals(3, padded[31].toInt())

        val withSign = ByteArray(33).apply { this[0] = 0; this[32] = 0x7F }
        val trimmed = CryptoManager.normalizeTo32Bytes(withSign)
        assertEquals(32, trimmed.size)
        assertEquals(0x7F, trimmed[31].toInt())
    }

    @Test
    fun dmSecretMatchesEcdhRoomSecretSoBothPhonesShareOneKey() {
        val alice = CryptoManager.generateEcdhKeyPair()
        val bob = CryptoManager.generateEcdhKeyPair()
        val roomHash = CryptoManager.deriveDmRoomHash(
            CryptoManager.derivePhoneHash("+201012345678"),
            CryptoManager.derivePhoneHash("+966551234567")
        )
        val aliceSecret = CryptoManager.deriveEcdhRoomSecret(alice.privatePkcs8B64, bob.publicSpkiB64, roomHash)
        val bobDmBytes = CryptoManager.deriveDmSecret(bob.privatePkcs8B64, alice.publicSpkiB64, roomHash)
        val bobSecret = CryptoManager.ECDH_PREFIX + CryptoManager.encodeBase64(bobDmBytes)
        assertEquals(aliceSecret, bobSecret)
        val ct = CryptoManager.encryptString(
            "رسالة برقم الهاتف 📱🔒",
            CryptoManager.deriveAesKey(aliceSecret, roomHash)
        )
        assertEquals(
            "رسالة برقم الهاتف 📱🔒",
            CryptoManager.decryptString(ct, CryptoManager.deriveAesKey(bobSecret, roomHash))
        )
    }

    @Test
    fun aiPromptBuildersAndLanguageDetection() {
        assertTrue(AiHelper.isMostlyArabic("أهلاً بيك في وصال"))
        assertTrue(!AiHelper.isMostlyArabic("Hello there friend"))
        assertTrue(AiHelper.buildTranslatePrompt("مرحبا", true).contains("الإنجليزية"))
        assertTrue(AiHelper.buildTranslatePrompt("Hello", false).contains("العربية"))
        assertTrue(AiHelper.buildSummaryPrompt("أ: تمام").contains("لخّص"))
        assertTrue(AiHelper.buildReplySuggestPrompt("عامل إيه؟").contains("عامل إيه؟"))
    }

    @Test
    fun localAiSummarizesLongTextExtractive() {
        val long = (1..8).joinToString(" ") { i ->
            "الاجتماع النهارده اتكلم عن إطلاق التطبيق وتجربة المستخدمين والأداء. نقطة رقم $i عن التطبيق."
        } + " هل تم الاتفاق على ميعاد الإطلاق النهائي؟"
        val summary = LocalAi.summarize(long)
        assertTrue(summary.contains("•"))
        assertTrue(summary.length < long.length)
        assertTrue(LocalAi.summarize("تمام").contains("تمام"))
    }

    @Test
    fun localAiRepliesCalculatorAndDictionary() {
        assertEquals("🧮 الناتج: 14", LocalAi.respond("احسب 2 + 3 * 4"))
        assertEquals("🧮 الناتج: 20", LocalAi.respond("(2 + 3) * 4"))
        assertTrue(LocalAi.respond("سلام").contains("أهلاً"))
        assertTrue(LocalAi.calculate("10 / 0") == null)
        assertEquals("Thank you", LocalAi.translate("شكرا", true))
        assertEquals("شكراً", LocalAi.translate("thank you", false))
        assertTrue(LocalAi.suggestReplies("شكرا جزيلا").contains("العفو"))
        assertTrue(LocalAi.rewrite("  hello   world ").startsWith("Hello"))
    }

    @Test
    fun aiLocalFallbackUnderstandsBuiltPrompts() {
        val chat = "أحمد: الاجتماع بكرة الساعة خمسة في المكتب الرئيسي. سارة: تمام هجيب العرض معايا. أحمد: هل أكدت الحجز مع العميل؟ سارة: أيوه أكدته وكل حاجة جاهزة."
        val summary = AiHelper.localFallback(AiHelper.buildSummaryPrompt(chat))
        assertTrue(summary.contains("•"))
        val replies = AiHelper.localFallback(AiHelper.buildReplySuggestPrompt("شكرا يا صاحبي"))
        assertTrue(replies.contains("العفو"))
        val ddg = AiHelper.parseDuckDuckGoStream(
            "data: {\"message\":\"أهلا \"}\n\ndata: {\"message\":\"بيك\"}\n\ndata: [DONE]"
        )
        assertEquals("أهلا بيك", ddg)
    }

    @Test
    fun localAiKnowsItsMakerAndCalculates() {
        assertTrue(LocalAi.respond("مين عملك؟").contains("احمد محمد المطور"))
        assertTrue(LocalAi.respond("مين صانعك").contains("احمد محمد المطور"))
        assertTrue(LocalAi.respond("مين انت؟").contains("احمد محمد المطور"))
        assertEquals("🧮 الناتج: 7", LocalAi.respond("احسب 3 + 4"))
        assertTrue(AiHelper.SYSTEM_PROMPT.contains("احمد محمد المطور"))
    }

    @Test
    fun localAiFriendIntents() {
        assertTrue(LocalAi.respond("أنا زهقان").contains("ازهق"))
        assertTrue(LocalAi.respond("شجعني").contains("خطوة صغيرة"))
        assertTrue(LocalAi.respond("أنا مخنوق").contains("سلامتك"))
        assertTrue(AiHelper.SYSTEM_PROMPT.contains("احمد محمد")) // maker identity, set in the friend persona
    }

    @Test
    fun internetSoundUrlValidationAndMimeDetection() {
        assertTrue(MediaHelper.isHttpsSoundUrl("https://example.com/sound.mp3"))
        assertTrue(MediaHelper.isHttpsSoundUrl("  https://cdn.site.net/a/b.ogg?x=1  "))
        assertTrue(!MediaHelper.isHttpsSoundUrl("http://example.com/sound.mp3"))
        assertTrue(!MediaHelper.isHttpsSoundUrl("sound.mp3"))
        assertTrue(!MediaHelper.isHttpsSoundUrl("https://localhost/s.mp3"))

        assertEquals("audio/mpeg", MediaHelper.soundMimeFor("https://x.com/a.mp3", null))
        assertEquals("audio/ogg", MediaHelper.soundMimeFor("https://x.com/a.oga", null))
        assertEquals("audio/mp4", MediaHelper.soundMimeFor("https://x.com/a.m4a?dl=1", "text/html"))
        assertEquals("audio/wav", MediaHelper.soundMimeFor("https://x.com/a", "audio/wav; charset=binary"))
        assertEquals(null, MediaHelper.soundMimeFor("https://x.com/a.txt", "text/plain"))
    }

    @Test
    fun groupSecretWrappingRoundTripBetweenPhones() {
        val creator = CryptoManager.generateEcdhKeyPair()
        val member = CryptoManager.generateEcdhKeyPair()
        val groupSecret = CryptoManager.generateGroupSecret()
        assertTrue(groupSecret.startsWith(CryptoManager.ECDH_PREFIX))

        // creator wraps the group key for a member with their pairwise DM key
        val dmRoom = CryptoManager.deriveDmRoomHash(
            CryptoManager.derivePhoneHash("+201012345678"),
            CryptoManager.derivePhoneHash("+201112345678")
        )
        val creatorWrapKey = CryptoManager.deriveAesKey(
            CryptoManager.deriveEcdhRoomSecret(creator.privatePkcs8B64, member.publicSpkiB64, dmRoom), dmRoom
        )
        val wrapped = CryptoManager.encryptString(groupSecret, creatorWrapKey)
        val memberWrapKey = CryptoManager.deriveAesKey(
            CryptoManager.deriveEcdhRoomSecret(member.privatePkcs8B64, creator.publicSpkiB64, dmRoom), dmRoom
        )
        assertEquals(groupSecret, CryptoManager.decryptString(wrapped, memberWrapKey))

        // creator self-wrap (for account recovery) also round-trips
        val groupHash = CryptoManager.sha256Hex("wesal:v3:group:test")
        val selfWrapKey = CryptoManager.deriveAesKey(
            CryptoManager.deriveEcdhRoomSecret(creator.privatePkcs8B64, creator.publicSpkiB64, groupHash), groupHash
        )
        val selfWrapped = CryptoManager.encryptString(groupSecret, selfWrapKey)
        assertEquals(groupSecret, CryptoManager.decryptString(selfWrapped, selfWrapKey))

        // and the shared group key encrypts messages for everyone
        val groupRoomHash = CryptoManager.sha256Hex("wesal:v3:group:room")
        val ct = CryptoManager.encryptString("أهلاً بالمجموعة 👥", CryptoManager.deriveAesKey(groupSecret, groupRoomHash))
        assertEquals("أهلاً بالمجموعة 👥", CryptoManager.decryptString(ct, CryptoManager.deriveAesKey(groupSecret, groupRoomHash)))
    }

    @Test
    fun phoneCandidateExtractionAndCountryDetection() {
        assertEquals("+201012345678", CryptoManager.extractPhoneCandidate("01012345678", "20"))
        assertEquals("+201012345678", CryptoManager.extractPhoneCandidate("كلمني على 010 1234 5678 من فضلك", "20"))
        assertEquals("+966551234567", CryptoManager.extractPhoneCandidate("رقمي هو +966 55 123 4567 شكراً", "20"))
        assertEquals(null, CryptoManager.extractPhoneCandidate("مفيش أرقام هنا", "20"))
        assertEquals("20", CryptoManager.dialForCountryIso("EG"))
        assertEquals("20", CryptoManager.dialForCountryIso("eg"))
        assertEquals("966", CryptoManager.dialForCountryIso("SA"))
        assertEquals("1", CryptoManager.dialForCountryIso("US"))
        assertEquals(null, CryptoManager.dialForCountryIso("XX"))
        assertEquals(null, CryptoManager.dialForCountryIso(null))
    }

    @Test
    fun phoneNormalizationHandlesEgyptArabicAndInternational() {
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("01012345678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("010 1234-5678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("1012345678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("201012345678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("+20 101 234 5678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("00201012345678", "20"))
        assertEquals("+201012345678", CryptoManager.normalizePhoneE164("٠١٠١٢٣٤٥٦٧٨", "20"))
        assertEquals("+966551234567", CryptoManager.normalizePhoneE164("0551234567", "966"))
        assertEquals("+966551234567", CryptoManager.normalizePhoneE164("+966 55 123 4567", "20"))
        assertNull(CryptoManager.normalizePhoneE164("12345", "20"))
        assertEquals("+20 101 234 5678", CryptoManager.formatPhonePretty("+201012345678"))
    }

    @Test
    fun authUserAccountHashIsStableAndIndependentOfPhoneOrEmail() {
        val userId = "d2719c10-5a85-4e48-9da1-d0f2a1f32205"
        val expected = CryptoManager.sha256Hex("wesal:v4:auth-user:$userId")
        assertEquals(expected, CryptoManager.deriveAuthUserAccountHash(userId))
        assertEquals(expected, CryptoManager.deriveAuthUserAccountHash(userId.uppercase()))
        assertNotEquals(CryptoManager.derivePhoneHash("+201012345678"), expected)
        assertEquals(64, expected.length)
    }

    @Test(expected = IllegalArgumentException::class)
    fun authUserAccountHashRejectsNonUuidSubjects() {
        CryptoManager.deriveAuthUserAccountHash("somebody@example.com")
    }

    @Test
    fun phoneHashesAndPinBackupMatchNodeVector() {
        val h1 = CryptoManager.derivePhoneHash("+201012345678")
        val h2 = CryptoManager.derivePhoneHash("+966551234567")
        assertEquals("5e1011a08ddacc6514b071366c349cde2889b4e2e2697c00b23e2bd66344d0d8", h1)
        assertEquals("fe87b4d5116ac3c56f7bd7e64fcabc6ada6e2266b7c9cf2b134b42e9a03da3ea", h2)
        assertEquals(
            "eacc4f6069df65e1be0684d24764ff6db53401f4025ac435fcedc3fd544343be",
            CryptoManager.deriveDmRoomHash(h1, h2)
        )
        assertEquals(CryptoManager.deriveDmRoomHash(h1, h2), CryptoManager.deriveDmRoomHash(h2, h1))
        assertEquals(
            "d5d254758e26596e24882aaf4e3c3399e7a37e8e3711e01c1b221a42f526acc3",
            CryptoManager.derivePinVerifierHash(h1, "4829")
        )
        assertEquals(
            "f4a6e0502e8c82d06b2cb5f4880bc3d66789fc8d1ff4ad7a5530ddd81fa52cf8",
            CryptoManager.bytesToHex(CryptoManager.derivePinBackupKey(h1, "4829").encoded)
        )

        val kp = CryptoManager.generateEcdhKeyPair()
        val enc = CryptoManager.encryptPrivateKeyBackup(kp.privatePkcs8B64, h1, "4829")
        assertEquals(kp.privatePkcs8B64, CryptoManager.decryptPrivateKeyBackup(enc, h1, "4829"))
        assertNull(CryptoManager.decryptPrivateKeyBackup(enc, h1, "0000"))
    }
}
