package com.wesal.chat

import org.junit.Assert.*
import org.junit.Test

class SupabaseScheduleRpcContractTest {
    @Test fun requestUsesTheEightArgumentAuthenticatedRpcContract() {
        val body = SupabaseApi.buildScheduleMessageBody(
            "room", "device-account", "client-id", "text", "cipher", 123456L,
            "phone-hash", "auth-token-hash"
        )
        assertEquals(setOf(
            "p_room_hash", "p_device_id", "p_phone_hash", "p_auth_token_hash",
            "p_client_msg_id", "p_msg_type", "p_payload_enc", "p_send_at_ms"
        ), body.keys().asSequence().toSet())
        assertEquals("phone-hash", body.getString("p_phone_hash"))
        assertEquals("auth-token-hash", body.getString("p_auth_token_hash"))
        assertEquals(123456L, body.getLong("p_send_at_ms"))
    }

    @Test fun missingCredentialsAreRejected() {
        assertFalse(SupabaseApi.hasScheduleCredentials("", "token"))
        assertFalse(SupabaseApi.hasScheduleCredentials("phone", "  "))
        assertFalse(SupabaseApi.hasScheduleCredentials(" ", " "))
    }

    @Test fun nonblankCredentialsAreAccepted() {
        assertTrue(SupabaseApi.hasScheduleCredentials("phone", "token"))
    }
}
