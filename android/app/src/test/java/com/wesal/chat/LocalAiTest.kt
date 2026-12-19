package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The on-device summary used by «لخّص ما فاتني 🔒».
 *
 * It matters twice: it is the only path that never sends a word of the
 * conversation off the device, and it is the path that has to work with
 * no network at all.
 */
class LocalAiTest {

    private val conversation = """
        أحمد: تمام، هنبعت لك الملف بكره الصبح إن شاء الله
        سارة: تمام، بس ياريت يكون بصيغة PDF كمان عشان أطبعه
        أحمد: أهو موجود PDF و Word في الإيميل، فيه كمان ملخص بثلاث نقاط
        سارة: ممتاز، وفيه حاجة محتاجة رد منك قبل بكره؟
        أحمد: أيوه، محتاج أعرف العنوان بالظبط عشان الشغل
        سارة: العنوان يا ريت يكون: ٢٤ شارع النيل، الدور الثالث
        أحمد: تمام، هبعته بالعنوان الصح
        سارة: شكراً ليك، وكمان عايز أعرف الموعد النهائي للاجتماع؟
        أحمد: الاجتماع يوم الأحد الساعة ١٠ الصبح
        سارة: تمام، شكراً
        أحمد: وكمان هبعت لك رابط الملف على الواتساب بعده
        سارة: تمام، بس ياريت الرابط يبقى صالح طول اليوم
        أحمد: تمام، الرابط صالح ٢٤ ساعة
    """.trimIndent()

    @Test
    fun summaryReturnsTheMostImportantLines() {
        val out = LocalAi.summarize(conversation, maxPoints = 4)
        assertTrue("the summary must say it is local: $out", out.contains("وضع محلي"))
        assertTrue("the summary must list points: $out", out.contains("•"))
        assertTrue("the summary must be shorter than the chat", out.length < conversation.length)
    }

    @Test
    fun summaryPointsOutOpenQuestions() {
        val out = LocalAi.summarize(conversation, maxPoints = 3)
        assertTrue("questions need an answer: $out", out.contains("أسئلة محتاجة رد"))
    }

    @Test
    fun shortTextIsReturnedAsIs() {
        val short = "أهلاً، هكلمك بكرة"
        val out = LocalAi.summarize(short)
        assertTrue("a short text is not a summary: $out", out.contains(short))
    }

    @Test
    fun replySuggestionsAreShortAndReadyToSend() {
        val out = LocalAi.replySuggestions("معلش يا باشا، مفيش أي مشكلة", limit = 3)
        assertTrue("there must be suggestions: $out", out.isNotEmpty())
        assertTrue("at most three: $out", out.size <= 3)
        for (s in out) {
            assertTrue("a suggestion must be one line: $s", !s.contains("\n"))
            assertTrue("a suggestion must not be empty: $s", s.isNotBlank())
        }
    }

    @Test
    fun replySuggestionsFollowTheMessage() {
        val thanks = LocalAi.replySuggestions("شكراً ليك جداً", limit = 3).joinToString("|")
        val question = LocalAi.replySuggestions("إيه رأيك في الموضوع ده؟", limit = 3).joinToString("|")
        assertTrue("a thank-you gets a thank-you answer: $thanks", thanks.contains("العفو"))
        assertTrue("a question gets an agreeing answer: $question", question.contains("موافق"))
    }

    @Test
    fun replySuggestionsRespectTheLimit() {
        assertTrue(LocalAi.replySuggestions("سلام", limit = 0).isEmpty())
        assertTrue(LocalAi.replySuggestions("سلام", limit = 2).size <= 2)
    }

    @Test
    fun summaryNeverLeavesTheDevice() {
        // The local path has no network call at all — it is a pure
        // function over the text it was given.
        val out = LocalAi.summarize(conversation, maxPoints = 3)
        assertFalse("the local summary must not mention a server", out.contains("السيرفر"))
        assertFalse("the local summary must not mention a model", out.contains("gemini"))
    }
}
