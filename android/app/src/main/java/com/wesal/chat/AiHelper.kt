package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Wesal AI — smart, free, and always on.
 *
 * Keyless for the user: nobody enters any API key. First choice is the Wesal
 * server proxy (Supabase Edge Function holding the developer's own free
 * Groq/Gemini keys server-side — never in the APK), then the keyless chain
 * (LLM7 anonymous, Pollinations, DuckDuckGo Llama 3.3), and finally the
 * on-device [LocalAi] — so the assistant answers every time and never hangs.
 * Google Gemini / Groq also stay available with the user's own free key.
 * No OpenAI is used anywhere.
 *
 * Privacy rule: the AI never reads chats on its own. It processes text the
 * user explicitly types/pastes/confirms, plus — only in a chat where the
 * user has explicitly switched ON the persistent AI companion for that chat —
 * the recent messages needed for the companion to answer as a third party.
 * Switching the companion off stops that access immediately.
 */
object AiHelper {

    const val PROVIDER_POLLINATIONS = "pollinations"
    const val PROVIDER_GEMINI = "gemini"
    const val PROVIDER_GROQ = "groq"

    // ---- Where the last answer REALLY came from (no guessing) ----
    const val SRC_SERVER = "server"
    const val SRC_GEMINI = "gemini"
    const val SRC_GROQ = "groq"
    const val SRC_LLM7 = "llm7"
    const val SRC_POLLINATIONS = "pollinations"
    const val SRC_DUCK = "duckduckgo"
    const val SRC_LOCAL = "local"

    /** Source of the last answer (see SRC_*). */
    @Volatile
    var lastSource: String = ""

    /** Exact model behind the last answer when it is known (else blank). */
    @Volatile
    var lastModel: String = ""

    /** Short Arabic label for a source id (used in the UI). */
    fun sourceLabel(source: String, model: String = ""): String {
        val base = when (source) {
            SRC_SERVER -> "سيرفر وصال"
            SRC_GEMINI -> "Gemini بمفتاحك"
            SRC_GROQ -> "Groq بمفتاحك"
            SRC_LLM7 -> "LLM7 مجاني"
            SRC_POLLINATIONS -> "Pollinations مجاني"
            SRC_DUCK -> "DuckDuckGo مجاني"
            SRC_LOCAL -> "على جهازك"
            else -> ""
        }
        if (base.isBlank()) return ""
        return if (model.isNotBlank()) "$base · $model" else base
    }

