package com.wesal.chat

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * One encrypted, signed message packet that travels phone-to-phone over
 * Bluetooth. Nothing in here needs a server, a network or a data package.
 *
 * Layout (short keys keep packets small on the radio):
 *   v   protocol version
 *   id  message id (same as the chat message clientMsgId, used for receipts)
 *   f   sender phone-hash (SHA-256 of the sender's phone number)
 *   t   recipient phone-hash
 *   r   room hash (the DM room both phones already share)
 *   ts  created-at millis
 *   ttl remaining hops (a relay decrements it; it is NOT covered by the signature)
 *   b   AES-256-GCM ciphertext of the payload (same format as the online app)
 *   s   ECDSA P-256 signature over the whole packet except ttl
 */
data class MeshEnvelope(
    val id: String,
    val from: String,
    val to: String,
    val room: String,
    val ts: Long,
    val ttl: Int,
    val body: String,
    val sig: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("v", MeshProtocol.VERSION)
        put("id", id)
        put("f", from)
        put("t", to)
        put("r", room)
        put("ts", ts)
        put("ttl", ttl)
        put("b", body)
        put("s", sig)
    }

    fun toJsonString(): String = toJson().toString()

    /** Copy used when a phone relays this packet for somebody else. */
    fun relayed(): MeshEnvelope? {
        if (ttl <= 1) return null
        return copy(ttl = ttl - 1)
    }

    fun isFor(phoneHash: String): Boolean = phoneHash.isNotBlank() && to == phoneHash

    fun isMine(phoneHash: String): Boolean = phoneHash.isNotBlank() && from == phoneHash

    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        ts <= 0L || now - ts > MeshProtocol.ENVELOPE_MAX_AGE_MS

    companion object {
        fun fromJson(o: JSONObject): MeshEnvelope? {
            if (o.optInt("v", 0) != MeshProtocol.VERSION) return null
            val id = o.optString("id", "")
            val from = o.optString("f", "")
            val to = o.optString("t", "")
            val room = o.optString("r", "")
            val body = o.optString("b", "")
            val sig = o.optString("s", "")
            if (id.isBlank() || from.isBlank() || to.isBlank() || room.isBlank()) return null
            if (body.isBlank() || sig.isBlank()) return null
            return MeshEnvelope(
                id = id,
                from = from,
                to = to,
                room = room,
                ts = o.optLong("ts", 0L),
                ttl = o.optInt("ttl", 0).coerceIn(0, MeshProtocol.MAX_TTL),
                body = body,
                sig = sig
            )
        }

        fun fromJsonString(raw: String): MeshEnvelope? = try {
            fromJson(JSONObject(raw))
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Builds and opens [MeshEnvelope]s using the exact same ECDH + AES-256-GCM
 * material the online app already uses for a phone-number DM, so an offline
 * message is protected identically to an online one.
 *
 * Both phones can derive the room secret on their own:
 *   phone A: ECDH(A.priv, B.pub, roomHash)
 *   phone B: ECDH(B.priv, A.pub, roomHash)
 * Relays in the middle only ever see ciphertext, and they cannot forge a
 * packet because it is signed with the sender's identity key.
 */
object MeshProtocol {

    const val VERSION = 1
    const val DEFAULT_TTL = 4
    const val MAX_TTL = 8
    const val MAX_TEXT_CHARS = 2000
    const val ENVELOPE_MAX_AGE_MS = 72L * 60L * 60L * 1000L
    private const val SIG_ALG = "SHA256withECDSA"

    /** Bytes covered by the signature (ttl is left out so relays can hop it). */
    fun canonical(env: MeshEnvelope): String = buildString {
        append("wesal-mesh|").append(VERSION)
        append('|').append(env.id)
        append('|').append(env.from)
        append('|').append(env.to)
        append('|').append(env.room)
        append('|').append(env.ts)
        append('|').append(env.body)
    }

    fun sign(privatePkcs8B64: String, data: String): String? = try {
        val kf = KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(CryptoManager.decodeBase64(privatePkcs8B64)))
        val signer = Signature.getInstance(SIG_ALG)
        signer.initSign(priv)
        signer.update(data.toByteArray(StandardCharsets.UTF_8))
        CryptoManager.encodeBase64(signer.sign())
    } catch (_: Throwable) {
        null
    }

    fun verify(publicSpkiB64: String, data: String, signatureB64: String): Boolean = try {
        val kf = KeyFactory.getInstance("EC")
        val pub = kf.generatePublic(X509EncodedKeySpec(CryptoManager.decodeBase64(publicSpkiB64)))
        val verifier = Signature.getInstance(SIG_ALG)
        verifier.initVerify(pub)
        verifier.update(data.toByteArray(StandardCharsets.UTF_8))
        verifier.verify(CryptoManager.decodeBase64(signatureB64))
    } catch (_: Throwable) {
        false
    }

    /** AES key shared by the two phones of a DM room (null when the room is not a phone DM). */
    fun roomKey(store: LocalStore, room: SavedRoom): javax.crypto.spec.SecretKeySpec? {
        if (room.isGroup) return null
        if (room.partnerPhoneHash.isBlank() || room.partnerPubSpki.isBlank()) return null
        return try {
            val priv = store.getOrCreateIdentityEcdhPair().privatePkcs8B64
            val secret = CryptoManager.deriveEcdhRoomSecret(priv, room.partnerPubSpki, room.roomHash)
            CryptoManager.deriveAesKey(secret, room.roomHash)
        } catch (_: Throwable) {
            null
        }
    }

    /** Text payload the receiving app turns back into a chat bubble. */
    fun textPayload(store: LocalStore, text: String): String = JSONObject().apply {
        put("k", "text")
        put("t", text.take(MAX_TEXT_CHARS))
        put("nm", store.getDisplayName().ifBlank { "صديق على وصال" })
        put("pn", store.getMyPhoneE164())
        put("ts", System.currentTimeMillis())
    }.toString()

    /** Wraps an already-encoded payload (the same JSON the online path uploads). */
    fun seal(store: LocalStore, room: SavedRoom, payloadJson: String, messageId: String): MeshEnvelope? {
        val myHash = store.getMyPhoneHash()
        val peerHash = room.partnerPhoneHash
        if (myHash.isBlank() || peerHash.isBlank() || room.isGroup) return null
        val key = roomKey(store, room) ?: return null
        val myPub = store.getOrCreateIdentityEcdhPair().publicSpkiB64
        if (myPub.isBlank()) return null
        val body = try {
            CryptoManager.encryptString(payloadJson, key)
        } catch (_: Throwable) {
            return null
        }
        // Refuse payloads that would need a huge radio frame (media needs internet).
        if (body.length > 24_000) return null
        var env = MeshEnvelope(
            id = messageId,
            from = myHash,
            to = peerHash,
            room = room.roomHash,
            ts = System.currentTimeMillis(),
            ttl = DEFAULT_TTL,
            body = body,
            sig = ""
        )
        val sig = sign(store.getOrCreateIdentityEcdhPair().privatePkcs8B64, canonical(env)) ?: return null
        env = env.copy(sig = sig)
        return env
    }

    /** Verifies + decrypts an envelope addressed to this phone. Returns the room and payload. */
    fun open(store: LocalStore, env: MeshEnvelope): Pair<SavedRoom, JSONObject>? {
        val myHash = store.getMyPhoneHash()
        if (!env.isFor(myHash)) return null
        if (env.isExpired()) return null
        if (env.ttl <= 0) return null
        val room = store.getRoom(env.room) ?: return null
        if (room.isGroup) return null
        if (room.partnerPhoneHash != env.from) return null
        if (room.partnerPubSpki.isBlank()) return null
        // Signature check first: relays must not be able to inject or edit packets.
        if (!verify(room.partnerPubSpki, canonical(env), env.sig)) return null
        val key = roomKey(store, room) ?: return null
        val plain = CryptoManager.decryptString(env.body, key) ?: return null
        val payload = try {
            JSONObject(plain)
        } catch (_: Throwable) {
            return null
        }
        return room to payload
    }

    /** Converts a decrypted payload into a local chat message. */
    fun toChatMessage(env: MeshEnvelope, payload: JSONObject): ChatMessage? {
        val type = payload.optString("k", "text")
        val text = payload.optString("t", "")
        if (type != "text" || text.isBlank()) return null
        return ChatMessage(
            // Negative ids keep offline messages away from the server id space;
            // the chat list orders by createdAtMs anyway.
            id = -Math.abs(env.ts),
            rev = 0L,
            clientMsgId = env.id,
            senderDeviceId = "mesh:${env.from.take(12)}",
            msgType = "text",
            text = text,
            createdAtMs = if (env.ts > 0L) env.ts else System.currentTimeMillis(),
            sendState = SendState.SENT
        )
    }
}
