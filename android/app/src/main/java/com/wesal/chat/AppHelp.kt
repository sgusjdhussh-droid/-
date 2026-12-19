package com.wesal.chat

/**
 * What the assistant knows about THIS app.
 *
 * The AI is the owner's helper inside Wesal — so it has to know how
 * Wesal works. A question like "how do I log in?" or "how do I change
 * my number?" is answered from here: instantly, without the network,
 * and in a couple of lines.
 *
 * The answers are short ON PURPOSE. The user asked for short and
 * useful replies, not a manual.
 *
 * The class is deliberately free of Android APIs so the exact same code
 * can be exercised by a JVM test in CI.
 */
object AppHelp {

    /**
     * One thing the app can explain.
     *
     * @param keywords specific phrases that mean this topic.
     * @param hints    words that show the user is asking HOW to do
     *                 something in the app. A bare keyword on its own
     *                 is not enough — "الحساب" could be about maths.
     */
    data class Topic(
        val keywords: List<String>,
        val hints: List<String>,
        val answer: String
    )

    /** Words that mean "how do I do this in the app". */
    private val HOW_WORDS = listOf(
        "ازاي", "كيف", "فين", "عمل", "تعمل", "ممكن", "مين", "امتى",
        "ليه", "لييه", "التطبيق", "البرنامج", "وصال", "المحادثة", "الشاشة", "الصفحة"
    )

