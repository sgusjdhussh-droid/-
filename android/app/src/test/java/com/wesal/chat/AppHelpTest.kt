package com.wesal.chat

/**
 * The assistant has to know the app: signing in, changing the number,
 * locking chats... and it has to answer SHORT. These tests pin both.
 */
class AppHelpTest {

    private fun assertTrue(cond: Boolean, msg: String) {
        if (!cond) throw AssertionError(msg)
    }

    private fun assertNotNull(v: String?, msg: String) {
        if (v == null) throw AssertionError(msg)
    }

    fun runAll() {
        // --- questions about the app are answered -------------------
        assertNotNull(AppHelp.answer("إزاي أسجل دخول؟"), "sign-in question must be answered")
        assertNotNull(AppHelp.answer("كيف أغيّر رقم الهاتف؟"), "change-number question must be answered")
        assertNotNull(AppHelp.answer("ازاي اقفل المحادثة؟"), "chat lock question must be answered")
        assertNotNull(AppHelp.answer("إزاي أنشر حالة؟"), "status question must be answered")
        assertNotNull(AppHelp.answer("ليه التوصيل بطيء؟"), "speed question must be answered")
        assertNotNull(AppHelp.answer("إزاي ألغي صداقة؟"), "friend removal question must be answered")
        assertNotNull(AppHelp.answer("كيف اقفل التطبيق؟"), "app lock question must be answered")

        // the answer must say where to go
        val changeNumber = AppHelp.answer("كيف أغيّر رقم الهاتف؟")!!
        assertTrue(changeNumber.contains("تغيير رقم الهاتف"), "change-number answer must name the path")
        val signIn = AppHelp.answer("إزاي أسجل دخول؟")!!
        assertTrue(signIn.contains("كلمة السر"), "sign-in answer must mention the password")

        // --- questions that are NOT about the app are left alone ---
        assertTrue(AppHelp.answer("اكتبلي ايميل رسمي لعميل") == null, "an email request is not an app question")
        assertTrue(AppHelp.answer("اشرحلي ايه هو السعر العادل") == null, "a business question is not an app question")
        assertTrue(AppHelp.answer("ما هو المترplex؟") == null, "a maths question is not an app question")
        assertTrue(AppHelp.answer("") == null, "an empty question has no answer")
        assertTrue(AppHelp.answer("ما حالة الجو اليوم؟") == null, "a weather question is not an app question")

        // --- answers are short --------------------------------------
        for (q in listOf(
            "إزاي أسجل دخول؟", "كيف أغيّر رقم الهاتف؟", "إزاي أقفل محادثة؟",
            "إزاي أنشر حالة؟", "ليه التوصيل بطيء؟", "إزاي ألغي صداقة؟"
        )) {
            val a = AppHelp.answer(q)!!
            assertTrue(a.length <= 400, "the answer for '$q' is too long (${a.length} chars)")
            assertTrue(a.length >= 30, "the answer for '$q' is too short")
        }

        // --- every topic has an answer and suggestions are unique ---
        assertTrue(AppHelp.topics.isNotEmpty(), "the knowledge base must not be empty")
        val dup = AppHelp.suggestions().groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue(dup.isEmpty(), "the suggestion chips must be unique")

        println("ALL ${AppHelpTest::class.java.simpleName} TESTS PASSED")
    }
}

fun main() {
    AppHelpTest().runAll()
}
