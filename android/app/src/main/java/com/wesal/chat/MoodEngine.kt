package com.wesal.chat

/**
 * «المزاج» — the conversation's weather, computed ON DEVICE from the
 * already-decrypted messages. Egyptian-dialect lexicon seed (only words
 * that are unambiguous out of context), emoji, and reactions. Nothing
 * leaves the device; nothing per-message is stored.
 *
 * Known v1 limits (documented, not bugs): no negation, no sarcasm, no
 * context. Ambiguous words (تمام، ماشي، جامد، وحش...) are excluded on
 * purpose — a small honest dictionary beats a big confused one.
 */
object MoodEngine {

    data class Result(
        /** Full honest label, e.g. "جو المحادثة — آخر ٥٠ رسالة خلال ٣ أيام: دافئ". */
        val label: String,
        /** Band name only (دافئ/هادي/محايد/متوتر/مشحون), "" when unknown. */
        val band: String
    )

    // +2: unmistakable warmth (Egyptian dialect first).
    private val STRONG_POS = listOf(
        "وحشتني", "وحشتوني", "بحبك", "يا حبيبي", "يا حبيبتي", "يا قلبي",
        "تسلم", "ربنا يخليك", "ربنا يكرمك", "صباح الفل", "صباح الورد",
        "الف مبروك", "ألف مبروك", "ضحكتني", "love you", "miss you"
    )

    // +1: clear positivity.
    private val POS = listOf(
        "شكرا", "متشكر", "كويس", "حلو", "جميل", "رائع", "ممتاز", "مبسوط",
        "فرحان", "مبروك", "تمام يا", "thanks", "thank you", "great",
        "awesome", "happy", "lol", "haha", "nice", "perfect", "congrats"
    )

    // -1: clear heaviness.
    private val NEG = listOf(
        "تعبان", "زهقت", "زهقان", "قلقان", "خايف", "متضايق", "زعلان",
        "مهموم", "sad", "angry", "tired", "upset", "bored", "bad day"
    )

    // -2: unmistakable distress/conflict.
    private val STRONG_NEG = listOf(
        "كرهت", "مصيبة", "كارثة", "خناقة", "قهر", "مش طايق", "hate"
    )

    private fun textScore(raw: String, allowLaughter: Boolean = true): Int {
        if (raw.isBlank()) return 0
        val t = raw.lowercase()
        // Link-only messages carry no mood.
        val noLinks = t.replace(Regex("https?://\\S+|www\\.\\S+"), " ").trim()
        if (noLinks.isBlank()) return 0
        var s = 0
        for (w in STRONG_POS) if (t.contains(w)) s += 2
        for (w in POS) if (t.contains(w)) s += 1
        for (w in NEG) if (t.contains(w)) s -= 1
        for (w in STRONG_NEG) if (t.contains(w)) s -= 2
        // Laughter: ONE signal per message no matter how long the
        // "هههههه" runs — and the caller caps it across the window.
        if (allowLaughter && t.contains("ههه")) s += 2
        // Emoji inside the text (capped so one spammy message can't rule).
        var emoji = 0
        emoji += 2 * countOccurrences(t, "❤️") + 2 * countOccurrences(t, "😍") +
            2 * countOccurrences(t, "🥰")
        emoji += countOccurrences(t, "😂") + countOccurrences(t, "🤣") +
            countOccurrences(t, "👍")
        emoji -= 2 * countOccurrences(t, "😢") + 2 * countOccurrences(t, "😭") +
            2 * countOccurrences(t, "😡") + 2 * countOccurrences(t, "😠")
        s += emoji.coerceIn(-3, 3)
        return s.coerceIn(-3, 3)
    }

    private fun countOccurrences(text: String, token: String): Int {
        var count = 0
        var idx = 0
        while (true) {
            val found = text.indexOf(token, idx)
            if (found < 0) break
            count++
            idx = found + token.length
            if (count >= 5) break
        }
        return count
    }

