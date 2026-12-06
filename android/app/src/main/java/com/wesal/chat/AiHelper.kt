package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Wesal AI — free by default (Pollinations, no key), optionally the user's own
 * free Gemini/Groq/OpenAI key. The AI NEVER reads chats on its own: it only
 * processes text the user explicitly types, pastes, or confirms to summarize.
 */
object AiHelper {

    const val PROVIDER_POLLINATIONS = "pollinations"
    const val PROVIDER_GEMINI = "gemini"
    const val PROVIDER_GROQ = "groq"
    const val PROVIDER_OPENAI = "openai"

    const val SYSTEM_PROMPT =
        "أنت «مساعد وصال» الذكي داخل تطبيق محادثات. رد بنفس لغة المستخدم (وبلهجة مصرية ودودة لو بيكتب مصري)، باختصار مفيد وبدون مقدمات طويلة."

    fun buildTranslatePrompt(text: String, toEnglish: Boolean): String =
        if (toEnglish) "ترجم النص التالي إلى الإنجليزية ترجمة طبيعية، وأعد الترجمة فقط بدون شرح:\n\n$text"
        else "ترجم النص التالي إلى العربية ترجمة طبيعية، وأعد الترجمة فقط بدون شرح:\n\n$text"

    fun buildRewritePrompt(text: String): String =
        "أعد صياغة النص التالي بشكل أجمل وأوضح مع الحفاظ على نفس اللغة والمعنى، وأعد النص المُعاد صياغته فقط:\n\n$text"

    fun buildSummaryPrompt(conversation: String): String =
        "لخّص المحادثة التالية في نقاط قصيرة: أهم المواضيع، أي قرارات أو اتفاقات، وأي أسئلة لسه محتاجة رد. رد بالعربية.\n\n$conversation"

    fun buildReplySuggestPrompt(incoming: String): String =
        "وصلتني الرسالة دي: «$incoming»\nاقترح 3 ردود مناسبة وطبيعية (من سطر واحد)، مرقّمة، بنفس لغة الرسالة."

    fun isMostlyArabic(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        val arabic = letters.count { it.code in 0x0600..0x06FF }
        return arabic > letters.length / 2
    }

    /** Sends a single user prompt to the configured provider. Blocking network on IO. */
    suspend fun ask(store: LocalStore, userPrompt: String): ApiResult<String> =
        withContext(Dispatchers.IO) {
            val provider = store.getAiProvider()
            val key = store.getAiApiKey()
            try {
                val text = when (provider) {
                    PROVIDER_GEMINI -> askGemini(userPrompt, key)
                    PROVIDER_GROQ -> askOpenAiCompatible(
                        "https://api.groq.com/openai/v1/chat/completions",
                        key, "llama-3.3-70b-versatile", userPrompt
                    )
                    PROVIDER_OPENAI -> askOpenAiCompatible(
                        "https://api.openai.com/v1/chat/completions",
                        key, "gpt-4o-mini", userPrompt
                    )
                    else -> askPollinations(userPrompt)
                }
                val clean = text.trim()
                if (clean.isBlank()) ApiResult.Error("ai_empty", "وصل رد فاضي من خدمة الذكاء — جرب تاني")
                else ApiResult.Success(clean)
            } catch (e: Throwable) {
                ApiResult.Error("ai_error", mapAiError(e, provider))
            }
        }

    private fun mapAiError(e: Throwable, provider: String): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("401") || msg.contains("403") ->
                "مفتاح الـ API غير صحيح أو منتهي — راجعه من إعدادات وصال AI"
            msg.contains("429") -> "الخدمة مشغولة دلوقتي (حد مجاني) — استنى شوية وجرب تاني"
            msg.contains("timeout", ignoreCase = true) || msg.contains("Unable to resolve") ->
                "تعذر الاتصال بخدمة الذكاء — اتأكد من الإنترنت"
            provider != PROVIDER_POLLINATIONS && msg.contains("key_missing") ->
                "حط مفتاح API الأول من إعدادات وصال AI، أو ارجع للوضع المجاني"
            else -> "حصلت مشكلة مع خدمة الذكاء: ${msg.take(120)}"
        }
    }

    private fun httpPostJson(url: String, body: JSONObject, headers: Map<String, String> = emptyMap()): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw RuntimeException("HTTP $code: ${text.take(160)}")
            return text
        } finally {
            conn?.disconnect()
        }
    }

    /** Free, no key: Pollinations text API (OpenAI-style messages). */
    private fun askPollinations(userPrompt: String): String {
        val body = JSONObject().apply {
            put("model", "openai")
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }
        val raw = try {
            httpPostJson("https://text.pollinations.ai/", body)
        } catch (e: Throwable) {
            // GET fallback
            val q = URLEncoder.encode("$SYSTEM_PROMPT\n\n$userPrompt", "UTF-8")
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("https://text.pollinations.ai/$q").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 45_000
                }
                if (conn.responseCode !in 200..299) throw e
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn?.disconnect()
            }
        }
        return extractOpenAiText(raw)
    }

    private fun askGemini(userPrompt: String, key: String): String {
        if (key.isBlank()) throw RuntimeException("key_missing")
        val body = JSONObject().apply {
            put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT))))
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))))
        }
        val raw = httpPostJson(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$key",
            body
        )
        val root = JSONObject(raw)
        val candidates = root.optJSONArray("candidates") ?: throw RuntimeException("رد غير متوقع من Gemini")
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: throw RuntimeException("رد غير متوقع من Gemini")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
        return sb.toString()
    }

    private fun askOpenAiCompatible(url: String, key: String, model: String, userPrompt: String): String {
        if (key.isBlank()) throw RuntimeException("key_missing")
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }
        val raw = httpPostJson(url, body, mapOf("Authorization" to "Bearer $key"))
        return extractOpenAiText(raw)
    }

    private fun extractOpenAiText(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return trimmed
        return try {
            val root = JSONObject(trimmed)
            root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?.optString("content", "")?.ifBlank { trimmed } ?: trimmed
        } catch (_: Throwable) {
            trimmed
        }
    }
}
