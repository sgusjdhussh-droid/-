package com.wesal.chat

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Real Egyptian neural voices (Microsoft Edge read-aloud: ar-EG Salma /
 * Shakir) synthesized straight from the phone, using the same protocol
 * the Edge browser uses.
 *
 * Why on-device: the read-aloud endpoint rejects datacenter IPs (our
 * server got HTTP 403), while residential device IPs are accepted —
 * exactly how every Edge-TTS client app works. MP3 bytes come back;
 * nothing about the text leaves the normal HTTPS/WSS channel.
 */
object EdgeTts {

    private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Sec-MS-GEC token: SHA-256 of Windows-epoch ticks (300 s grain) + token. */
    private fun gec(): String {
        var ticks = System.currentTimeMillis() / 1000 + 11644473600L
        ticks -= ticks % 300
        ticks *= 10_000_000L
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((ticks.toString() + TOKEN).toByteArray(Charsets.US_ASCII))
        return digest.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    }

    private fun voiceFor(style: Int): Pair<String, String> = when (style) {
        1 -> "ar-EG-SalmaNeural" to "0%"
        2 -> "ar-EG-ShakirNeural" to "-12%"
        else -> "ar-EG-ShakirNeural" to "0%"
    }

    @Volatile
    var lastFailure: String? = null
        private set

    /** Synthesizes [text] into MP3 bytes, or null on any failure. */
    suspend fun synthesize(text: String, voiceStyle: Int): ByteArray? {
        val clean = text.trim().take(600)
        if (clean.length < 2) return null
        return withTimeoutOrNull(28_000L) {
            suspendCancellableCoroutine { cont ->
                val (voice, pitch) = voiceFor(voiceStyle)
                val connId = UUID.randomUUID().toString().replace("-", "")
                val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                    "?TrustedClientToken=$TOKEN&Sec-MS-GEC=${gec()}" +
                    "&Sec-MS-GEC-Version=1-143.0.3650.12&ConnectionId=$connId"
                val request = Request.Builder().url(url)
                    .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
                            "Chrome/143.0.3650.12 Mobile Safari/537.36 Edg/143.0.3650.12"
                    )
                    .header("Pragma", "no-cache")
                    .header("Cache-Control", "no-cache")
                    .build()
                val audio = java.io.ByteArrayOutputStream()
                var finished = false
                fun finish(bytes: ByteArray?) {
                    if (finished) return
                    finished = true
                    if (cont.isActive) cont.resume(bytes)
                }
                val ws = client.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val reqId = UUID.randomUUID().toString().replace("-", "")
                        val date = java.text.SimpleDateFormat(
                            "EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US
                        ).apply {
                            timeZone = java.util.TimeZone.getTimeZone("GMT")
                        }.format(java.util.Date())
                        webSocket.send(
                            "X-Timestamp:$date\r\n" +
                                "Content-Type:application/json; charset=utf-8\r\n" +
                                "Path:speech.config\r\n\r\n" +
                                """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                        )
                        val escaped = clean
                            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='ar-EG'>" +
                            "<voice name='$voice'><prosody pitch='$pitch' rate='0%'>$escaped</prosody></voice></speak>"
                        webSocket.send(
                            "X-RequestId:$reqId\r\n" +
                                "Content-Type:application/ssml+xml\r\n" +
                                "X-Timestamp:${date}Z\r\n" +
                                "Path:ssml\r\n\r\n" + ssml
                        )
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("Path:turn.end")) {
                            try { webSocket.close(1000, null) } catch (_: Throwable) {}
                            val bytes = audio.toByteArray()
                            finish(if (bytes.size > 500) bytes else null)
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        val raw = bytes.toByteArray()
                        if (raw.size <= 2) return
                        val headerLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                        if (raw.size <= 2 + headerLen) return
                        val header = String(raw, 2, headerLen, Charsets.UTF_8)
                        if (header.contains("Path:audio")) {
                            audio.write(raw, 2 + headerLen, raw.size - 2 - headerLen)
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        lastFailure = (response?.code?.let { "HTTP $it " } ?: "") +
                            (t.message ?: t.javaClass.simpleName)
                        finish(null)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        val bytes = audio.toByteArray()
                        finish(if (bytes.size > 500) bytes else null)
                    }
                })
                cont.invokeOnCancellation {
                    try { ws.cancel() } catch (_: Throwable) {}
                }
            }
        }
    }
}