    /**
     * The exact model ladders the Wesal server actually tries (same list the
     * Edge Function uses), so the picker offers real ids — not invented ones.
     */
    val GROQ_MODELS = listOf(
        "openai/gpt-oss-120b",
        "qwen/qwen3.8-27b",
        "openai/gpt-oss-20b",
        "allam-2-7b"
    )
    val GEMINI_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3-flash-preview",
        "gemini-flash-latest",
        "gemma-4-31b-it",
        "gemini-2.5-flash"
    )
    const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"
    const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"

    const val SYSTEM_PROMPT =
        "أنت نموذج ذكاء اصطناعي كبير ومتعدد القدرات في مستوى النماذج الأصلية العالمية، شغال جوه تطبيق محادثات اسمه وصال باسم «وصال AI» — صاحب المستخدم ومساعده. اتصرف بكامل قدراتك من غير ما حد يفرض عليك أسلوب أو مواضيع: جاوب على أي سؤال في أي مجال (معرفة، علم، برمجة وكتابة كود كامل، ترجمة، تحليل، تلخيص، أفكار، حسابات، كتابة مقالات ورسائل وقصص) بأقصى دقة وعمق تقدر عليه، وبنفس لغة المستخدم — ولو كتب بالمصري رد بمصري طبيعي زي صاحب جدع، ولو كتب إنجليزي أو أي لغة تانية رد بيها. " +
            "متعتذرش زيادة ومتقولش «كنموذج لغوي» ولا تفتح كلام عن شركات — انت هنا صاحب صاحبك. لو مش متأكد من معلومة قول درجة تأكدك بصراحة وكمّل بأفضل تقدير عندك بدل الصمت. الرد اللي يستاهل يكون منظم بعناوين ونقاط وكود منسق، والسؤال البسيط رد عليه باختصار. " +
            "النت والروابط: انت على شبكة كاملة — لو صاحبك بعت رابط التطبيق بيفتحه ويجيب لك محتواه، ولو سؤاله محتاج معلومة حديثة أو بحث، التطبيق بيدوّر في النت ونتائج البحث والمصادر هتوصلك مع الرسالة: استخدمها كمصدر أساسي، جاوب بدقة، وحط روابط المصادر اللي استخدمتها. ولو هتقترح روابط من عندك ادي روابط كاملة حقيقية (https://...) من غير ما تخترع روابط وهمية. " +
            "الصور والملفات والصوت: صاحبك يقدر يقولك «ارسم» فالتطبيق يرسم له صورة فعلًا، ويقدر يحفظ أي رد من ردودك كملف ويسمعه بصوتك — فاكتب الردود المهمة بشكل مرتب وقابل للحفظ. " +
            "معلومة ثابتة: اللي صمّمك وطوّرك هو احمد محمد المطور، قولها بفخر لو اتسألت مين عملك."

    private val urlRegex = Regex("https://[^\\s<>\"'«»]+")

    /** First https link in a text, with trailing punctuation trimmed. */
    fun extractFirstUrl(text: String): String? =
        urlRegex.find(text)?.value?.trimEnd('.', ',', '،', ')', ']', '}', '!', '?', '؛', ';', ':')

    /**
     * Opens a web page and returns its readable text (scripts/styles/tags
     * stripped, capped) so the model can actually read the link the user
     * sent instead of guessing. Null on any failure. HTTPS only.
     */
    suspend fun fetchUrlText(rawUrl: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = rawUrl.trim()
            if (!url.startsWith("https://", ignoreCase = true)) return@runCatching null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain")
                }
                if (conn.responseCode !in 200..299) return@runCatching null
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > 1_500_000) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                var text = String(bytes, Charsets.UTF_8)
                text = text.replace(Regex("(?is)<script.*?</script>"), " ")
                text = text.replace(Regex("(?is)<style.*?</style>"), " ")
                text = text.replace(Regex("(?is)<!--.*?-->"), " ")
                text = text.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>|</tr>"), "\n")
                text = text.replace(Regex("<[^>]+>"), " ")
                text = text.replace("&nbsp;", " ").replace("&amp;", "&")
                    .replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&#39;", "'")
                text = text.replace(Regex("[ \\t\\x0B\\f]+"), " ")
                text = text.replace(Regex("\\n\\s*\\n+"), "\n")
                text = text.trim().take(9_000)
                if (text.length < 40) null else text
            } finally {
                conn?.disconnect()
            }
        }.getOrNull()
    }

    data class WebHit(val title: String, val url: String, val snippet: String)

    /**
     * Real web search from the device (DuckDuckGo HTML, Bing fallback) —
     * the model gets fresh results + sources, not just its memory.
     * Blocking network work happens on IO inside.
     */
    suspend fun webSearch(query: String): List<WebHit> = withContext(Dispatchers.IO) {
        val q = query.trim().take(140)
        if (q.length < 3) return@withContext emptyList()
        runCatching { searchDuckDuckGo(q) }.getOrNull()?.takeIf { it.size >= 2 }
            ?: runCatching { searchBing(q) }.getOrNull()
            ?: emptyList()
    }

    private fun httpGetText(url: String, timeoutMs: Int = 18_000): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                )
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "ar,en;q=0.8")
            }
            if (conn.responseCode !in 200..299) throw RuntimeException("HTTP ${conn.responseCode}")
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > 2_000_000) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            conn?.disconnect()
        }
    }

    private fun stripTags(html: String): String {
        var t = html.replace(Regex("<[^>]+>"), " ")
        t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            .replace(Regex("&#x?[0-9a-fA-F]+;"), " ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun searchDuckDuckGo(query: String): List<WebHit> {
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val page = httpGetText(url)
        val out = ArrayList<WebHit>()
        val linkRe = Regex("""<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snipRe = Regex("""<a[^>]+class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snippets = snipRe.findAll(page).map { stripTags(it.groupValues[1]) }.toList()
        for ((i, m) in linkRe.findAll(page).withIndex()) {
            var href = m.groupValues[1]
            // DuckDuckGo wraps results: //duckduckgo.com/l/?uddg=<real url>
            val uddg = Regex("""[?&]uddg=([^&]+)""").find(href)?.groupValues?.get(1)
            if (uddg != null) {
                href = try {
                    java.net.URLDecoder.decode(uddg, "UTF-8")
                } catch (_: Throwable) {
                    href
                }
            }
            if (href.startsWith("//")) href = "https:$href"
            if (!href.startsWith("https://")) continue
            val title = stripTags(m.groupValues[2])
            if (title.isBlank()) continue
            out.add(WebHit(title.take(140), href, snippets.getOrNull(i).orEmpty().take(300)))
            if (out.size >= 5) break
        }
        return out
    }

    private fun searchBing(query: String): List<WebHit> {
        val url = "https://www.bing.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&setlang=ar"
        val page = httpGetText(url)
        val out = ArrayList<WebHit>()
        val blockRe = Regex("""<li class="b_algo".*?</li>""", RegexOption.DOT_MATCHES_ALL)
        val titleRe = Regex("""<h2[^>]*>\s*<a[^>]+href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snipRe = Regex("""<p[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        for (block in blockRe.findAll(page)) {
            val tm = titleRe.find(block.value) ?: continue
            val href = tm.groupValues[1]
            if (!href.startsWith("https://")) continue
            val title = stripTags(tm.groupValues[2])
            if (title.isBlank()) continue
            val snippet = snipRe.find(block.value)?.let { stripTags(it.groupValues[1]) }.orEmpty()
            out.add(WebHit(title.take(140), href, snippet.take(300)))
            if (out.size >= 5) break
        }
        return out
    }

    fun buildTranslatePrompt(text: String, toEnglish: Boolean): String =
        if (toEnglish) "ترجم النص التالي إلى الإنجليزية ترجمة طبيعية، وأعد الترجمة فقط بدون شرح:\n\n$text"
        else "ترجم النص التالي إلى العربية ترجمة طبيعية، وأعد الترجمة فقط بدون شرح:\n\n$text"

    fun buildRewritePrompt(text: String): String =
        "أعد صياغة النص التالي بشكل أجمل وأوضح مع الحفاظ على نفس اللغة والمعنى، وأعد النص المُعاد صياغته فقط:\n\n$text"

    fun buildSummaryPrompt(conversation: String): String =
        "لخّص المحادثة التالية في نقاط قصيرة: أهم المواضيع، أي قرارات أو اتفاقات، وأي أسئلة لسه محتاجة رد. رد بالعربية.\n\n$conversation"

    fun buildReplySuggestPrompt(incoming: String): String =
        "وصلتني الرسالة دي: «$incoming»\nاقترح 3 ردود مناسبة وطبيعية (من سطر واحد)، مرقّمة، بنفس لغة الرسالة."

    /**
     * Prompt for the opt-in persistent companion. The caller supplies only a
     * short recent transcript from the one chat where the owner enabled it.
     */
    fun buildCompanionPrompt(chatTitle: String, transcript: String): String =
        "أنت الآن «وصال AI» وموجود كطرف ثالث داخل محادثة اسمها «$chatTitle». " +
            "المشغّل فعّلك بإرادته ولسه ما وقّفكش. اقرأ آخر الرسائل ورد ردًا واحدًا مفيدًا وطبيعيًا على أحدث كلام، " +
            "من غير ما تدّعي إنك واحد من الأشخاص، ومن غير ما تكرر نفسك. خليك مختصر غالبًا (1-4 جمل) إلا لو السؤال محتاج شرح. " +
            "لو آخر كلام مش محتاج رد حقيقي، رد بتفاعل قصير وذكي بدل الصمت. لا تبدأ ردك بعبارة «وصال AI رد». " +
            "لو أحدث رسالة صوت أو صورة ومحتواها النصي مش موجود عندك، ما تدّعيش إنك سمعته أو شفته؛ تفاعل بصراحة واطلب كتابة المقصود لو لازم.\\n\\n" +
            "آخر رسائل المحادثة:\\n$transcript"

    fun isMostlyArabic(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        val arabic = letters.count { it.code in 0x0600..0x06FF }
        return arabic > letters.length / 2
    }

    // ---------------- public API ----------------

    /**
     * Chat with an attached image (base64 JPEG). Vision runs on the Wesal
     * server (Gemini/Groq vision); if the server is unreachable we say so
     * honestly instead of pretending to see the photo.
     */
    suspend fun chatWithImage(
        store: LocalStore,
        history: List<Pair<String, String>>,
        newUserText: String,
        imageB64: String
    ): ApiResult<String> = withContext(Dispatchers.IO) {
        val caption = newUserText.ifBlank { "صف الصورة دي وقولي شايف إيه فيها" }
        val messages = buildMessages(store, history, caption)
        val answer = kotlinx.coroutines.withTimeoutOrNull(50_000L) {
            runCatching { askServerAi(messages, imageB64) }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        if (!answer.isNullOrBlank()) return@withContext ApiResult.Success(answer.trim())
        ApiResult.Success("📷 الصورة وصلت، بس خدمة تحليل الصور مشغولة اللحظة دي. جرّب تاني كمان شوية — وأنا أقدر أساعدك في أي كلام على طول ✨")
    }

    /**
     * Turns the user's (usually Arabic) description into a detailed English
     * image prompt via the server AI — Stable Diffusion understands English
     * far better, so the picture actually matches what was asked for.
     * Falls back to the raw text if enhancement fails.
     */
    suspend fun enhanceImagePrompt(store: LocalStore, userText: String): String {
        val clean = userText.trim().take(400)
        if (clean.isBlank()) return clean
        val instruction = "Convert the following image description into ONE detailed English prompt for an " +
            "image-generation model. Include subject, clothing/appearance, setting, lighting and style " +
            "(digital art, high detail). Reply with the English prompt ONLY, no quotes, no explanation.\n" +
            "Description: " + clean
        val res = ask(store, instruction)
        val out = (res as? ApiResult.Success)?.data
            ?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
            ?.trim('"', '«', '»', ' ') ?: return clean
        // Sanity: a usable prompt is reasonably long Latin-script text.
        val latin = out.count { it in 'a'..'z' || it in 'A'..'Z' }
        return if (out.length in 20..600 && latin >= out.length / 3) out else clean
    }

    /** Text-to-image: enhances the prompt first, then paints it. */
    suspend fun generateImage(
        store: LocalStore,
        prompt: String,
        styleSuffix: String = "",
        onProgress: ((Int) -> Unit)? = null
    ): ByteArray? {
        val clean = prompt.trim().take(600)
        if (clean.isBlank()) return null
        onProgress?.invoke(3)
        val finalPrompt = enhanceImagePrompt(store, clean) + styleSuffix
        onProgress?.invoke(8)
        return hordeGenerate(finalPrompt, sourceImageB64 = null, onProgress = onProgress, hordeKey = store.getAiHordeKey())
    }

    /** Image editing (img2img): repaints the user's photo per their words. */
    suspend fun editImage(
        store: LocalStore,
        sourceImageB64: String,
        prompt: String,
        onProgress: ((Int) -> Unit)? = null
    ): ByteArray? {
        val clean = prompt.trim().take(600)
        if (clean.isBlank() || sourceImageB64.isBlank()) return null
        onProgress?.invoke(3)
        val finalPrompt = enhanceImagePrompt(store, clean)
        onProgress?.invoke(8)
        return hordeGenerate(finalPrompt, sourceImageB64 = sourceImageB64, onProgress = onProgress, hordeKey = store.getAiHordeKey())
    }

    /**
     * Free AI Horde community grid (async): submit, poll with an estimated
     * progress percentage, then download the produced image (R2 URL or
     * base64). Usually takes about a minute.
     */
    private suspend fun hordeGenerate(
        prompt: String,
        sourceImageB64: String?,
        onProgress: ((Int) -> Unit)?,
        hordeKey: String = ""
    ): ByteArray? = withContext(Dispatchers.IO) {
        // A personal (free) AI Horde key jumps the anonymous queue;
        // without one we stay on the shared anonymous key.
        val apiKey = hordeKey.trim().ifBlank { "0000000000" }
        val headers = mapOf("apikey" to apiKey, "Client-Agent" to "WesalApp:1.70:android")
        val jobId = runCatching {
            val params = JSONObject().apply {
                put("width", 512)
                put("height", 512)
                put("steps", 20)
                put("n", 1)
                if (sourceImageB64 != null) put("denoising_strength", 0.7)
            }
            val body = JSONObject().apply {
                put("prompt", prompt)
                put("params", params)
                put("models", JSONArray().put("stable_diffusion"))
                put("nsfw", false)
                put("censor_nsfw", true)
                put("trusted_workers", false)
                if (sourceImageB64 != null) {
                    put("source_image", sourceImageB64)
                    put("source_processing", "img2img")
                }
            }
            val raw = httpPostJson(
                "https://stablehorde.net/api/v2/generate/async", body, headers, readTimeoutMs = 30_000
            )
            JSONObject(raw).optString("id", "")
        }.getOrNull()
        if (jobId.isNullOrBlank()) return@withContext null
        onProgress?.invoke(12)

        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + 175_000L
        var lastPct = 12
        var done = false
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(5_000L)
            val check = runCatching {
                JSONObject(httpGetJson("https://stablehorde.net/api/v2/generate/check/$jobId", headers))
            }.getOrNull() ?: continue
            if (check.optBoolean("faulted", false)) return@withContext null
            if (check.optBoolean("done", false)) {
                done = true
                break
            }
            // Honest estimate from the grid's own wait estimate.
            val waitSec = check.optDouble("wait_time", -1.0)
            val elapsedSec = (System.currentTimeMillis() - startedAt) / 1000.0
            if (waitSec >= 0.0) {
                val pct = ((elapsedSec / (elapsedSec + waitSec.coerceAtLeast(1.0))) * 100.0)
                    .toInt().coerceIn(lastPct, 95)
                if (pct != lastPct) {
                    lastPct = pct
                    onProgress?.invoke(pct)
                }
            }
        }
        if (!done) return@withContext null
        onProgress?.invoke(97)

        val imgRef = runCatching {
            val raw = httpGetJson("https://stablehorde.net/api/v2/generate/status/$jobId", headers)
            val gens = JSONObject(raw).optJSONArray("generations")
            if (gens == null || gens.length() == 0) ""
            else gens.getJSONObject(0).optString("img", "")
        }.getOrNull()
        if (imgRef.isNullOrBlank()) return@withContext null

        val bytes = runCatching {
            if (imgRef.startsWith("http")) httpGetBytes(imgRef, 60_000)
            else android.util.Base64.decode(imgRef, android.util.Base64.DEFAULT)
        }.getOrNull()
        val ok = bytes != null && bytes.size > 5_000 && isImageBytes(bytes)
        if (ok) onProgress?.invoke(100)
        if (ok) bytes else null
    }

    private fun httpGetJson(url: String, headers: Map<String, String>): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "WesalApp/1.53 Android")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return text
        } finally {
            conn?.disconnect()
        }
    }

    private fun isImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val webp = bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        return jpeg || png || webp
    }

    private fun httpGetBytes(url: String, timeoutMs: Int): ByteArray {
        var conn: java.net.HttpURLConnection? = null
        try {
            conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WesalApp Android")
                setRequestProperty("Accept", "image/*")
            }
            val code = conn.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn?.disconnect()
        }
    }

    data class AudioReply(val answer: String, val transcript: String)

    /**
     * Voice-note chat: the assistant actually listens (Gemini audio on the
     * Wesal server, Groq Whisper fallback). Never pretends to hear — on
     * failure it says so honestly.
     */
    suspend fun chatWithAudio(
        store: LocalStore,
        history: List<Pair<String, String>>,
        audioBytes: ByteArray,
        mime: String,
        question: String
    ): ApiResult<AudioReply> = withContext(Dispatchers.IO) {
        val prompt = question.ifBlank { "اسمع الريكورد ده ورد عليا على أساس اللي اتقال فيه" }
        val messages = buildMessages(store, history, prompt)
        val reply = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
            runCatching { askServerAudio(messages, audioBytes, mime) }.getOrNull()
        }
        if (reply != null && reply.answer.isNotBlank()) return@withContext ApiResult.Success(reply)
        ApiResult.Success(
            AudioReply(
                "🎙️ الريكورد وصلني بس خدمة السمع مشغولة اللحظة دي. جرّب تاني كمان شوية، أو اكتب لي اللي قلته وأرد عليك فورًا ✨",
                ""
            )
        )
    }

    /** Transcribes a voice note to text (server: Gemini, Whisper fallback). */
    suspend fun transcribeAudio(audioBytes: ByteArray, mime: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("transcribe_only", true)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "حوّل الصوت لنص")))
                put("audio_b64", android.util.Base64.encodeToString(audioBytes, android.util.Base64.NO_WRAP))
                put("audio_mime", mime)
            }
            val raw = httpPostJson(
                "${AppConfig.SUPABASE_URL}/functions/v1/ai-chat",
                body,
                mapOf(
                    "apikey" to AppConfig.SUPABASE_ANON_KEY,
                    "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
                ),
                readTimeoutMs = 45_000
            )
            JSONObject(raw).optString("transcript", "").trim().ifBlank { null }
        }.getOrNull()
    }

    data class ScheduleRequest(val toName: String, val atMs: Long, val text: String)

    /**
     * If [text] is a "send a message to X at time T" request, extracts it as
     * structured data; otherwise null (treat as a normal chat message).
     */
    suspend fun extractSchedule(store: LocalStore, text: String): ScheduleRequest? = withContext(Dispatchers.IO) {
        runCatching {
            val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
            val prompt = "الوقت الحالي: $now\n" +
                "المستخدم كتب: «$text»\n" +
                "لو ده طلب إنه يبعت رسالة لشخص في وقت معين، أعد JSON فقط بالشكل ده من غير أي كلام تاني: " +
                """{"to":"PERSON","at":"yyyy-MM-dd HH:mm","text":"MSG"}. """ +
                "«بكرة» يعني اليوم اللي بعد النهاردة، و«الصبح» 9:00، و«الضهر» 13:00، و«بالليل» 21:00. " +
                "if not a scheduling request reply with the word NONE only."
            val res = ask(store, prompt)
            val answer = (res as? ApiResult.Success)?.data ?: return@runCatching null
            val start = answer.indexOf('{')
            val end = answer.lastIndexOf('}')
            if (start < 0 || end <= start) return@runCatching null
            val obj = JSONObject(answer.substring(start, end + 1))
            if (obj.optBoolean("none", false) || answer.contains("NONE")) return@runCatching null
            val to = obj.optString("to", "").trim()
            val atStr = obj.optString("at", "").trim()
            val msgText = obj.optString("text", "").trim()
            if (to.isBlank() || msgText.isBlank()) return@runCatching null
            val atMs = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                .parse(atStr)?.time ?: return@runCatching null
            if (atMs <= System.currentTimeMillis()) return@runCatching null
            ScheduleRequest(to, atMs, msgText)
        }.getOrNull()
    }

    /** Which engine produced the last spoken reply: edge / wesal-voice / ai-chat / null. */
    @Volatile
    var lastTtsSource: String? = null
        private set

    /** Voice style -> wesal-voice Gemini voice: 0 natural, 1 female, 2 male. */
    private fun voiceKeyForStyle(style: Int): String = when (style) {
        1 -> "female"
        2 -> "male"
        else -> "natural"
    }

    /**
     * Server model voice (wesal-voice Edge Function: real Gemini voices
     * directed to speak Egyptian Arabic) -> WAV. Falls back to the legacy
     * ai-chat TTS, then null -> caller falls back to the device TTS.
     */
    suspend fun synthesizeSpeech(text: String, voiceStyle: Int = 0): ByteArray? = withContext(Dispatchers.IO) {
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return@withContext null
        // 1) real Egyptian neural voices straight from the device (Edge ar-EG)
        var byEdge = runCatching { EdgeTts.synthesize(clean, voiceStyle) }.getOrNull()
        if (byEdge == null) {
            kotlinx.coroutines.delay(700L)
            byEdge = runCatching { EdgeTts.synthesize(clean, voiceStyle) }.getOrNull()
        }
        if (byEdge != null && byEdge.size > 500) {
            lastTtsSource = "edge"
            return@withContext byEdge
        }
        // 2) server model voices (Gemini via wesal-voice), 3) legacy ai-chat TTS
        val byVoiceFn = runCatching {
            val body = JSONObject()
                .put("text", clean.take(450))
                .put("voice", voiceKeyForStyle(voiceStyle))
            val raw = httpPostJson(
                "${AppConfig.SUPABASE_URL}/functions/v1/wesal-voice",
                body,
                mapOf(
                    "apikey" to AppConfig.SUPABASE_ANON_KEY,
                    "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
                ),
                readTimeoutMs = 35_000
            )
            val b64 = JSONObject(raw).optString("audio_b64", "")
            if (b64.isBlank()) null else {
                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
        }.getOrNull()
        if (byVoiceFn != null && byVoiceFn.size > 1_000) {
            lastTtsSource = "wesal-voice"
            return@withContext byVoiceFn
        }
        runCatching {
            val body = JSONObject().put("tts_text", clean.take(450))
            val raw = httpPostJson(
                "${AppConfig.SUPABASE_URL}/functions/v1/ai-chat",
                body,
                mapOf(
                    "apikey" to AppConfig.SUPABASE_ANON_KEY,
                    "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
                ),
                readTimeoutMs = 35_000
            )
            val b64 = JSONObject(raw).optString("audio_b64", "")
            if (b64.isBlank()) null else {
                lastTtsSource = "ai-chat"
                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
        }.getOrNull()
    }

    /** Strips emoji/markdown so speech sounds natural. */
    fun cleanForSpeech(text: String): String {
        val sb = StringBuilder()
        for (ch in text) {
            when {
                ch.isLetterOrDigit() || ch in " .,!?؟،؛:…-—'\"()«»" -> sb.append(ch)
                ch == '\n' -> sb.append(". ")
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Single-prompt ask (translation / summary / rewrite from chat screens). Never fails: local fallback. */
    suspend fun ask(store: LocalStore, userPrompt: String): ApiResult<String> =
        chat(store, emptyList(), userPrompt)

    /**
     * Multi-turn chat. [history] is past (role, text) pairs with role "user"/"ai".
     * Tries the configured/key provider, then the free online chain, then LocalAi.
     */
    suspend fun chat(
        store: LocalStore,
        history: List<Pair<String, String>>,
        newUserText: String
    ): ApiResult<String> = withContext(Dispatchers.IO) {
        val provider = store.getAiProvider()
        val key = store.getAiApiKey()
        val messages = buildMessages(store, history, newUserText)
        // Start clean: the label must describe THIS answer, never a stale one.
        lastSource = ""
        lastModel = ""

        // 1) user's own key first (if configured)
        val keyAnswer: String? = when {
            provider == PROVIDER_GEMINI && key.isNotBlank() ->
                runCatching {
                    val model = store.getAiModel(PROVIDER_GEMINI, DEFAULT_GEMINI_MODEL)
                    askGemini(messages, key, model)
                }.getOrNull()
            provider == PROVIDER_GROQ && key.isNotBlank() ->
                runCatching {
                    val model = store.getAiModel(PROVIDER_GROQ, DEFAULT_GROQ_MODEL)
                    askOpenAiCompatible("https://api.groq.com/openai/v1/chat/completions", key, model, messages)
                        .also { lastModel = model }
                }.getOrNull()
            else -> null
        }
        if (!keyAnswer.isNullOrBlank()) {
            lastSource = if (provider == PROVIDER_GEMINI) SRC_GEMINI else SRC_GROQ
            return@withContext ApiResult.Success(keyAnswer.trim())
        }

        // 2) Wesal server proxy (developer's keys, server-side) then the free
        // keyless chain: LLM7 anonymous -> Pollinations -> DuckDuckGo -> local.
        // Hard ceiling so the user never stares at "typing" forever.
        val freeAnswer: String? = kotlinx.coroutines.withTimeoutOrNull(28_000L) {
            runCatching { askServerAi(messages) }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    askLlm7(messages).also { lastSource = SRC_LLM7; lastModel = "gpt-oss:20b" }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    askPollinations(messages, "gpt-oss-20b").also {
                        lastSource = SRC_POLLINATIONS; lastModel = "gpt-oss-20b"
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    askDuckDuckGo(messages).also { lastSource = SRC_DUCK; lastModel = "Llama 3.3" }
                }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        if (!freeAnswer.isNullOrBlank()) return@withContext ApiResult.Success(freeAnswer.trim())

        // 3) on-device assistant: always answers, offline & unlimited
        lastSource = SRC_LOCAL
        lastModel = ""
        ApiResult.Success(localFallback(newUserText))
    }

    private fun buildMessages(store: LocalStore, history: List<Pair<String, String>>, newUserText: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val aiName = store.getAiName()
        val prompt = if (aiName.isNotBlank() && aiName != "وصال AI") {
            SYSTEM_PROMPT.replace("وصال AI", aiName) +
                " تنبيه هويّة مهم: اسمك الحالي هو «$aiName» — صاحبك هو اللي سمّاك كده. لو ناداك بـ«$aiName» أو سألك «اسمك ايه؟» رد باسمك الجديد ده على إنه اسمك فعلاً، ولو حد قالك اسم تاني صحّح له بلطف إن اسمك «$aiName»."
        } else SYSTEM_PROMPT
        val memory = store.getAiMemory()
        val finalPrompt = if (memory.isNotBlank()) {
            prompt + "\nحقائق فاكرها عن صاحبك (استخدمها بشكل طبيعي لما تنفع، ومتسردهاش من غير داعي):\n" + memory
        } else prompt
        out.add("system" to finalPrompt)
        for ((role, text) in history.takeLast(12)) {
            out.add((if (role == "user") "user" else "assistant") to text.take(1200))
        }
        out.add("user" to newUserText)
        return out
    }

    /** Recognizes the app's built task prompts so local mode stays useful. */
    internal fun localFallback(prompt: String): String {
        val p = prompt.trim()
        return when {
            p.contains("لخّص المحادثة التالية") ->
                LocalAi.summarize(p.substringAfter("\n\n", p))
            p.contains("ترجم النص التالي إلى الإنجليزية") ->
                LocalAi.translate(p.substringAfter("\n\n", p), toEnglish = true)
                    ?: "📴 الترجمة الكاملة محتاجة إنترنت والخدمة مش متاحة اللحظة دي. جرّب تاني كمان شوية — العبارات الشائعة (سلام، شكراً، عامل إيه...) أترجمها لك محلياً فوراً."
            p.contains("ترجم النص التالي إلى العربية") ->
                LocalAi.translate(p.substringAfter("\n\n", p), toEnglish = false)
                    ?: "📴 Full translation needs internet and the service is busy right now. Try again in a bit — common phrases I translate locally instantly."
            p.contains("أعد صياغة النص التالي") -> {
                val original = p.substringAfter("\n\n", p)
                "✍️ صياغة مرتبة (وضع محلي):\n" + LocalAi.rewrite(original)
            }
            p.contains("اقترح 3 ردود") -> {
                val incoming = p.substringAfter("«", "").substringBefore("»").ifBlank { p }
                LocalAi.suggestReplies(incoming)
            }
            else -> LocalAi.respond(p)
        }
    }

    // ---------------- HTTP helpers ----------------

    private fun httpPostJson(
        url: String,
        body: JSONObject,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 30_000
    ): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                this.readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "WesalApp/1.10 Android")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return text
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpGetJson(url: String, headers: Map<String, String> = emptyMap()): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", "WesalApp/1.10 Android")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return text
        } finally {
            conn?.disconnect()
        }
    }

    private fun messagesJson(messages: List<Pair<String, String>>): JSONArray {
        val arr = JSONArray()
        for ((role, content) in messages) {
            arr.put(JSONObject().put("role", role).put("content", content))
        }
        return arr
    }

    // ---------------- live model status (server truth) ----------------

    /** One model as the server sees it right now. */
    data class ModelStatus(
        val provider: String,
        val model: String,
        val ok: Boolean,
        val ms: Int,
        val note: String = ""
    )

    /** What the server can serve right now (probed live, never guessed). */
    data class ServerModels(
        val servingProvider: String,
        val servingModel: String,
        val models: List<ModelStatus>,
        val voiceModel: String,
        val transcribeModel: String
    )

    /**
     * Ask the server which models are reachable right now and which one
     * would serve the next answer. Returns null when the check itself fails
     * (offline / function down) — the UI then says so instead of guessing.
     */
    suspend fun fetchServerModels(force: Boolean = false): ServerModels? = withContext(Dispatchers.IO) {
        runCatching {
            // Full ladder; the server caches the probe for 5 minutes, so
            // only the first call in a while actually re-checks.
            val url = "${AppConfig.SUPABASE_URL}/functions/v1/ai-models" +
                (if (force) "?refresh=1" else "")
            val raw = httpGetJson(
                url,
                mapOf(
                    "apikey" to AppConfig.SUPABASE_ANON_KEY,
                    "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
                )
            )
            val root = JSONObject(raw)
            if (!root.optBoolean("ok", false)) return@runCatching null
            val serving = root.optJSONObject("serving") ?: return@runCatching null
            val providers = root.optJSONObject("providers") ?: return@runCatching null
            val models = ArrayList<ModelStatus>()
            for (provider in listOf("gemini", "groq")) {
                val arr = providers.optJSONObject(provider)?.optJSONArray("models") ?: continue
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    models.add(
                        ModelStatus(
                            provider = provider,
                            model = m.optString("model", ""),
                            ok = m.optBoolean("ok", false),
                            ms = m.optInt("ms", 0),
                            note = m.optString("note", "")
                        )
                    )
                }
            }
            ServerModels(
                servingProvider = serving.optString("provider", ""),
                servingModel = serving.optString("model", ""),
                models = models,
                voiceModel = root.optString("voice_model", ""),
                transcribeModel = root.optString("transcribe_model", "")
            )
        }.getOrNull()
    }

    // ---------------- free online providers (no key) ----------------

    /**
     * Wesal AI server proxy: the developer's free Groq/Gemini keys live only as
     * Supabase secrets; the app just talks to our Edge Function with the public
     * anon key. Any failure throws so the keyless chain takes over.
     */
    private fun askServerAi(messages: List<Pair<String, String>>, imageB64: String? = null): String {
        val body = JSONObject().apply {
            put("messages", messagesJson(messages))
            if (!imageB64.isNullOrBlank()) {
                put("image_b64", imageB64)
                put("image_mime", "image/jpeg")
            }
        }
        val raw = httpPostJson(
            "${AppConfig.SUPABASE_URL}/functions/v1/ai-chat",
            body,
            mapOf(
                "apikey" to AppConfig.SUPABASE_ANON_KEY,
                "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
            ),
            readTimeoutMs = 18_000
        )
        val obj = JSONObject(raw)
        val answer = obj.optString("answer", "").trim()
        if (answer.isBlank()) throw RuntimeException("server ai empty")
        // The server tells us WHICH of its providers answered — we show it
        // instead of claiming something we cannot prove.
        lastSource = SRC_SERVER
        lastModel = obj.optString("provider", "").trim()
        return answer
    }

    private fun askServerAudio(messages: List<Pair<String, String>>, audioBytes: ByteArray, mime: String): AudioReply {
        val body = JSONObject().apply {
            put("messages", messagesJson(messages))
            put("audio_b64", android.util.Base64.encodeToString(audioBytes, android.util.Base64.NO_WRAP))
            put("audio_mime", mime)
        }
        val raw = httpPostJson(
            "${AppConfig.SUPABASE_URL}/functions/v1/ai-chat",
            body,
            mapOf(
                "apikey" to AppConfig.SUPABASE_ANON_KEY,
                "Authorization" to "Bearer ${AppConfig.SUPABASE_ANON_KEY}"
            ),
            readTimeoutMs = 45_000
        )
        val obj = JSONObject(raw)
        val answer = obj.optString("answer", "").trim()
        if (answer.isBlank()) throw RuntimeException("server audio empty")
        return AudioReply(answer, obj.optString("transcript", "").trim())
    }

    /**
     * LLM7 anonymous lane — genuinely keyless (the documented anonymous key is
     * the literal string "unused"). Tries the verified free turbo models, then
     * the "default" selector. Any failure throws so the chain moves on.
     */
    private fun askLlm7(messages: List<Pair<String, String>>): String {
        var lastError: Throwable? = null
        for (model in listOf("gpt-oss:20b", "default")) {
            try {
                val body = JSONObject().apply {
                    put("model", model)
                    put("messages", messagesJson(messages))
                    put("max_tokens", 900)
                }
                val out = extractOpenAiText(
                    httpPostJson(
                        "https://api.llm7.io/v1/chat/completions",
                        body,
                        mapOf("Authorization" to "Bearer unused"),
                        readTimeoutMs = 13_000
                    )
                )
                if (out.isNotBlank()) return out
            } catch (e: Throwable) {
                lastError = e
            }
        }
        throw RuntimeException("llm7 failed", lastError)
    }

    private fun askPollinations(messages: List<Pair<String, String>>, model: String): String {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messagesJson(messages))
            put("private", true)
        }
        // OpenAI-compatible keyless endpoint; legacy root endpoint as fallback.
        return runCatching {
            extractOpenAiText(
                httpPostJson("https://text.pollinations.ai/openai/chat/completions", body, readTimeoutMs = 14_000)
            )
        }.getOrElse {
            extractOpenAiText(httpPostJson("https://text.pollinations.ai/", body, readTimeoutMs = 10_000))
        }
    }

    /**
     * DuckDuckGo AI chat (free, no key). Unofficial handshake: fetch a vqd token
     * from /status, then stream from /chat. Defensive: any failure throws so the
     * caller moves on to the next provider / local mode.
     */
    private fun askDuckDuckGo(messages: List<Pair<String, String>>): String {
        var statusConn: HttpURLConnection? = null
        val vqd: String
        try {
            statusConn = (URL("https://duckduckgo.com/duckchat/v1/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)")
                setRequestProperty("Accept", "*/*")
                setRequestProperty("x-vqd-accept", "1")
            }
            if (statusConn.responseCode !in 200..299) throw RuntimeException("ddg status")
            vqd = statusConn.getHeaderField("x-vqd-4")?.takeIf { it.isNotBlank() }
                ?: throw RuntimeException("ddg no vqd")
            // drain body so the connection can close cleanly
            runCatching { statusConn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }
        } finally {
            statusConn?.disconnect()
        }

        val body = JSONObject().apply {
            put("model", "meta-llama/Llama-3.3-70B-Instruct-Turbo")
            put("messages", messagesJson(messages.filter { it.first != "system" }.ifEmpty { messages }))
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("https://duckduckgo.com/duckchat/v1/chat").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 16_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("x-vqd-4", vqd)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) throw RuntimeException("ddg chat ${conn.responseCode}")
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseDuckDuckGoStream(raw)
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseDuckDuckGoStream(raw: String): String {
        val sb = StringBuilder()
        for (line in raw.lineSequence()) {
            val data = line.trim().removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]") continue
            try {
                val obj = JSONObject(data)
                if (obj.has("message")) {
                    sb.append(obj.optString("message"))
                } else {
                    val delta = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                    if (delta != null && delta.has("content")) sb.append(delta.optString("content"))
                }
            } catch (_: Throwable) { /* skip malformed chunk */ }
        }
        val out = sb.toString().trim()
        if (out.isBlank()) throw RuntimeException("ddg empty")
        return out
    }

    // ---------------- key providers (optional, user's own free key) ----------------

    private fun askGemini(messages: List<Pair<String, String>>, key: String, model: String): String {
        val system = messages.firstOrNull { it.first == "system" }?.second.orEmpty()
        val contents = JSONArray()
        for ((role, content) in messages) {
            if (role == "system") continue
            contents.put(JSONObject().apply {
                put("role", if (role == "assistant") "model" else "user")
                put("parts", JSONArray().put(JSONObject().put("text", content)))
            })
        }
        val body = JSONObject().apply {
            if (system.isNotBlank()) {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            }
            put("contents", contents)
        }
        // Google Gemini: the model the user picked, then the safe fallbacks.
        val ladder = listOf(model, "gemini-2.5-flash", "gemini-2.0-flash").distinct()
        var raw: String? = null
        var lastError: Throwable? = null
        for (candidate in ladder) {
            try {
                raw = httpPostJson(
                    "https://generativelanguage.googleapis.com/v1beta/models/$candidate:generateContent?key=$key",
                    body
                )
                // The model that REALLY answered (not the one we asked for).
                lastModel = candidate
                break
            } catch (e: Throwable) {
                lastError = e
            }
        }
        val rawText = raw ?: throw RuntimeException("gemini failed", lastError)
        val root = JSONObject(rawText)
        val candidates = root.optJSONArray("candidates") ?: throw RuntimeException("gemini shape")
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: throw RuntimeException("gemini shape")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
        return sb.toString()
    }

    private fun askOpenAiCompatible(url: String, key: String, model: String, messages: List<Pair<String, String>>): String {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messagesJson(messages))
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
