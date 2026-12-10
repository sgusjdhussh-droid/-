package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the offline (Bluetooth) packet format: the signed part must stay
 * stable, relays must be able to decrement the hop counter without breaking
 * the signature, and any tampering must be rejected.
 */
class MeshProtocolTest {

    private fun envelope(
        id: String = "msg-1",
        body: String = "iv:ct",
        ttl: Int = MeshProtocol.DEFAULT_TTL
    ) = MeshEnvelope(
        id = id,
        from = "a".repeat(64),
        to = "b".repeat(64),
        room = "c".repeat(64),
        ts = 1_760_000_000_000L,
        ttl = ttl,
        body = body,
        sig = "sig"
    )

    @Test
    fun canonicalNeverCoversTheHopCounter() {
        val a = envelope(ttl = 4)
        val b = envelope(ttl = 1)
        assertEquals(MeshProtocol.canonical(a), MeshProtocol.canonical(b))
    }

    @Test
    fun canonicalChangesWithEveryProtectedField() {
        val base = MeshProtocol.canonical(envelope())
        assertNotEquals(base, MeshProtocol.canonical(envelope(id = "msg-2")))
        assertNotEquals(base, MeshProtocol.canonical(envelope(body = "iv:other")))
        assertNotEquals(base, MeshProtocol.canonical(envelope().copy(to = "d".repeat(64))))
        assertNotEquals(base, MeshProtocol.canonical(envelope().copy(ts = 1_760_000_000_001L)))
    }

    @Test
    fun signatureRoundTripAndTamperDetection() {
        val keys = CryptoManager.generateEcdhKeyPair()
        val env = envelope()
        val sig = MeshProtocol.sign(keys.privatePkcs8B64, MeshProtocol.canonical(env))
        assertNotNull(sig)
        assertTrue(MeshProtocol.verify(keys.publicSpkiB64, MeshProtocol.canonical(env), sig!!))

        val tampered = env.copy(body = "iv:evil")
        assertFalse(MeshProtocol.verify(keys.publicSpkiB64, MeshProtocol.canonical(tampered), sig))

        // A relay that only lowers the hop counter keeps a valid signature.
        val relayed = env.relayed()
        assertNotNull(relayed)
        assertTrue(MeshProtocol.verify(keys.publicSpkiB64, MeshProtocol.canonical(relayed!!), sig))
    }

    @Test
    fun ttlStopsRelaying() {
        assertNull(envelope(ttl = 1).relayed())
        assertEquals(2, envelope(ttl = 3).relayed()?.ttl)
    }

    @Test
    fun envelopesSurviveJsonRoundTrip() {
        val env = envelope()
        val raw = env.toJsonString()
        val parsed = MeshEnvelope.fromJsonString(raw)
        assertNotNull(parsed)
        assertEquals(env.id, parsed!!.id)
        assertEquals(env.from, parsed.from)
        assertEquals(env.to, parsed.to)
        assertEquals(env.room, parsed.room)
        assertEquals(env.ts, parsed.ts)
        assertEquals(env.ttl, parsed.ttl)
        assertEquals(env.body, parsed.body)
        assertEquals(env.sig, parsed.sig)
    }

    @Test
    fun garbageIsRejectedInsteadOfCrashing() {
        assertNull(MeshEnvelope.fromJsonString("not json"))
        assertNull(MeshEnvelope.fromJsonString("{}"))
        // Wrong protocol version must be ignored, never half-parsed.
        val wrongVersion = envelope().toJson().apply { put("v", MeshProtocol.VERSION + 1) }
        assertNull(MeshEnvelope.fromJson(wrongVersion))
    }

    @Test
    fun expiryUsesThePacketTimestamp() {
        val now = System.currentTimeMillis()
        val stale = envelope().copy(ts = now - MeshProtocol.ENVELOPE_MAX_AGE_MS - 1_000L)
        assertTrue(stale.isExpired(now))
        val fresh = envelope().copy(ts = now)
        assertFalse(fresh.isExpired(now))
        assertTrue(envelope(ttl = MeshProtocol.MAX_TTL).isMine("a".repeat(64)))
    }
}