    /** Reactions are unambiguous signals — they weigh more than words. */
    private fun reactionPoints(m: ChatMessage): Int {
        var p = 0
        for (emoji in m.reactions.values) {
            p += when {
                emoji.contains("❤️") || emoji.contains("😍") -> 2
                emoji.contains("😂") || emoji.contains("🤣") || emoji.contains("👍") -> 1
                emoji.contains("😢") || emoji.contains("😭") ||
                    emoji.contains("😡") || emoji.contains("😠") -> -2
                else -> 0
            }
        }
        return p.coerceIn(-4, 4)
    }

    fun evaluate(
        messages: List<ChatMessage>,
        isGroup: Boolean,
        transcriptOf: (ChatMessage) -> String
    ): Result {
        // Window: last 50 eligible messages of ANY content (voice notes
        // count neutral when untranscribed — they must not break the
        // window of a voice-heavy chat). System/sticker/deleted excluded.
        val window = messages.filter {
            !it.isDeleted && !it.decryptFailed && it.systemEvent.isBlank() &&
                it.msgType != "sticker"
        }.takeLast(50)

        if (window.isEmpty()) {
            return Result("لسه بنتعرّف على جو المحادثة", "")
        }

        var signals = 0
        var laughterUsed = 0
        // Per-sender totals first: one person repeating "تعبان" ten times
        // is one person's mood, not the conversation's. Each sender's
        // contribution is capped to [-2, +2] before any averaging.
        val perSender = HashMap<String, Int>()
        for (m in window) {
            val source = buildString {
                append(m.text)
                if (m.msgType == "voice") {
                    val tr = transcriptOf(m)
                    if (tr.isNotBlank()) append(' ').append(tr)
                }
            }
            val hasLaughter = source.lowercase().contains("ههه")
            val allowLaughter = !hasLaughter || laughterUsed < 3
            if (hasLaughter && allowLaughter) laughterUsed++
            val pts = textScore(source, allowLaughter) + reactionPoints(m)
            if (pts != 0) signals++
            perSender[m.senderDeviceId] = (perSender[m.senderDeviceId] ?: 0) + pts
        }

        // Sample guards: no verdict from a handful of messages; groups
        // additionally need a real window (aggregate only, never people).
        if (signals < 10 || (isGroup && window.size < 20)) {
            return Result("لسه بنتعرّف على جو المحادثة", "")
        }

        // Conversation mood = mean of capped per-sender contributions.
        val senderCount = maxOf(1, perSender.size)
        val avg = perSender.values.sumOf { it.coerceIn(-2, 2) }.toDouble() / senderCount
        // Thresholds are on the per-sender-mean scale [-2..2]: one
        // capped-negative participant among neutrals lands at متوتر,
        // and مشحون needs the negativity to be broadly shared.
        val band = when {
            avg >= 1.00 -> "دافئ"
            avg >= 0.35 -> "هادي"
            avg <= -1.20 -> "مشحون"
            avg <= -0.35 -> "متوتر"
            else -> "محايد"
        }

        val last = window.last()
        val ageMs = System.currentTimeMillis() - last.createdAtMs
        val dayMs = 24L * 60 * 60 * 1000
        if (ageMs > 30 * dayMs) {
            // Freshness guard: an old verdict must say it's old.
            val ageText = when {
                ageMs >= 60 * dayMs -> "من ${ageMs / (30 * dayMs)} شهور"
                ageMs >= 2 * dayMs -> "من ${ageMs / dayMs} يوم"
                else -> "من يومين"
            }
            return Result("آخر جو للمحادثة: $band ($ageText)", band)
        }

        val spanDays = maxOf(1L, (last.createdAtMs - window.first().createdAtMs) / dayMs + 1)
        val spanText = when (spanDays) {
            1L -> "اليوم"
            2L -> "خلال يومين"
            else -> "خلال $spanDays يوم"
        }
        return Result(
            "جو المحادثة — آخر ${window.size} رسالة $spanText: $band",
            band
        )
    }
}
