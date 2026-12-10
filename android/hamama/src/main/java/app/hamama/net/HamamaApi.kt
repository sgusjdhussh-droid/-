package app.hamama.net

import app.hamama.BuildConfig
import app.hamama.data.IdentityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * HTTP half of the client: obtaining an anonymous session and loading the lobby
 * copy. The room itself lives on the WebSocket in [RoomClient].
 */
class HamamaApi(private val identity: IdentityStore) {

    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Ensures we hold a token. Sends the stored secret (if any) so a returning
     * device resolves to the SAME anonymous account; a first launch has none and
     * the server mints one, which we persist immediately.
     */
    suspend fun ensureSession(forceNew: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        try {
            val stored = identity.deviceSecret
            val secret = if (forceNew) identity.newSecret() else stored
            val payload = """{"deviceSecret":${secret?.let { "\"$it\"" } ?: "null"}}"""
            val request = Request.Builder()
                .url("${BuildConfig.API_BASE}/api/session")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("session HTTP ${response.code}"))
                }
                val session = json.decodeFromString<SessionResponse>(text)
                identity.saveSession(session.token, session.user.pseudonym, session.deviceSecret)
                Result.success(session.token)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun lobby(): Result<Lobby> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("${BuildConfig.API_BASE}/api/lobby").get().build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext Result.failure(IOException("lobby HTTP ${response.code}"))
                Result.success(json.decodeFromString<Lobby>(text))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun wsUrl(token: String): String = buildString {
        val base = BuildConfig.API_BASE
        append(
            when {
                base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
                else -> "ws://" + base.removePrefix("http://")
            },
        )
        if (!base.endsWith("/")) append("/")
        append("ws")
        // Native clients CAN set headers, but the token in the query keeps the
        // upgrade path identical to the browser's. TLS protects it in transit.
        append("?token=").append(token)
    }

    fun encode(frame: ClientFrame): String = json.encodeToString(frame)
}
