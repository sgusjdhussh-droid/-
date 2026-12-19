package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URI

class GoogleOAuthFlowTest {
    @Test
    fun beginCreatesPkceAuthorizationAndUniqueState() {
        val first = GoogleOAuthFlow.begin()
        val second = GoogleOAuthFlow.begin()
        assertNotEquals(first.state, second.state)
        assertTrue(first.verifier.length in 43..128)
        assertTrue(first.authorizeUrl.startsWith("${AppConfig.SUPABASE_URL}/auth/v1/authorize?"))
        assertTrue(first.authorizeUrl.contains("provider=google"))
        assertTrue(first.authorizeUrl.contains("code_challenge_method=s256"))
        assertTrue(first.authorizeUrl.contains("redirect_to=wesal%3A%2F%2Fauth%2Fcallback"))
        assertFalse(first.authorizeUrl.contains("client_secret"))
    }

    @Test
    fun callbackRequiresExpectedStateAndReturnsAuthorizationCode() {
        val result = GoogleOAuthFlow.parseCallback(
            URI("wesal://auth/callback?code=abc123&state=state-1"),
            "state-1"
        )
        assertEquals(GoogleOAuthFlow.Callback.Code("abc123"), result)
        assertEquals(
            GoogleOAuthFlow.Callback.Invalid,
            GoogleOAuthFlow.parseCallback(URI("wesal://auth/callback?code=abc123&state=wrong"), "state-1")
        )
        assertEquals(
            GoogleOAuthFlow.Callback.Invalid,
            GoogleOAuthFlow.parseCallback(URI("https://example.test/auth/callback?code=abc123&state=state-1"), "state-1")
        )
    }

    @Test
    fun callbackReturnsProviderErrorOnlyAfterStateCheck() {
        val expected = GoogleOAuthFlow.Callback.Failure("access_denied", "cancelled")
        assertEquals(
            expected,
            GoogleOAuthFlow.parseCallback(
                URI("wesal://auth/callback?error=access_denied&error_description=cancelled&state=state-1"),
                "state-1"
            )
        )
        assertEquals(
            GoogleOAuthFlow.Callback.Invalid,
            GoogleOAuthFlow.parseCallback(URI("wesal://auth/callback?error=access_denied&state=wrong"), "state-1")
        )
    }
}
