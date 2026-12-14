package com.wesal.chat

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/** Small, dependency-free PKCE helper for Supabase's Google OAuth redirect flow. */
internal object GoogleOAuthFlow {
    const val REDIRECT_URI = "wesal://auth/callback"

    data class Pending(val state: String, val verifier: String, val authorizeUrl: String)
    sealed interface Callback {
        data class Code(val code: String) : Callback
        data class Failure(val error: String, val description: String) : Callback
        data object Invalid : Callback
    }

    fun begin(random: SecureRandom = SecureRandom()): Pending {
        val verifier = randomToken(random, 32)
        val state = randomToken(random, 24)
        val challenge = base64Url(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        )
        val url = "${AppConfig.SUPABASE_URL}/auth/v1/authorize" +
            "?provider=google" +
            "&redirect_to=${encode(REDIRECT_URI)}" +
            "&code_challenge=${encode(challenge)}" +
            "&code_challenge_method=s256" +
            "&state=${encode(state)}"
        return Pending(state, verifier, url)
    }

    fun parseCallback(uri: URI?, expectedState: String): Callback {
        if (uri == null || uri.scheme != "wesal" || uri.host != "auth" || uri.path != "/callback") {
            return Callback.Invalid
        }
        val params = parseQuery(uri.rawQuery.orEmpty())
        val returnedState = params["state"]
        if (expectedState.isBlank() || returnedState != expectedState) return Callback.Invalid
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            return Callback.Failure(error, params["error_description"].orEmpty())
        }
        val code = params["code"]?.takeIf { it.isNotBlank() } ?: return Callback.Invalid
        return Callback.Code(code)
    }

    private fun randomToken(random: SecureRandom, bytes: Int): String {
        val value = ByteArray(bytes).also(random::nextBytes)
        return base64Url(value)
    }

    private fun base64Url(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val a = bytes[index++].toInt() and 0xff
            val hasB = index < bytes.size
            val b = if (hasB) bytes[index++].toInt() and 0xff else 0
            val hasC = index < bytes.size
            val c = if (hasC) bytes[index++].toInt() and 0xff else 0
            out.append(alphabet[a ushr 2])
            out.append(alphabet[((a and 0x03) shl 4) or (b ushr 4)])
            if (hasB) out.append(alphabet[((b and 0x0f) shl 2) or (c ushr 6)])
            if (hasC) out.append(alphabet[c and 0x3f])
        }
        return out.toString()
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun parseQuery(query: String): Map<String, String> = query.split('&')
        .mapNotNull { part ->
            if (part.isEmpty()) return@mapNotNull null
            val pieces = part.split('=', limit = 2)
            val key = java.net.URLDecoder.decode(pieces[0], StandardCharsets.UTF_8.name())
            val value = java.net.URLDecoder.decode(pieces.getOrElse(1) { "" }, StandardCharsets.UTF_8.name())
            key to value
        }.toMap()
}
