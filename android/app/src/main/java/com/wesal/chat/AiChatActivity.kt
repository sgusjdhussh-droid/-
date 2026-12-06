package com.wesal.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityAiChatBinding
import kotlinx.coroutines.launch

/**
 * Wesal AI assistant: free with no key (online free services with automatic
 * failover to the on-device LocalAi), optional own API key.
 * It only processes text the user types/pastes here — it never reads chats.
 */
class AiChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityAiChatBinding
    private lateinit var store: LocalStore
    private val history = ArrayList<Pair<String, String>>()
    private var sending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAiChatBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = LocalStore(this)
        WesalApp.guardWithLock(this)

        history.addAll(store.getAiHistory())
        if (history.isEmpty()) {
            addBubble(
                "ai",
                "أهلاً! أنا مساعد وصال 🤖\n" +
                    "أقدر أترجم، ألخّص، أعيد صياغة كلامك، أقترح ردود، وأحسب — اكتب أو الصق أي نص تحت.\n" +
                    "✨ مجاني بالكامل ومن غير مفتاح، ولو النت قطع بكمل على جهازك من غير إنترنت.\n" +
                    "🔒 ملحوظة خصوصية: أنا مش بقرأ محادثاتك لوحدي أبداً؛ بشتغل بس على النص اللي تبعته هنا بنفسك.",
                animate = false
            )
        } else {
            for ((role, text) in history) addBubble(role, text, animate = false)
        }
        updateProviderLabel()
        scrollDown()

        b.btnAiBack.setOnClickListener {
            finish()
            overridePendingTransition(R.anim.activity_close_enter, R.anim.activity_close_exit)
        }
        b.btnAiSettings.setOnClickListener { showAiSettings() }
        b.btnAiSend.setOnClickListener { sendCurrent() }

        // quick-action chips transform the text in the composer
        val chips = listOf(
            "✍️ أعد الصياغة" to { t: String -> AiHelper.buildRewritePrompt(t) },
            "🌐 ترجم EN" to { t: String -> AiHelper.buildTranslatePrompt(t, toEnglish = true) },
            "🌐 ترجم عربي" to { t: String -> AiHelper.buildTranslatePrompt(t, toEnglish = false) },
            "📝 لخّص" to { t: String -> AiHelper.buildSummaryPrompt(t) },
            "💡 اقترح رد" to { t: String -> AiHelper.buildReplySuggestPrompt(t) }
        )
        for ((label, transform) in chips) {
            val chip = TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.brand_primary))
                setBackgroundResource(R.drawable.bg_sticker_chip)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    val input = b.etAiInput.text?.toString()?.trim().orEmpty()
                    if (input.isBlank()) {
                        Toast.makeText(this@AiChatActivity, "اكتب أو الصق النص الأول ✍️", Toast.LENGTH_SHORT).show()
                    } else {
                        b.etAiInput.text?.clear()
                        sendPrompt(transform(input), displayText = input)
                    }
                }
            }
            b.aiChips.addView(chip)
        }

        intent.getStringExtra(EXTRA_PREFILL)?.takeIf { it.isNotBlank() }?.let { prefill ->
            b.etAiInput.setText(prefill)
            b.etAiInput.setSelection(prefill.length)
        }
    }

    private fun updateProviderLabel() {
        b.tvAiProvider.text = when (store.getAiProvider()) {
            AiHelper.PROVIDER_GEMINI -> "Gemini بمفتاحك الخاص 🔑"
            AiHelper.PROVIDER_GROQ -> "Groq بمفتاحك الخاص 🔑"
            AiHelper.PROVIDER_OPENAI -> "OpenAI بمفتاحك الخاص 🔑"
            else -> "مجاني ✨ أونلاين + محلي بدون إنترنت"
        }
    }

    private fun sendCurrent() {
        val input = b.etAiInput.text?.toString()?.trim().orEmpty()
        if (input.isBlank()) return
        b.etAiInput.text?.clear()
        sendChat(input)
    }

    /** Multi-turn chat: real conversation history goes to the provider chain. */
    private fun sendChat(userText: String) {
        if (sending) return
        sending = true
        val pastHistory = ArrayList(history)
        addBubble("user", userText, animate = true)
        history.add("user" to userText)
        val typingBubble = addTypingBubble()
        lifecycleScope.launch {
            val res = AiHelper.chat(store, pastHistory, userText)
            typingBubble?.let { b.aiMessages.removeView(it) }
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    addBubble("ai", res.data, animate = true)
                    history.add("ai" to res.data)
                }
                is ApiResult.Error -> addBubble("ai", "⚠️ ${res.message}", animate = true)
            }
            store.saveAiHistory(history)
            scrollDown()
        }
    }

    private fun sendPrompt(prompt: String, displayText: String) {
        if (sending) return
        sending = true
        addBubble("user", displayText, animate = true)
        history.add("user" to displayText)
        val typingBubble = addTypingBubble()
        lifecycleScope.launch {
            val res = AiHelper.ask(store, prompt)
            typingBubble?.let { b.aiMessages.removeView(it) }
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    addBubble("ai", res.data, animate = true)
                    history.add("ai" to res.data)
                }
                is ApiResult.Error -> addBubble("ai", "⚠️ ${res.message}", animate = true)
            }
            store.saveAiHistory(history)
            scrollDown()
        }
    }

    private fun addBubble(role: String, text: String, animate: Boolean): TextView {
        val isUser = role == "user"
        val tv = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextIsSelectable(true)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                topMargin = dp(8)
            }
            if (isUser) {
                setBackgroundResource(R.drawable.bg_bubble_out)
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_on_bubble_out))
            } else {
                setBackgroundResource(R.drawable.bg_bubble_in)
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_on_bubble_in))
            }
            setOnLongClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Wesal AI", text))
                Toast.makeText(this@AiChatActivity, "تم النسخ ✓", Toast.LENGTH_SHORT).show()
                true
            }
        }
        b.aiMessages.addView(tv)
        if (animate) UiKit.animateEntrance(tv, fromEnd = true)
        scrollDown()
        return tv
    }

    private fun addTypingBubble(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_bubble_in)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.START
                topMargin = dp(8)
            }
        }
        val label = TextView(this).apply {
            text = "بيفكّر"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_secondary))
        }
        val dots = TypingDotsView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(14)).apply { marginStart = dp(6) }
        }
        row.addView(label)
        row.addView(dots)
        dots.start()
        b.aiMessages.addView(row)
        scrollDown()
        return row
    }

    private fun showAiSettings() {
        val providers = arrayOf(
            "✨ مجاني بالكامل (من غير مفتاح) — أونلاين + محلي",
            "🔑 Google Gemini (مفتاح مجاني من AI Studio)",
            "🔑 Groq (مفتاح مجاني)",
            "🔑 OpenAI (مدفوع)"
        )
        val values = arrayOf(
            AiHelper.PROVIDER_POLLINATIONS, AiHelper.PROVIDER_GEMINI,
            AiHelper.PROVIDER_GROQ, AiHelper.PROVIDER_OPENAI
        )
        val checked = values.indexOf(store.getAiProvider()).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("مصدر الذكاء الاصطناعي")
            .setSingleChoiceItems(providers, checked) { dlg, which ->
                store.setAiProvider(values[which])
                updateProviderLabel()
                dlg.dismiss()
                if (which > 0) promptApiKey()
            }
            .setPositiveButton("مفتاح API") { _, _ -> promptApiKey() }
            .setNeutralButton("🗑️ مسح المحادثة") { _, _ ->
                history.clear()
                store.saveAiHistory(history)
                b.aiMessages.removeAllViews()
                addBubble("ai", "بدأنا من جديد ✨ اسألني أي حاجة.", animate = true)
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun promptApiKey() {
        val input = EditText(this).apply {
            hint = "الصق مفتاح API هنا"
            setText(store.getAiApiKey())
            setSingleLine(true)
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(TextView(this@AiChatActivity).apply {
                text = "المفتاح بيتحفظ على جهازك بس ومش بيتبعت لأي مكان غير خدمة الذكاء اللي اخترتها."
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_secondary))
                setPadding(0, dp(8), 0, 0)
            })
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("مفتاح API 🔑")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                store.setAiApiKey(input.text?.toString()?.trim().orEmpty())
                Toast.makeText(this, "تم الحفظ ✓", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun scrollDown() {
        b.aiScroll.post { b.aiScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PREFILL = "extra_ai_prefill"
    }
}
