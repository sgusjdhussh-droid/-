package com.wesal.chat

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * On-device smart assistant — always available, offline, unlimited, free.
 * Used automatically whenever the online free services are unreachable, and
 * for tasks that work well locally (extractive summaries, reply ideas,
 * quick calculations, Wesal help). Pure Kotlin so it is unit-testable.
 */
object LocalAi {

    // ---------------- extractive summary ----------------

    private val STOPWORDS = setOf(
        "في", "من", "إلى", "على", "أن", "إن", "ما", "لا", "لم", "لن", "هو", "هي", "كان", "مع", "عن", "بعد", "قبل",
        "هذا", "هذه", "ذلك", "التي", "الذي", "أنا", "انت", "أنت", "احنا", "عشان", "علشان", "بس", "كده", "أوي", "اوي",
        "the", "a", "an", "and", "or", "to", "of", "in", "is", "are", "was", "were", "it", "this", "that", "i", "you"
    )

    fun splitSentences(text: String, minLength: Int = 12): List<String> =
        text.replace("\r", "\n")
            .split(Regex("(?<=[.!؟?])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.length >= minLength }

    /** A sentence with its relevance score — internal to the ranking. */
    private data class Scored(val index: Int, val text: String, val score: Double)

    /** Ranks sentences by word frequency, with a boost for questions. */
    private fun scoreSentences(sentences: List<String>, allText: String): List<Scored> {
        val freq = HashMap<String, Int>()
        for (w in tokenize(allText)) if (w !in STOPWORDS) freq[w] = (freq[w] ?: 0) + 1
        return sentences.mapIndexed { idx, s ->
            val words = tokenize(s)
            val score = if (words.isEmpty()) 0.0 else words.sumOf { (freq[it] ?: 0).toDouble() } / words.size
            // slight boost for questions (they usually need a reply) and early lines
            val boost = when {
                s.contains('؟') || s.contains('?') -> 0.35
                idx == 0 -> 0.15
                else -> 0.0
            }
            Scored(idx, s, score + boost)
        }
    }

    /**
     * The most informative lines of a text, as plain bullet points —
     * the same ranking [summarize] uses, but without the wrapper text.
     *
     * Used by the daily digest, which composes its own layout.
     */
    fun keyPoints(text: String, maxPoints: Int = 3, minLength: Int = 8): List<String> {
        if (maxPoints <= 0) return emptyList()
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val sentences = splitSentences(clean, minLength)
        if (sentences.isEmpty()) {
            // No terminator and nothing long enough — one line is still a point.
            return if (clean.length >= 3) listOf(clean.take(220)) else emptyList()
        }
        val scored = scoreSentences(sentences, clean)
        return scored.sortedByDescending { it.score }.take(maxPoints).sortedBy { it.index }
            .map { it.text.take(220) }
    }

    /** Extractive summary: picks the most informative sentences by word frequency. */
    fun summarize(text: String, maxPoints: Int = 4): String {
        val clean = text.trim()
        if (clean.length < 140) return "النص قصير أصلاً، ده هو زي ما هو:\n$clean"
        val sentences = splitSentences(clean)
        if (sentences.size <= 2) return "الملخص:\n• " + clean.take(500)
        val scored = scoreSentences(sentences, clean)
        val top = scored.sortedByDescending { it.score }.take(maxPoints).sortedBy { it.index }
        val questions = sentences.filter { it.contains('؟') || it.contains('?') }
        val sb = StringBuilder("📝 ملخص سريع (وضع محلي):\n")
        for (s in top) sb.append("• ").append(s.text.take(220)).append('\n')
        if (questions.isNotEmpty()) {
            sb.append("\n❓ أسئلة محتاجة رد:\n")
            for (q in questions.take(3)) sb.append("• ").append(q.take(180)).append('\n')
        }
        return sb.toString().trim()
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }

    // ---------------- reply suggestions ----------------

    /**
     * Ready-to-send replies for the last message, as a plain list.
     *
     * This is the on-device path: the suggestions never leave the phone,
     * they need no network, and they appear the moment the message
     * arrives.
     */
    fun replySuggestions(incoming: String, limit: Int = 3): List<String> {
        if (limit <= 0) return emptyList()
        val replies = rawReplies(incoming.trim())
        return replies.take(limit)
    }

    private fun rawReplies(t: String): List<String> = when {
            t.contains("شكرا") || t.contains("متشكر") || t.contains("تسلم") ->
                listOf("العفو! أي خدمة 😊", "لا شكر على واجب ❤️", "تحت أمرك دايماً")
            t.contains("مبروك") ->
                listOf("الله يبارك فيك! ❤️", "شكراً يا غالي، عقبالك 🎉", "ربنا يخليك ليا 😊")
            t.contains("آسف") || t.contains("اسف") || t.contains("معلش") || t.contains("حقك عليا") ->
                listOf("ولا يهمك، حصل خير ❤️", "تمام مفيش أي مشكلة", "عفا الله عما سلف 😊")
            t.contains("سلام") || t.contains("أهلا") || t.contains("اهلا") || t.contains("هاي") || t.contains("صباح") || t.contains("مساء") ->
                listOf("أهلاً بيك! 👋 عامل إيه؟", "وعليكم السلام ورحمة الله ❤️", "هلا وغلا! نورت 😊")
            t.endsWith("؟") || t.endsWith("?") || t.contains("إيه رأيك") || t.contains("ايه رأيك") ->
                listOf("تمام، موافق 👍", "لحظة أفكر وأرد عليك", "فكرة حلوة، خلينا نجربها")
            t.contains("تمام") || t.contains("حاضر") || t.contains("ماشي") ->
                listOf("تمام كده 👍", "أيوه بالظبط", "حلو أوي، كمّل")
            else ->
                listOf("تمام 👍", "أيوه، معاك حق", "حلو! وبعدين؟ 😊")
    }

    /** The same suggestions as text (used by the AI chat). */
    fun suggestReplies(incoming: String): String {
        val sb = StringBuilder("💡 ردود مقترحة:\n")
        rawReplies(incoming.trim()).forEachIndexed { i, r -> sb.append("${i + 1}. ").append(r).append('\n') }
        return sb.toString().trim()
    }

    // ---------------- light rewrite ----------------

    fun rewrite(text: String): String {
        var out = text.trim().replace(Regex("\\s+"), " ")
        out = out.replace(Regex("\\s+([،؛؟.!,:;?])"), "$1")
        if (out.isNotEmpty() && out.last() !in ".!؟?…") out += if (AiHelper.isMostlyArabic(out)) "." else "."
        if (out.isNotEmpty() && !AiHelper.isMostlyArabic(out)) {
            out = out.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }
        }
        return out
    }

    // ---------------- tiny offline dictionary ----------------

    private val DICT: Map<String, String> = mapOf(
        "أهلا" to "Hello", "اهلا" to "Hello", "سلام" to "Peace / Hello", "صباح الخير" to "Good morning",
        "مساء الخير" to "Good evening", "شكرا" to "Thank you", "متشكر" to "Thank you", "العفو" to "You're welcome",
        "عامل إيه" to "How are you?", "عامل ايه" to "How are you?", "إزيك" to "How are you?", "ازيك" to "How are you?",
        "الحمد لله" to "Thank God, I'm fine", "مبروك" to "Congratulations", "آسف" to "I'm sorry", "معلش" to "Sorry / never mind",
        "حاضر" to "Okay, will do", "تمام" to "Perfect / okay", "ماشي" to "Alright", "يلا" to "Let's go",
        "بحبك" to "I love you", "وحشتني" to "I miss you", "تصبح على خير" to "Good night",
        "مع السلامة" to "Goodbye", "أهلا بيك" to "Welcome", "نورت" to "You lit up the place (welcome)",
        "hello" to "أهلا", "hi" to "أهلا", "good morning" to "صباح الخير", "good evening" to "مساء الخير",
        "thank you" to "شكراً", "thanks" to "شكراً", "how are you" to "عامل إيه؟", "congratulations" to "مبروك",
        "sorry" to "آسف", "goodbye" to "مع السلامة", "good night" to "تصبح على خير", "i love you" to "بحبك",
        "welcome" to "أهلا بيك", "please" to "من فضلك", "من فضلك" to "Please", "yes" to "أيوه", "no" to "لأ",
        "أيوه" to "Yes", "لأ" to "No", "دلوقتي" to "Now", "بكرة" to "Tomorrow", "امبارح" to "Yesterday"
    )

    /** Returns a translation when the phrase is known locally, else null. */
    fun translate(text: String, toEnglish: Boolean): String? {
        val key = text.trim().trim('.', '!', '؟', '?', '،')
        val hit = DICT.entries.firstOrNull { e ->
            e.key.equals(key, ignoreCase = true) &&
                (if (toEnglish) AiHelper.isMostlyArabic(e.key) else !AiHelper.isMostlyArabic(e.key))
        }
        if (hit != null) return hit.value
        // word-by-word best effort for very short phrases
        val words = key.split(Regex("\\s+"))
        if (words.size in 2..5) {
            val parts = words.map { w ->
                DICT.entries.firstOrNull { e ->
                    e.key.equals(w, ignoreCase = true) &&
                        (if (toEnglish) AiHelper.isMostlyArabic(e.key) else !AiHelper.isMostlyArabic(e.key))
                }?.value
            }
            if (parts.all { it != null }) return parts.joinToString(" ")
        }
        return null
    }

    // ---------------- calculator ----------------

    /** Evaluates a simple + - * / % expression, or returns null. */
    fun calculate(expr: String): Double? {
        val cleaned = expr.replace("×", "*").replace("÷", "/").replace(",", "")
            .replace(Regex("[^0-9+\\-*/%.() ]"), " ").trim()
        if (!cleaned.contains(Regex("[+\\-*/%]")) || cleaned.count { it.isDigit() } < 2) return null
        return try {
            val tokens = cleaned.replace("(", " ( ").replace(")", " ) ").split(Regex("\\s+")).filter { it.isNotBlank() }
            val postfix = ArrayList<String>()
            val ops = ArrayDeque<String>()
            fun prec(o: String) = if (o == "*" || o == "/" || o == "%") 2 else 1
            var prevWasOpOrStart = true
            for (tok in tokens) {
                when {
                    tok.toDoubleOrNull() != null -> { postfix.add(tok); prevWasOpOrStart = false }
                    tok == "(" -> { ops.addLast(tok); prevWasOpOrStart = true }
                    tok == ")" -> {
                        while (ops.isNotEmpty() && ops.last() != "(") postfix.add(ops.removeLast())
                        if (ops.isEmpty()) return null
                        ops.removeLast(); prevWasOpOrStart = false
                    }
                    tok in listOf("+", "-", "*", "/", "%") -> {
                        // unary minus
                        if (tok == "-" && prevWasOpOrStart) { postfix.add("0") }
                        while (ops.isNotEmpty() && ops.last() != "(" && prec(ops.last()) >= prec(tok)) postfix.add(ops.removeLast())
                        ops.addLast(tok); prevWasOpOrStart = true
                    }
                    else -> return null
                }
            }
            while (ops.isNotEmpty()) {
                val o = ops.removeLast()
                if (o == "(") return null
                postfix.add(o)
            }
            val stack = ArrayDeque<Double>()
            for (tok in postfix) {
                val n = tok.toDoubleOrNull()
                if (n != null) stack.addLast(n) else {
                    if (stack.size < 2) return null
                    val b = stack.removeLast(); val a = stack.removeLast()
                    stack.addLast(when (tok) {
                        "+" -> a + b; "-" -> a - b; "*" -> a * b
                        "/" -> if (b == 0.0) return null else a / b
                        "%" -> if (b == 0.0) return null else a % b
                        else -> return null
                    })
                }
            }
            if (stack.size != 1) null else stack.last().takeIf { it.isFinite() }
        } catch (_: Throwable) { null }
    }

    fun formatNumber(v: Double): String =
        if (abs(v - v.toLong()) < 1e-9) v.toLong().toString()
        else String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')

    // ---------------- main local chat ----------------

    fun respond(rawInput: String): String {
        val text = rawInput.trim()
        if (text.isBlank()) return "اكتب سؤالك أو الصق أي نص وأنا أساعدك ✍️"
        val lower = text.lowercase()

        // calculator: explicit or pure math input
        val mathCandidate = text.removePrefix("احسب").removePrefix("حساب").trim()
        if (lower.startsWith("احسب") || Regex("^[0-9+\\-*/%.() ×÷]+$").matches(text)) {
            calculate(mathCandidate)?.let { return "🧮 الناتج: ${formatNumber(it)}" }
        }

        when {
            text.length > 320 ->
                return summarize(text) + "\n\n(اتعمل التلخيص ده على جهازك من غير إنترنت 📴)"

            isGreeting(text) ->
                return "أهلاً بيك يا صاحبي! 👋 أنا وصال AI، جنبك دايماً.\nأقدر ألخّص أي نص، أقترح ردود، أحسب، أترجم عبارات، وأساعدك في التطبيق. جرّب تكتب: «لخّص» + نص طويل، أو أي عملية حسابية."

            lower.contains("مين عملك") || lower.contains("مين صانعك") || lower.contains("صانعك") ||
                lower.contains("مين طورك") || lower.contains("مين مطورك") || lower.contains("مين صممك") ||
                lower.contains("اللي عملك") || lower.contains("مين برمجك") ->
                return "اللي صمّمني وطوّرني هو احمد محمد المطور ❤️ وأنا فخور بده! وأنا هنا صاحبك ومساعدك في أي وقت."

            lower.contains("مين انت") || lower.contains("انت مين") || lower.contains("مين أنت") ->
                return "أنا وصال AI، صاحبك الذكي 🤖 اللي صمّمني وطوّرني هو احمد محمد المطور. بشتغل أونلاين لما النت يسمح، وبكمل على جهازك من غير إنترنت لما يقطع — عشان أفضل جنبك دايماً ومجاناً."

            lower.contains("شكرا") || lower.contains("متشكر") || lower.contains("تسلم") ->
                return "العفو! ❤️ أي خدمة تانية؟"

            lower.contains("عامل ايه") || lower.contains("عامل إيه") || lower.contains("ازيك") || lower.contains("إزيك") || lower.contains("اخبارك") ->
                return "تمام والحمد لله 😊 انت عامل إيه؟ أقدر أساعدك في إيه النهارده؟"

            lower.contains("زهقان") || lower.contains("ممل") || lower.contains("اعمل ايه") || lower.contains("أعمل إيه") ->
                return "ازهق؟ تعالى نفك الزهق 😄 جرّب: اسمع أغنية بتحبها، كلّم صاحب، امشِ 10 دقايق، أو احكيلي حاجة وأنا ألخّصهالك أو نلعب سؤال وجواب. تحب إيه؟"

            lower.contains("تعبان") || lower.contains("مخنوق") || lower.contains("زعلان") || lower.contains("مضايق") ->
                return "سلامتك يا صاحبي ❤️ خد نفس عميق... أنا جنبك، احكيلي اللي مضايقك بكلماتك وأنا أسمعك وأساعدك ترتبه."

            lower.contains("حكمة") || lower.contains("قولي حاجة حلوة") || lower.contains("حاجه حلوه") || lower.contains("شجعني") ->
                return "✨ «اللي جاي أحلى بإذن الله — خطوة صغيرة كل يوم بتعمل فرق كبير.» انت قدها يا صاحبي 💪"

            lower.contains("نكتة") || lower.contains("نکته") ->
                return "مرة واحد راح للدكتور قاله: يا دكتور أنا بنسى بسرعة! قاله: من إمتى؟ قاله: إمتى إيه؟ 😂"

            lower.contains("الساعة") || lower.contains("الوقت") || lower.contains("التاريخ") || lower.contains("النهارده ايه") || lower.contains("النهاردة") -> {
                val now = Calendar.getInstance()
                val time = SimpleDateFormat("h:mm a", Locale("ar")).format(now.time)
                val date = SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar")).format(now.time)
                return "🕐 دلوقتي الساعة $time\n📅 النهارده $date"
            }

            lower.contains("وسال") || lower.contains("التشفير") || lower.contains("مشفر") || lower.contains("الخصوصية") || lower.contains("ازاي استخدم") || lower.contains("إزاي") && lower.contains("تطبيق") ->
                return "وصال تطبيق محادثات مشفّر طرف لطرف (ECDH + AES-256) 🔒\n" +
                    "• الرسائل والحالات مشفرة ومحدش يقدر يقراها غير أطراف المحادثة.\n" +
                    "• من الإعدادات تقدر تقفل التطبيق بـ PIN/بصمة وتخفي آخر ظهور ومؤشر الكتابة.\n" +
                    "• أنا لا أقرأ محادثاتك تلقائياً أبداً — بشتغل بس على النص اللي تبعته هنا بنفسك."

            lower.contains("ترجم") ->
                return "للترجمة الصق النص واضغط «🌐 ترجم» تحت، أو اكتبه هنا على طول. ملحوظة: الترجمة الكاملة محتاجة إنترنت، لكن العبارات الشائعة أترجمها لك محلياً فوراً."

            lower.contains("لخص") || lower.contains("لخّص") || lower.contains("تلخيص") ->
                return "تمام! الصق النص أو المحادثة هنا وأنا ألخّصهالك في نقاط — التلخيص بيشتغل على جهازك حتى من غير إنترنت 📝"

            else ->
                return "معاك يا صاحبي 👍\nالنت مهنج اللحظة دي بس أنا شغال على جهازك: أقدر ألخّص نص طويل تلقائياً لو لصقته، أقترح ردود، أحسب أي عملية، أو أجاوب عن أسئلة التطبيق. جرّب!"
        }
    }

    private fun isGreeting(text: String): Boolean {
        val t = text.trim().trim('!', '.', '؟', '?')
        return t in listOf("سلام", "السلام عليكم", "أهلا", "اهلا", "هاي", "هلا", "صباح الخير", "مساء الخير", "hi", "hello", "hey") ||
            (t.length <= 12 && (t.startsWith("سلام") || t.startsWith("أهلا") || t.startsWith("اهلا")))
    }
}
