package app.hamama.net

import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * The room socket, modelled as a cold [Flow].
 *
 * Reconnection lives here rather than in the ViewModel so every screen that
 * collects the flow gets the same backoff behaviour. On reconnect we re-join with
 * the last message id we saw, so the user only receives what they missed instead
 * of the whole room again.
 */
class RoomClient(private val api: HamamaApi) {

    sealed interface Event {
        data class Frame(val frame: ServerFrame) : Event
        data class Status(val state: State) : Event
        data object Offline : Event
    }

    enum class State { CONNECTING, OPEN, RECONNECTING }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS) // detects dead mobile connections
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun connect(token: String): Flow<Event> = callbackFlow {
        var lastSeenId: String? = null
        var attempt = 0
        var closed = false
        var socket: WebSocket? = null

        fun open() {
            trySend(Event.Status(if (attempt == 0) State.CONNECTING else State.RECONNECTING))
            val request = Request.Builder().url(api.wsUrl(token)).build()
            socket = client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        attempt = 0
                        current = webSocket
                        trySend(Event.Status(State.OPEN))
                        webSocket.send(api.encode(ClientFrame.Join(afterId = lastSeenId)))
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = runCatching {
                            json.decodeFromString<ServerFrame>(text)
                        }.getOrElse { return }
                        when (frame) {
                            is ServerFrame.NewMessage -> lastSeenId = frame.message.id
                            is ServerFrame.History -> frame.messages.lastOrNull()?.let { lastSeenId = it.id }
                            else -> Unit
                        }
                        trySend(Event.Frame(frame))
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        Log.w(TAG, "socket failure: ${t.javaClass.simpleName}")
                        if (current === webSocket) current = null
                        if (closed) return
                        trySend(Event.Offline)
                        val backoff = min(20_000L, 800L * (1 shl min(attempt, 5)))
                        attempt++
                        // Retry happens by closing this flow's collector loop below.
                        webSocket.cancel()
                        scheduleReconnect(backoff) { if (!closed) open() }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (current === webSocket) current = null
                        if (closed) return
                        trySend(Event.Offline)
                        scheduleReconnect(2_000L) { if (!closed) open() }
                    }
                },
            )
        }

        open()

        awaitClose {
            closed = true
            current = null
            socket?.close(1000, "leaving")
        }
    }

    /**
     * The live socket. Owned here, not by the ViewModel, so reconnection replaces
     * it atomically and a caller holding a stale reference cannot send into a
     * dead connection.
     */
    @Volatile
    private var current: WebSocket? = null

    val isOpen: Boolean
        get() = current != null

    /** Sends are fire-and-forget; returns false when there is no live socket. */
    fun send(frame: ClientFrame): Boolean = current?.send(api.encode(frame)) ?: false

    fun newClientId(): String = UUID.randomUUID().toString()

    private fun scheduleReconnect(delayMs: Long, block: () -> Unit) {
        // A plain Thread keeps the retry independent of the flow's collector
        // cancellation; the `closed` flag guards against work after teardown.
        Thread {
            runCatching { Thread.sleep(delayMs) }
            block()
        }.apply { isDaemon = true }.start()
    }

    private companion object {
        const val TAG = "RoomClient"
        // Kept for symmetry with the web client's jittered backoff (unused here
        // because OkHttp schedules on its own dispatcher).
        const val MAX_BACKOFF_MS = 20_000L
    }
}