    /** The whole knowledge base. */
    val topics: List<Topic> = listOf(
        Topic(
            keywords = listOf(
                "تسجيل الدخول", "تسجيل دخول", "اسجل دخول", "ادخل بحسابي", "سجلني",
                "استرجاع الحساب", "استرجع الحساب", "مفتاح الحساب", "كلمة السر", "رقم مسجل"
            ),
            hints = listOf("تسجيل", "دخول", "سجل", "استرجاع", "استرجع", "كلمة سر", "رقم سر"),
            answer = "🔑 الدخول: اكتب رقمك واسمك (اختياري). لو الرقم مسجّل قبل كده، اكتب كلمة السر بتاعتك وهيرجع حسابك زي ما هو.\n" +
                "كلمة السر 4 حروف أو أكتر وتقبل أرقام وحروف ورموز."
        ),
        Topic(
            keywords = listOf(
                "غير الرقم", "غير رقم", "تغيير الرقم", "تغير الرقم", "اغير الرقم", "اغير رقم",
                "رقم جديد", "تغيير الهاتف", "تغير الهاتف", "بدل الرقم"
            ),
            hints = listOf("رقم", "هاتف", "موبايل", "تغيير", "تغير", "غير"),
            answer = "📱 تغيير الرقم: الإعدادات ⚙️ ← «الحساب» ← «تغيير رقم الهاتف». هيتمسح الحساب والمحادثات المرسلة بالرقم القديم، وبعدها تقدر تسجّل رقم جديد."
        ),
        Topic(
            keywords = listOf("قفل التطبيق", "قفل البرنامج", "اقفل التطبيق", "قفل الشاشة", "رمز التطبيق"),
            hints = listOf("قفل", "رمز", "سري", "تطبيق", "برنامج"),
            answer = "🔒 قفل التطبيق: الإعدادات ⚙️ ← «الخصوصية» ← «قفل التطبيق». بتختار رمز من 4 أرقام، والتطبيق بيطلب منك الرمز بعد ما تقعد 45 ثانية بره."
        ),
        Topic(
            keywords = listOf("قفل المحادثة", "اقفل المحادثة", "قفل الشات", "قفل شات", "محادثة مقفولة", "محمي المحادثة", "قفل محادثة"),
            hints = listOf("قفل", "محادثة", "شات", "رمز", "سري"),
            answer = "🔐 قفل المحادثة: داخل المحادثة ← زر «المزيد» ⋮ ← «قفل المحادثة». بتعمل رمز خاص بالمحادثة دي (مختلف عن قفل التطبيق) — والمحادثة تفتح بالرمز بس."
        ),
        Topic(
            keywords = listOf("انشر حالة", "نشر حالة", "حالاتي", "ستوري", "ستوريات", "حالة جديدة", "حالاتك"),
            hints = listOf("حالة", "ستوري", "نشر", "الجمهور"),
            answer = "✨ الحالات: التبويب «الحالة» في الشريط تحت. «＋ حالتك» تنشر صورة أو فيديو، والجمهور تختاره (كل الأصدقاء / ناس معينة / الكل إلا ناس معينة). الحالة بتفضل 12 ساعة."
        ),
        Topic(
            keywords = listOf("مكالمة", "اتصال", "اتصل", "رنين", "رد على المكالمة", "مكالمة صوتية"),
            hints = listOf("مكالمة", "اتصال", "اتصل", "رنين", "صوت"),
            answer = "📞 المكالمات: زرار ☎ في أول المحادثة (فوق). بتيجي من غير ما تفتح المحادثة، والرنن بيشتغل وانت في أي شاشة — والدوس على «اقبل» بيرد."
        ),
        Topic(
            keywords = listOf("سرعة المزامنة", "التوصيل الفوري", "مزامنة", "بتتأخر", "ماوصلش", "مش وصلني", "مش بتيجي", "التوصيل بطيء", "سرعة"),
            hints = listOf("مزامنة", "سرعة", "بطيء", "تأخر", "تاخدت", "اسرع", "يوصل", "دلوقتي"),
            answer = "⚡ السرعة: الإعدادات ⚙️ ← «المحادثة» ← «⚡ سرعة المزامنة». «سريع» هو الافتراضي؛ لو الرسالة بتتأخر، اكسر الشريط وارجع تاني."
        ),
        Topic(
            keywords = listOf("اخر ظهور", "اخر ظهور", "آخر مرة شفته", "مش متاح", "متاح دلوقتي", "شغال", "اونلاين", "أونلاين"),
            hints = listOf("ظاهر", "حضور", "متاح", "شغال", "اونلاين", "وقت"),
            answer = "🕐 آخر ظهور: تحت اسم الشخص في المحادثة. لمسة على النقطة الصغيرة، أو دوس مطوّل على الاسم، بيبانلك الوقت بالظبط."
        ),
        Topic(
            keywords = listOf("حظرني", "حظر", "منعني", "بلوك", "block", "يكلمني"),
            hints = listOf("حظر", "منع", "بلوك", "ممنوع", "مش بيرد"),
            answer = "🚫 الحظر: جوّه المحادثة ← زر «المزيد» ⋮ ← «حظر الاتصال». لو الطرف التاني حظرك، هيبان شريط فوق المحادثة."
        ),
        Topic(
            keywords = listOf("الغاء الصداقة", "إلغاء الصداقة", "شيل الصديق", "احذف الصديق", "مايظهرش تاني", "صديقي ظلع", "اجيها من اصدقائي"),
            hints = listOf("صداقة", "صديق", "اصدقاء", "يلغي", "احذف", "شيل", "يظهر"),
            answer = "👥 الأصدقاء: شاشة «الأصدقاء» في الشريط تحت. «إلغاء الصداقة» بتمسح العلاقة نهائيًا، والشخص مش هيبانلك تاني."
        ),
        Topic(
            keywords = listOf("نسخة احتياطية", "bakup", "backup", "نسخة", "احفظ حسابي", "استرجاع الحفظ"),
            hints = listOf("نسخة", "احتياطي", "نسخ", "حفظ", "استرجاع", "فايل", "ملف"),
            answer = "💾 نسخة احتياطية: الإعدادات ⚙️ ← «الأدوات» ← «نسخة احتياطية مشفرة». بتعمل ملف بكلمة سر، وبترجّعه على أي موبايل."
        ),
        Topic(
            keywords = listOf("رسالة صوتية", "توجيه رسالة", "ابعت الصوت", "صوتية", "تسجيل صوتي", "Voice"),
            hints = listOf("صوت", "صوتي", "رسالة", "توجيه", "ابعت", "ogg", "mp3", "m4a", "تسجيل"),
            answer = "🎤 رسالة صوتية: دوس مطوّل على الرسالة الصوتية ← «🎤 ابعت الصوت لحد تاني»، واختار الشخص بالاسم.\n" +
                "الصوت نفسه ملف صوتي (‎.ogg‎ أو ‎.m4a‎) — تقدر تستبدله بتسجيلك قبل ما تبعته."
        ),
        Topic(
            keywords = listOf("مرفق", "الملفات", "رفع ملف", "ستيكر", "gif", "موقعي", "استطلاع", "الاستطلاع"),
            hints = listOf("ملف", "مرفق", "صورة", "ستيكر", "ملفات", "موقع", "استطلاع"),
            answer = "📎 الإرفاق: زرار 📎 جنب خانة الكتابة. فيه المعرض، الكاميرا، موسيقى، GIF، استطلاع، موقع، وملف من الجهاز أو من Google Drive."
        ),
        Topic(
            keywords = listOf("تسجيل رسالة", "اسجل صوتي", "زرار الميك", "صوت مسجل", "سجل رسالة"),
            hints = listOf("تسجيل", "سجل", "صوت", "ميك", "رسالة"),
            answer = "🎙️ التسجيل: دوس مطوّل على زرار الميك 🎤 في المحادثة، أو اسحب لفوق عشان تبعته."
        ),
        Topic(
            keywords = listOf("تثبيت", "مثبت", "الرسايل المثبتة", "مفضل", "favorite", "المفضلة"),
            hints = listOf("مثبت", "مفضل", "مفضلة", "تثبيت", "فوق"),
            answer = "📌 التثبيت: دوس مطوّل على الرسالة ← «تثبيت في المحادثة». والرسايل المهمة تفضل فوق."
        ),
        Topic(
            keywords = listOf("صوري الشخصيه", "صورتك", "تغيير الصوره", "البروفايل", "صورتي"),
            hints = listOf("بروفايل", "صورة", "حط", "احط"),
            answer = "📷 صورتك الشخصية: من الإعدادات ⚙️ ← «حسابي» ← «اختيار صورة من الجهاز». اختَر صورة، حرّك إطار القص، ثم اعتمدها لتظهر في حسابك."
        )
    )

    /**
     * Normalizes Arabic so that "أغيّر", "تغير" and "غير" can be
     * compared: no tashkeel, no hamza on alef, ta-marbuta and alef
     * maqsura folded to their simple forms.
     */
    private fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch.code in 0x064B..0x0652 || ch.code == 0x0670 -> Unit // tashkeel
                ch == '\u0640' -> Unit // tatweel
                ch == '\u0623' || ch == '\u0625' || ch == '\u0622' || ch == '\u0627' -> sb.append('\u0627')
                ch == '\u0629' -> sb.append('\u0647')
                ch == '\u0649' -> sb.append('\u064A')
                ch == '\u0624' -> sb.append('\u0648')
                ch == '\u0626' -> sb.append('\u064A')
                ch == '\u0621' -> sb.append('\u0627')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    /**
     * The answer to a question about the app — or null when the
     * question is not about the app at all.
     */
    fun answer(question: String): String? {
        val q = norm(question.trim())
        if (q.isBlank()) return null

        // 1) A specific phrase of the topic: strong evidence. The
        //    longest phrase wins, so "غير الرقم" beats a short word.
        var best: Topic? = null
        var bestScore = 0
        for (t in topics) {
            var score = 0
            for (k in t.keywords) {
                val nk = norm(k)
                if (nk.isNotEmpty() && q.contains(nk)) score += nk.length
            }
            if (score > bestScore) {
                bestScore = score
                best = t
            }
        }
        if (best != null) return best.answer

        // 2) A topic word plus a "how do I" word: good evidence.
        val hasHow = HOW_WORDS.any { q.contains(norm(it)) }
        if (hasHow) {
            for (t in topics) {
                if (t.hints.any { h -> q.contains(norm(h)) }) return t.answer
            }
        }
        return null
    }

    /** The questions the app can answer right away (for the hint chips). */
    fun suggestions(): List<String> = listOf(
        "إزاي أسجل دخول؟",
        "إزاي أغيّر رقمي؟",
        "إزاي أقفل محادثة؟",
        "إزاي أنشر حالة؟",
        "ليه التوصيل بطيء؟",
        "إزاي ألغي صداقة؟"
    )
}
