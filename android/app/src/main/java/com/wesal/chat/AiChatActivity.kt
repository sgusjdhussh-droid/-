package com.wesal.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityAiChatBinding
import com.wesal.chat.databinding.ItemAiAiBinding
import com.wesal.chat.databinding.ItemAiImageBinding
import com.wesal.chat.databinding.ItemAiProgressBinding
import com.wesal.chat.databinding.ItemAiTypingBinding
import com.wesal.chat.databinding.ItemAiUserBinding
import com.wesal.chat.databinding.SheetAiInfoBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Wesal AI assistant — a normal chat screen (RecyclerView like every chat).
 * Free with no key: online free services fail over automatically to the
 * on-device LocalAi, so it never stops answering. Optional own API key.
 * It only processes text the user types/pastes here — it never reads chats.
 */
class AiChatActivity : AppCompatActivity() {

    private sealed interface AiRow {
        data class User(val text: String) : AiRow
        /** [source] = the engine that actually answered (blank = not a model answer). */
        data class Ai(val text: String, val source: String = "") : AiRow
        data class AiImage(val fileName: String, val prompt: String) : AiRow
        data class Generating(val label: String, val pct: Int) : AiRow
        data object Typing : AiRow
    }

    private lateinit var b: ActivityAiChatBinding
    private lateinit var store: LocalStore
    private val history = ArrayList<Pair<String, String>>()
    private val rows = ArrayList<AiRow>()
    private val aiBitmapCache = HashMap<String, android.graphics.Bitmap>()
    private var sending = false

    // ---- voice: record -> AI listens -> AI speaks back (voice notes + call) ----
    private var aiRecorder: MediaHelper.VoiceRecorder? = null
    private var aiRecording = false
    private var recSeconds = 0
    private var callActive = false
    private var mediaPlayer: MediaPlayer? = null
    private var deviceTts: TextToSpeech? = null
    private var deviceTtsReady = false
    private var pendingSpeakDone: (() -> Unit)? = null
    private var orbPulse: android.animation.ObjectAnimator? = null
    private var callSawSpeech = false
    private var callLastSpeechMs = 0L
    private val recHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val callSilenceTick = object : Runnable {
        override fun run() {
            if (!callActive || !aiRecording) return
            val amp = aiRecorder?.currentAmplitude() ?: 0
            val now = System.currentTimeMillis()
            if (amp > 900) {
                callSawSpeech = true
                callLastSpeechMs = now
            }
            val silentLongEnough = callSawSpeech && now - callLastSpeechMs > 1600L
            if (silentLongEnough || recSeconds >= 45) {
                finishAiRecording()
                return
            }
            recHandler.postDelayed(this, 200L)
        }
    }
    private val recTick = object : Runnable {
        override fun run() {
            if (!aiRecording) return
            recSeconds++
            val label = "%d:%02d".format(recSeconds / 60, recSeconds % 60)
            b.tvAiRecTimer.text = label
            if (callActive) b.tvCallStatus.text = "🎙️ بيسمعك... $label — دوس تاني للإرسال"
            recHandler.postDelayed(this, 1000L)
        }
    }

    private val aiMicPermLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) beginAiRecording()
        else Toast.makeText(this, "لازم إذن المايك عشان تسجل 🎙️", Toast.LENGTH_SHORT).show()
    }

    private val animatedRows = HashSet<Int>()

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is AiRow.User -> 0
            is AiRow.Ai -> 1
            is AiRow.AiImage -> 3
            is AiRow.Generating -> 4
            AiRow.Typing -> 2
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return when (viewType) {
                0 -> object : RecyclerView.ViewHolder(ItemAiUserBinding.inflate(inflater, parent, false).root) {}
                1 -> object : RecyclerView.ViewHolder(ItemAiAiBinding.inflate(inflater, parent, false).root) {}
                3 -> object : RecyclerView.ViewHolder(ItemAiImageBinding.inflate(inflater, parent, false).root) {}
                4 -> object : RecyclerView.ViewHolder(ItemAiProgressBinding.inflate(inflater, parent, false).root) {}
                else -> object : RecyclerView.ViewHolder(ItemAiTypingBinding.inflate(inflater, parent, false).root) {}
            }
        }

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is AiRow.User -> {
                    val vb = ItemAiUserBinding.bind(holder.itemView)
                    vb.tvAiUserText.text = row.text
                    copyOnLongPress(vb.tvAiUserText, row.text)
                    if (animatedRows.add(position)) UiKit.animateEntrance(holder.itemView, fromEnd = true)
                }
                is AiRow.Ai -> {
                    val vb = ItemAiAiBinding.bind(holder.itemView)
                    vb.tvAiAiText.text = row.text
                    if (row.source.isBlank()) {
                        vb.tvAiAiSource.visibility = View.GONE
                    } else {
                        vb.tvAiAiSource.visibility = View.VISIBLE
                        vb.tvAiAiSource.text = "المصدر: ${row.source}"
                        vb.tvAiAiSource.setOnClickListener { showAiInfoSheet() }
                        Motion.pressable(vb.tvAiAiSource)
                    }
                    try {
                        android.text.util.Linkify.addLinks(
                            vb.tvAiAiText, android.text.util.Linkify.WEB_URLS
                        )
                        vb.tvAiAiText.movementMethod =
                            android.text.method.LinkMovementMethod.getInstance()
                    } catch (_: Throwable) {
                    }
                    copyOnLongPress(vb.tvAiAiText, row.text)
                    vb.btnAiSpeak.setOnClickListener { speakReply(row.text, force = true) }
                    vb.btnAiFile.setOnClickListener { saveAiTextAsFile(row.text) }
                    Motion.pressable(vb.btnAiSpeak)
                    Motion.pressable(vb.btnAiFile)
                    if (animatedRows.add(position)) UiKit.animateEntrance(holder.itemView, fromEnd = true)
                }
                is AiRow.AiImage -> {
                    val vb = ItemAiImageBinding.bind(holder.itemView)
                    val file = aiImageFile(row.fileName)
                    val bmp = aiBitmapCache[row.fileName]
                    if (bmp != null) {
                        vb.imgAiGenerated.setImageBitmap(bmp)
                    } else {
                        vb.imgAiGenerated.setImageDrawable(null)
                        val fn = row.fileName
                        lifecycleScope.launch {
                            val decoded = withContext(Dispatchers.Default) {
                                try {
                                    val f = aiImageFile(fn)
                                    if (f.isFile) android.graphics.BitmapFactory.decodeFile(f.absolutePath) else null
                                } catch (_: Throwable) { null }
                            }
                            if (decoded != null) {
                                aiBitmapCache[fn] = decoded
                                val idx = rows.indexOf(row)
                                if (idx >= 0) notifyItemChanged(idx)
                            }
                        }
                    }
                    vb.tvAiImgCaption.text = "🎨 «${row.prompt}» — دوس على الصورة لتكبيرها"
                    Motion.pressable(vb.imgAiGenerated)
                    vb.imgAiGenerated.setOnClickListener {
                        startActivity(
                            Intent(this@AiChatActivity, ImageViewerActivity::class.java)
                                .putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                                .putExtra(ImageViewerActivity.EXTRA_META, "🎨 صورة مولّدة: ${row.prompt}")
                        )
                    }
                    if (animatedRows.add(position)) UiKit.animateEntrance(holder.itemView, fromEnd = false)
                }
                is AiRow.Generating -> {
                    val vb = ItemAiProgressBinding.bind(holder.itemView)
                    vb.tvAiProgressLabel.text = row.label
                    vb.pbAiProgress.progress = row.pct
                }
                AiRow.Typing -> {
                    val vb = ItemAiTypingBinding.bind(holder.itemView)
                    vb.aiTypingDots.start()
                }
            }
        }

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            if (holder.itemViewType == 2) {
                ItemAiTypingBinding.bind(holder.itemView).aiTypingDots.stop()
            }
            super.onViewRecycled(holder)
        }
    }

    private fun copyOnLongPress(view: View, text: String) {
        view.setOnLongClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Wesal AI", text))
            Toast.makeText(this, "تم النسخ ✓", Toast.LENGTH_SHORT).show()
            true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityAiChatBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)
        PaperInk.apply(this, store, b.root)
        WesalApp.guardWithLock(this)

        val lm = LinearLayoutManager(this)
        b.rvAiMessages.layoutManager = lm
        b.rvAiMessages.adapter = adapter

        // Edge-to-edge keyboard handling: lift the whole chat above the IME
        // (same approach as the main chat) so you always see what you type.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(b.aiRoot) { _, insets ->
            val sys = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            b.aiRoot.setPadding(0, sys.top, 0, maxOf(sys.bottom, ime.bottom))
            if (ime.bottom > 0) scrollToEnd(instant = true)
            insets
        }

        history.addAll(store.getAiHistory())
        if (history.isEmpty()) {
            rows.add(
                AiRow.Ai(
                    "أهلاً يا صاحبي! 👋 أنا ${store.getAiName()}.\n" +
                        "📷 وابعتلي صورة من زرار الصورة وهفهمها وأوصفها لك، و🎨 من زرار الفرشة أو اكتب «ارسم...» وأنا أولّد لك صورة من وصفك، وابعت صورة واكتب «عدّلها...» وأنا أعدّلها لك. ولو قلت لي «افتكر إن...» هفتكرها عنك دايمًا 🧠. وتقدر تغيّر اسمي من ⚙️ فوق.\n" +
                        "🌐 أنا على نت كاملة: ابعتلي أي رابط هفتحه واقراه، أو قولي «ابحث عن...» وأنا أدور لك في النت وأجيبلك الإجابة بالمصادر. وكل رد من ردودي تقدر تسمعه 🔊 أو تحفظه ملف 📄 من الزرار اللي تحته.\n" +
                        "🎙️ وابعتلي ريكورد من زرار المايك وهسمعه وأرد عليك — ومن 📞 فوق اعمل معايا مكالمة صوتية كاملة بصوتي العربي، ومن ⚙️ ← المزيد تقدر تغيّر صوتي (طبيعي / بنت / راجل)!\n" +
                        "أقدر أترجم، ألخّص، أعيد صياغة كلامك، أقترح ردود، وأحسب — اكتب أو الصق أي نص تحت.\n" +
                        "✨ مجاني بالكامل ومن غير مفتاح، ولو النت قطع بكمل على جهازك من غير إنترنت.\n" +
                        "🔒 ملحوظة خصوصية: أنا مش بقرأ محادثاتك لوحدي أبداً؛ بشتغل بس على النص اللي تبعته هنا بنفسك."
                )
            )
        } else {
            for ((role, text) in history) {
                val img = if (role == "ai") parseAiImageToken(text) else null
                when {
                    img != null -> rows.add(AiRow.AiImage(img.first, img.second))
                    role == "user" -> rows.add(AiRow.User(text))
                    else -> rows.add(AiRow.Ai(text))
                }
            }
        }
        adapter.notifyDataSetChanged()
        scrollToEnd(instant = true)
        updateProviderLabel()

        b.btnAiBack.setOnClickListener {
            finish()
            overridePendingTransition(R.anim.activity_close_enter, R.anim.activity_close_exit)
        }
        b.btnAiSettings.setOnClickListener { showAiSettings() }
        b.btnAiSend.setOnClickListener { sendCurrent() }
        b.btnAiDraw.setOnClickListener { onDrawButton() }
        Motion.pressable(b.btnAiDraw)
        b.tvAiTitle.text = store.getAiName()
        b.tvAiTitle.setOnClickListener { promptAiName() }
        b.btnAiImage.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("📷 صورة للذكاء")
                .setItems(arrayOf("🖼️ من المعرض", "📸 بكاميرا وصال")) { _, which ->
                    if (which == 0) {
                        aiImagePicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        aiCameraLauncher.launch(android.content.Intent(this, CameraActivity::class.java))
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        b.btnAiImageRemove.setOnClickListener { clearPendingAiImage() }
        b.btnAiEditImage.setOnClickListener {
            val bmp = pendingAiImageBmp ?: return@setOnClickListener
            // Cache file, not the picker URI (read grants get lost
            // between activities and the editor then cannot open it).
            lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) {
                    try {
                        val f = java.io.File(cacheDir, "wesal_ai_src_" + System.currentTimeMillis() + ".jpg")
                        java.io.FileOutputStream(f).use {
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it)
                        }
                        f
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (file == null) {
                    Toast.makeText(this@AiChatActivity, "تعذر تجهيز الصورة للتعديل", Toast.LENGTH_SHORT).show()
                } else {
                    aiEditorLauncher.launch(
                        android.content.Intent(this@AiChatActivity, PhotoEditorActivity::class.java)
                            .putExtra(PhotoEditorActivity.EXTRA_URI, android.net.Uri.fromFile(file).toString())
                    )
                }
            }
        }
        b.btnAiMic.setOnClickListener { checkMicAndRecord() }
        b.btnAiRecDelete.setOnClickListener { cancelAiRecording() }
        b.btnAiRecSend.setOnClickListener { finishAiRecording() }
        // Voice-call UI is disabled; keep ordinary voice replies/microphone controls intact.
        b.btnAiCall.setOnClickListener(null)
        b.btnCallEnd.setOnClickListener(null)
        b.btnCallOrb.setOnClickListener(null)
        updateVoiceToggleIcon()
        b.btnAiVoice.setOnClickListener {
            val on = !store.isAiVoiceReplies()
            store.setAiVoiceReplies(on)
            updateVoiceToggleIcon()
            Toast.makeText(
                this,
                if (on) "🔊 الردود الصوتية شغالة" else "🔇 الردود الصوتية مقفولة",
                Toast.LENGTH_SHORT
            ).show()
            if (!on) stopSpeaking()
        }
        Motion.pressable(b.btnAiSend)
        Motion.pressable(b.btnAiMic)
        Motion.pressable(b.btnAiImage)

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
                setBackgroundResource(R.drawable.bg_reaction_pill)
                minHeight = dp(48)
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

        // Questions about the app itself: the assistant answers them
        // from the app's own knowledge, instantly and briefly.
        for (question in AppHelp.suggestions()) {
            val chip = TextView(this).apply {
                text = question
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_reaction_pill)
                minHeight = dp(48)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    b.etAiInput.text?.clear()
                    sendPrompt(question, displayText = question)
                }
            }
            b.aiChips.addView(chip)
        }

        // Linked to Google: if Gemini is selected but no key yet, ask for the free key once.
        if (store.getAiProvider() == AiHelper.PROVIDER_GEMINI && store.getAiApiKey().isBlank()) {
            b.root.post { promptGeminiKey() }
        }
        intent.getStringExtra(EXTRA_PREFILL)?.takeIf { it.isNotBlank() }?.let { prefill ->
            b.etAiInput.setText(prefill)
            b.etAiInput.setSelection(prefill.length)
        }
    }

    /**
     * The header used to CLAIM one source ("شغال بسيرفر وصال") while a totally
     * different engine might have answered. Now it shows the real source of
     * the last answer, and tapping it opens the transparency sheet.
     */
    private fun updateProviderLabel() {
        val last = AiHelper.sourceLabel(AiHelper.lastSource, AiHelper.lastModel)
        b.tvAiProvider.text = if (last.isNotBlank()) {
            "المصدر: $last"
        } else {
            when (store.getAiProvider()) {
                AiHelper.PROVIDER_GEMINI -> "🌟 مربوط بجوجل Gemini"
                AiHelper.PROVIDER_GROQ -> "Groq بمفتاحك الخاص 🔑"
                else -> "⚡ مجاني — أونلاين + على جهازك"
            }
        }
        b.tvAiProvider.setOnClickListener { showAiInfoSheet() }
    }

    /** Label of the engine that produced the answer we just received. */
    private fun currentSourceLabel(): String =
        AiHelper.sourceLabel(AiHelper.lastSource, AiHelper.lastModel)
            .ifBlank { AiHelper.sourceLabel(AiHelper.SRC_SERVER) }

    private fun addRow(row: AiRow) {
        rows.add(row)
        adapter.notifyItemInserted(rows.size - 1)
        scrollToEnd(instant = false)
    }

    /** Adds or updates the live progress-bar row used by image generation/editing. */
    private fun setProgressRow(label: String, pct: Int) {
        val idx = rows.indexOfLast { it is AiRow.Generating }
        if (idx >= 0) {
            rows[idx] = AiRow.Generating(label, pct)
            adapter.notifyItemChanged(idx)
        } else {
            addRow(AiRow.Generating(label, pct))
        }
    }

    private fun removeProgressRow() {
        val idx = rows.indexOfLast { it is AiRow.Generating }
        if (idx >= 0) {
            rows.removeAt(idx)
            adapter.notifyItemRemoved(idx)
        }
    }

    private fun removeTypingRow() {
        val idx = rows.indexOfLast { it is AiRow.Typing }
        if (idx >= 0) {
            rows.removeAt(idx)
            adapter.notifyItemRemoved(idx)
        }
    }

    private fun scrollToEnd(instant: Boolean) {
        if (rows.isEmpty()) return
        b.rvAiMessages.post {
            if (instant) b.rvAiMessages.scrollToPosition(rows.size - 1)
            else b.rvAiMessages.smoothScrollToPosition(rows.size - 1)
        }
    }

    private fun sendCurrent() {
        val input = b.etAiInput.text?.toString()?.trim().orEmpty()
        if (pendingAiImageB64 != null) {
            b.etAiInput.text?.clear()
            sendImageChat(input)
            return
        }
        if (input.isBlank()) return
        b.etAiInput.text?.clear()
        sendChat(input)
    }

    private val fileHints = listOf(
        "اعمل ملف", "اعملي ملف", "اعملّي ملف", "ابعت ملف", "ابعتلي ملف",
        "نزل ملف", "نزّل ملف", "حولها لملف", "حوّلها لملف", "اعملها ملف",
        "ملف txt", "save as file", "make a file", "send a file"
    )

    private val scheduleHints = listOf("ابعت", "إبعت", "ابعتل", "فكرني", "ذكّرني", "ذكرني", "ابعتله", "ابعت لها")

    private val webHints = listOf(
        "ابحث", "دوّر على", "دور على", "سيرش", "search",
        "أخبار", "اخبار", "النهاردة", "حصل ايه", "إيه حصل", "حصل إيه",
        "سعر الذهب", "سعر الدولار", "أسعار", "اسعار", "الطقس",
        "مين كسب", "نتيجة ماتش", "من النت", "على النت", "معلومات حديثة"
    )

    private val drawHints = listOf("ارسم", "ارسمل", "ولد صورة", "ولّد صورة", "توليد صورة", "اعمل صورة", "اعملي صورة", "draw ")

    /** Multi-turn chat: real conversation history goes to the provider chain. */
    private fun sendChat(userText: String) {
        if (sending) return
        val trimmed = userText.trim()
        if (trimmed.startsWith("افتكر") || trimmed.startsWith("تذكّر") || trimmed.startsWith("تذكر")) {
            var fact = trimmed
                .removePrefix("افتكر").removePrefix("تذكّر").removePrefix("تذكر")
                .trim().trimStart(':', '،', ',').trim()
            if (fact.startsWith("إن ") || fact.startsWith("ان ")) fact = fact.substring(3).trim()
            if (fact.startsWith("إني ")) fact = fact.substring(4).trim()
            if (fact.length >= 3) {
                store.appendAiMemory(fact)
                addRow(AiRow.User(userText))
                history.add("user" to userText)
                val reply = "حاضر يا صاحبي، هفتكر ده دايمًا 🧠: $fact"
                addRow(AiRow.Ai(reply))
                history.add("ai" to reply)
                store.saveAiHistory(history)
                speakReply(reply)
                return
            }
        }
        if (drawHints.any { trimmed.startsWith(it) }) {
            generateImageFlow(trimmed)
            return
        }
        if (fileHints.any { trimmed.contains(it) }) {
            generateFileFlow(trimmed)
            return
        }
        if (scheduleHints.any { userText.contains(it) }) {
            attemptSchedule(userText)
            return
        }
        sending = true
        val pastHistory = ArrayList(history)
        addRow(AiRow.User(userText))
        history.add("user" to userText)
        addRow(AiRow.Typing)
        launchChatReply(userText, pastHistory)
    }

    private fun launchChatReply(userText: String, pastHistory: List<Pair<String, String>>) {
        lifecycleScope.launch {
            var effectiveText = userText
            val url = AiHelper.extractFirstUrl(userText)
            if (url != null) {
                setProgressRow("🌐 بيفتح الرابط وبيقرا محتواه…", 45)
                val fetched = AiHelper.fetchUrlText(url)
                removeProgressRow()
                effectiveText = if (!fetched.isNullOrBlank()) {
                    userText + "\n\n[محتوى الرابط اللي صاحبك بعته ($url) — اقراه كويس وجاوب على أساسه، ولو هتستشهد بحاجة وضح إنها من الرابط]\n" + fetched
                } else {
                    userText + "\n\n[ملحوظة من التطبيق: صاحبك بعت الرابط ده ($url) بس معرفناش نفتحه — اعتذرله بصراحة واطلب منه ينسخ المحتوى لو يقدر]"
                }
            }
            if (url == null && webHints.any { userText.contains(it, ignoreCase = true) }) {
                setProgressRow("🌐 بيدوّر في النت وبيجمع مصادر…", 45)
                val hits = AiHelper.webSearch(userText)
                if (hits.isNotEmpty()) {
                    val firstPage = AiHelper.fetchUrlText(hits.first().url)?.take(3_500)
                    val block = StringBuilder()
                    block.append(userText)
                    block.append("\n\n[نتائج بحث حديثة من الإنترنت — دي مصادرك الأساسية: جاوب بدقة منها، وحط روابط المصادر اللي استخدمتها في آخر ردك]\n")
                    hits.forEachIndexed { i, h ->
                        block.append("${i + 1}) ${h.title}\n${h.url}\n${h.snippet}\n")
                    }
                    if (!firstPage.isNullOrBlank()) {
                        block.append("\n[نص أول مصدر بالتفصيل]\n").append(firstPage)
                    }
                    effectiveText = block.toString()
                } else {
                    effectiveText = userText +
                        "\n\n[ملحوظة من التطبيق: حاولنا ندور في النت وملقيناش نتائج — جاوب من معرفتك ووضّح إنك مش متأكد من حداثة المعلومة]"
                }
                removeProgressRow()
            }
            val res = AiHelper.chat(store, pastHistory, effectiveText)
            removeTypingRow()
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    addRow(AiRow.Ai(res.data, currentSourceLabel()))
                    updateProviderLabel()
                    history.add("ai" to res.data)
                    speakReply(res.data)
                }
                // AiHelper never errors by design (local fallback), but stay safe:
                is ApiResult.Error -> addRow(
                    AiRow.Ai(LocalAi.respond(userText), AiHelper.sourceLabel(AiHelper.SRC_LOCAL))
                )
            }
            store.saveAiHistory(history)
        }
    }

    /**
     * "اعملّي ملف عن كذا" -> the AI writes the content and actually sends
     * it as a downloadable .txt file (share sheet). With no topic, the
     * last AI answer itself becomes the file.
     */
    private fun generateFileFlow(raw: String) {
        var topic = raw
        for (h in fileHints) topic = topic.replace(h, " ")
        topic = topic.replace("عن", " ").replace(":", " ").replace(Regex("\\s+"), " ").trim()
        addRow(AiRow.User(raw))
        history.add("user" to raw)
        if (topic.length < 8) {
            val lastAi = history.lastOrNull { it.first == "ai" }?.second.orEmpty()
            if (lastAi.length > 40) {
                addRow(AiRow.Ai("📄 حوّلت آخر رد لملف — اختر تحفظه أو تبعته من القائمة."))
                history.add("ai" to "حوّلت آخر رد لملف 📄")
                store.saveAiHistory(history)
                saveAiTextAsFile(lastAi)
                return
            }
        }
        sending = true
        addRow(AiRow.Typing)
        lifecycleScope.launch {
            val prompt = if (topic.length >= 8) {
                "اكتب محتوى ملف نصي كامل ومنظم وجاهز للحفظ عن: $topic. اكتب المحتوى نفسه بس (عناوين ونقاط لو ينفع) من غير أي كلام قبله أو بعده."
            } else {
                "اكتب ملفًا نصيًا مفيدًا ومنظمًا عن أهم نصايح تنظيم الوقت والإنتاجية. اكتب المحتوى نفسه بس من غير أي كلام قبله أو بعده."
            }
            val res = AiHelper.ask(store, prompt)
            removeTypingRow()
            sending = false
            val content = (res as? ApiResult.Success)?.data.orEmpty()
            if (content.length < 40) {
                addRow(AiRow.Ai("معلش، مقدرتش أجهز محتوى الملف دلوقتي. جرّب تاني كمان شوية."))
            } else {
                val shown = "📄 جهزت لك الملف" + (if (topic.length >= 8) " عن «$topic»" else "") +
                    " — اختر من القائمة اللي فتحت تحفظه فين أو تبعته لمين."
                addRow(AiRow.Ai(shown))
                history.add("ai" to shown)
                saveAiTextAsFile(content)
            }
            store.saveAiHistory(history)
        }
    }

    /** "ابعت لأحمد الساعة 1 إنه ييجي الدرس" -> a real scheduled message. */
    private fun attemptSchedule(userText: String) {
        sending = true
        val pastHistory = ArrayList(history)
        addRow(AiRow.User(userText))
        history.add("user" to userText)
        addRow(AiRow.Typing)
        lifecycleScope.launch {
            val parsed = AiHelper.extractSchedule(store, userText)
            if (parsed == null) {
                launchChatReply(userText, pastHistory)
            } else {
                removeTypingRow()
                sending = false
                store.saveAiHistory(history)
                confirmSchedule(parsed)
            }
        }
    }

    private fun confirmSchedule(req: AiHelper.ScheduleRequest) {
        val rooms = store.getRooms().filter { !it.isGroup }
        if (rooms.isEmpty()) {
            addRow(AiRow.Ai("معندكش محادثات خاصة لسه أبعت لها ⏰"))
            return
        }
        val matches = rooms.filter {
            it.effectiveTitle().contains(req.toName.trim(), ignoreCase = true)
        }
        val timeStr = java.text.SimpleDateFormat("EEEE d MMMM، h:mm a", java.util.Locale("ar"))
            .format(java.util.Date(req.atMs))
        fun scheduleIn(room: SavedRoom) {
            val clientId = java.util.UUID.randomUUID().toString()
            store.addScheduledMessage(
                ScheduledMessage(room.roomHash, clientId, req.text, req.atMs)
            )
            // Server copy: pg_cron delivers even if this phone is off.
            lifecycleScope.launch {
                val myId = store.getOrCreateDeviceId()
                val smsg = ChatMessage(
                    id = 0L, rev = 0L, clientMsgId = clientId, senderDeviceId = myId,
                    msgType = "text", text = req.text, createdAtMs = System.currentTimeMillis()
                )
                val cipher = withContext(Dispatchers.Default) {
                    val key = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
                    CryptoManager.encryptString(smsg.toPayloadJson(), key)
                }
                SupabaseApi.scheduleMessageServer(
                    room.roomHash, myId, clientId, "text", cipher, req.atMs,
                    store.getMyPhoneHash(), store.getAuthTokenHash()
                )
            }
            val done = "⏰ تمام يا صاحبي! هبعت لـ ${room.effectiveTitle()} $timeStr رسالة: «${req.text}»\n" +
                "(محفوظة على السيرفر — هتتبعت في معادها حتى لو موبايلك مقفول ✓)"
            addRow(AiRow.Ai(done))
            history.add("ai" to done)
            store.saveAiHistory(history)
            speakReply(done)
            Toast.makeText(this, "اتجدولت ⏰✓", Toast.LENGTH_SHORT).show()
        }
        when {
            matches.size == 1 -> {
                val room = matches[0]
                MaterialAlertDialogBuilder(this)
                    .setTitle("⏰ رسالة مجدولة")
                    .setMessage("هبعت لـ ${room.effectiveTitle()} $timeStr:\n«${req.text}»\n\nتمام؟")
                    .setPositiveButton("تمام، جدوِلها ✓") { _, _ -> scheduleIn(room) }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            matches.size > 1 -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle("في أكتر من واحد بالاسم ده — اختر")
                    .setItems(matches.map { it.effectiveTitle() }.toTypedArray()) { _, which ->
                        scheduleIn(matches[which])
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            else -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle("أبعت لمين؟ اختر المحادثة")
                    .setItems(rooms.map { it.effectiveTitle() }.toTypedArray()) { _, which ->
                        scheduleIn(rooms[which])
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
        }
    }

    private fun sendPrompt(prompt: String, displayText: String) {
        if (sending) return
        sending = true
        addRow(AiRow.User(displayText))
        history.add("user" to displayText)
        addRow(AiRow.Typing)
        lifecycleScope.launch {
            val res = AiHelper.ask(store, prompt)
            removeTypingRow()
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    addRow(AiRow.Ai(res.data, currentSourceLabel()))
                    updateProviderLabel()
                    history.add("ai" to res.data)
                    speakReply(res.data)
                }
                is ApiResult.Error -> addRow(
                    AiRow.Ai(LocalAi.respond(displayText), AiHelper.sourceLabel(AiHelper.SRC_LOCAL))
                )
            }
            store.saveAiHistory(history)
        }
    }

    /**
     * «عن وصال AI»: what answered last time, which model the user's own key
     * uses, what the assistant can and cannot do, and the fallback order.
     */
    private fun showAiInfoSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetAiInfoBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        Motion.pressAll(sb.root)

        val last = AiHelper.sourceLabel(AiHelper.lastSource, AiHelper.lastModel)
        sb.tvAiInfoLastSource.text = if (last.isNotBlank()) {
            "آخر رد جا من: $last"
        } else {
            "لسه مفيش رد في المحادثة دي — اسأل حاجة عشان نشوف المصدر الحقيقي."
        }

        val provider = store.getAiProvider()
        val usingKey = provider == AiHelper.PROVIDER_GEMINI || provider == AiHelper.PROVIDER_GROQ
        val hasKey = store.getAiApiKey().isNotBlank()
        if (usingKey && hasKey) {
            val current = store.getAiModel(
                provider,
                if (provider == AiHelper.PROVIDER_GEMINI) AiHelper.DEFAULT_GEMINI_MODEL
                else AiHelper.DEFAULT_GROQ_MODEL
            )
            sb.tvAiInfoModel.text = current
            sb.btnAiPickModel.visibility = View.VISIBLE
            sb.btnAiPickModel.setOnClickListener {
                showAiModelPicker()
                dialog.dismiss()
            }
        } else {
            sb.tvAiInfoModel.text = "لسه مفيش مفتاح خاص — لسه بنستخدم المصادر المجانية"
            sb.btnAiPickModel.visibility = View.GONE
        }

        sb.btnAiRefreshModels.setOnClickListener {
            loadServerModels(sb, force = true)
        }
        loadServerModels(sb, force = false)

        dialog.show()
    }

    /**
     * Shows the server's REAL model status (probed live by the ai-models
     * edge function): which model would serve the next answer, and which
     * models are reachable right now.
     */
    private fun loadServerModels(sb: SheetAiInfoBinding, force: Boolean) {
        sb.tvAiModelsStatus.text = "بنتحقق من السيرفر…"
        sb.llAiModels.removeAllViews()
        lifecycleScope.launch {
            val info = AiHelper.fetchServerModels(force)
            if (!::b.isInitialized) return@launch
            sb.llAiModels.removeAllViews()
            if (info == null) {
                sb.tvAiModelsStatus.text =
                    "مقدرناش نتحقق من السيرفر دلوقتي (نت ضعيف أو الخدمة واقفة) — المصدر الحقيقي للرد بتفضل معروض فوق."
                return@launch
            }
            sb.tvAiModelsStatus.text = "اللي هيجاوبك دلوقتي: ${info.servingModel} (${providerLabel(info.servingProvider)})"
            for (m in info.models) {
                val line = layoutInflater.inflate(R.layout.item_ai_model_status, sb.llAiModels, false)
                line.findViewById<android.widget.TextView>(R.id.tvModelName).text = m.model
                line.findViewById<android.widget.TextView>(R.id.tvModelState).text = when {
                    m.ok -> "✅ شغال • ${m.ms} مللي ثانية"
                    m.note.isNotBlank() -> "✖️ مش شغال (${m.note})"
                    else -> "✖️ مش شغال"
                }
                sb.llAiModels.addView(line)
            }
        }
    }

    private fun providerLabel(provider: String): String = when (provider) {
        "gemini" -> "Gemini"
        "groq" -> "Groq"
        else -> provider
    }

    /** Lets the user pick the exact model for their own key (real ids only). */
    private fun showAiModelPicker() {
        val provider = store.getAiProvider()
        val models = when (provider) {
            AiHelper.PROVIDER_GEMINI -> AiHelper.GEMINI_MODELS
            AiHelper.PROVIDER_GROQ -> AiHelper.GROQ_MODELS
            else -> return
        }
        val current = store.getAiModel(
            provider,
            if (provider == AiHelper.PROVIDER_GEMINI) AiHelper.DEFAULT_GEMINI_MODEL
            else AiHelper.DEFAULT_GROQ_MODEL
        )
        val checked = models.indexOf(current)
        MaterialAlertDialogBuilder(this)
            .setTitle("اختار النموذج")
            .setSingleChoiceItems(models.toTypedArray(), checked) { dlg, which ->
                store.setAiModel(provider, models[which])
                dlg.dismiss()
                Toast.makeText(this, "النموذج: ${models[which]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showAiSettings() {
        val providers = arrayOf(
            "⚡ الأساسي — سيرفر وصال + مجاني، من غير أي مفاتيح",
            "🌟 جوجل Gemini (بمفتاحك المجاني من AI Studio)",
            "🔑 Groq (مفتاح مجاني)"
        )
        val values = arrayOf(
            AiHelper.PROVIDER_POLLINATIONS, AiHelper.PROVIDER_GEMINI,
            AiHelper.PROVIDER_GROQ
        )
        val checked = values.indexOf(store.getAiProvider()).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("مصدر الذكاء الاصطناعي")
            .setSingleChoiceItems(providers, checked) { dlg, which ->
                store.setAiProvider(values[which])
                updateProviderLabel()
                dlg.dismiss()
                if (values[which] != AiHelper.PROVIDER_POLLINATIONS) promptApiKey()
            }
            .setPositiveButton("مفتاح API") { _, _ -> promptApiKey() }
            .setNeutralButton("المزيد") { _, _ -> showAiMoreOptions() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showAiMoreOptions() {
        MaterialAlertDialogBuilder(this)
            .setTitle("إعدادات صاحبك الذكي")
            .setItems(arrayOf("ℹ️ عن وصال AI (المصدر والنماذج والقدرات)", "🧠 اللي فاكره عني", "🔊 صوت الردود والمكالمة", "✏️ اسم صاحبك الذكي", "🎨 مفتاح توليد الصور (أولوية وسرعة)", "🗑️ مسح المحادثة")) { _, which ->
                when (which) {
                    0 -> showAiInfoSheet()
                    1 -> promptAiMemory()
                    2 -> promptAiVoiceStyle()
                    3 -> promptAiName()
                    4 -> promptHordeKey()
                    5 -> {
                        history.clear()
                        store.saveAiHistory(history)
                        rows.clear()
                        animatedRows.clear()
                        aiBitmapCache.clear()
                        adapter.notifyDataSetChanged()
                        addRow(AiRow.Ai("بدأنا من جديد ✨ اسأل صاحبك أي حاجة."))
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    /** Voice style for spoken replies and the voice call (pitch-shaped model voice). */
    private fun promptAiVoiceStyle() {
        val labels = arrayOf(
            "🎙️ مصري طبيعي — صوت راجل (شاكر)",
            "👩 مصري — صوت بنت (سلمى)",
            "👨 مصري أعمق — راجل هادي (شاكر)"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("🔊 صوت الردود والمكالمة")
            .setSingleChoiceItems(labels, store.getAiVoiceStyle()) { dlg, which ->
                store.setAiVoiceStyle(which)
                dlg.dismiss()
                previewVoiceStyle(labels[which])
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    /** Speaks a sample with the chosen style and reports the real engine used. */
    private fun previewVoiceStyle(label: String) {
        val sample = "تمام يا صاحبي، أنا صاحبك الذكي في وصال. ده صوتي الجديد، عجبك كده؟"
        Toast.makeText(this, "بيجهّز معاينة: $label", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val bytes = AiHelper.synthesizeSpeech(sample, store.getAiVoiceStyle())
            if (bytes != null) {
                playWavThen(bytes) {}
                val engine = when (AiHelper.lastTtsSource) {
                    "edge" -> "الصوت المصري العصبي (من جهازك) ✅"
                    "wesal-voice" -> "صوت نموذج Gemini من السيرفر ✅"
                    "ai-chat" -> "صوت السيرفر الاحتياطي ✅"
                    else -> "محرك صوت ✅"
                }
                Toast.makeText(this@AiChatActivity, "المحرك اللي اتكلم: $engine", Toast.LENGTH_LONG).show()
            } else {
                val why = EdgeTts.lastFailure?.take(60)
                Toast.makeText(
                    this@AiChatActivity,
                    "الصوت العصبي مش متاح دلوقتي واشتغل صوت الجهاز" + (why?.let { " ($it)" } ?: ""),
                    Toast.LENGTH_LONG
                ).show()
                speakReply(sample, force = true)
            }
        }
    }

    /** Saves an AI answer as a .txt file and opens the share sheet for it. */
    private fun saveAiTextAsFile(text: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    val dir = java.io.File(cacheDir, "ai_files").apply { mkdirs() }
                    val out = java.io.File(dir, "wesal-ai-${System.currentTimeMillis()}.txt")
                    out.writeText(text, Charsets.UTF_8)
                    out
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                Toast.makeText(this@AiChatActivity, "تعذر حفظ الملف", Toast.LENGTH_LONG).show()
                return@launch
            }
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this@AiChatActivity, packageName + ".fileprovider", file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TEXT, text.take(2_000))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "حفظ رد الذكاء كملف عبر…"))
            } catch (_: Throwable) {
                Toast.makeText(this@AiChatActivity, "تعذرت مشاركة الملف", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** View/edit the facts the buddy remembers; also teach it by typing "افتكر إن…". */
    private fun promptAiMemory() {
        val input = EditText(this).apply {
            hint = "مثال: اسمي أحمد، بشتغل مهندس، بحب الشاي بالنعناع"
            setText(store.getAiMemory())
            setSingleLine(false)
            maxLines = 6
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("🧠 اللي فاكره عنك")
            .setMessage("دي حقائق هيستخدمها في كلامه معاك. تقدر تعدّلها هنا، أو قوله في المحادثة «افتكر إن...» وهو يحفظها.")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                store.setAiMemory(input.text?.toString()?.trim().orEmpty())
                Toast.makeText(this, "اتحفظ 🧠", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("نسيان الكل") { _, _ ->
                store.setAiMemory("")
                Toast.makeText(this, "نسيت كل حاجة 🧠🗑️", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    /** Lets the user rename their AI buddy (default: وصال AI). */
    private fun promptAiName() {
        val input = EditText(this).apply {
            hint = "اسم صاحبك الذكي"
            setText(store.getAiName())
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("✏️ اسم صاحبك الذكي")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isNotBlank()) {
                    store.setAiName(name)
                    b.tvAiTitle.text = name
                    Toast.makeText(this, "بقى اسمي $name 😄", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private val aiCameraLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            val uri = android.net.Uri.fromFile(java.io.File(path))
            lifecycleScope.launch {
                val prepared = withContext(Dispatchers.IO) { prepareAiImage(uri) }
                if (prepared != null) {
                    pendingAiImageB64 = prepared.second
                    pendingAiImageBmp = prepared.first
                    pendingAiImageUri = uri
                    b.imgAiPending.setImageBitmap(prepared.first)
                    b.aiImagePreview.visibility = View.VISIBLE
                } else {
                    Toast.makeText(this@AiChatActivity, "تعذر قراءة الصورة", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private var pendingAiImageB64: String? = null
    private var pendingAiImageBmp: android.graphics.Bitmap? = null
    private var pendingAiImageUri: android.net.Uri? = null

    /** Full photo editor for the pending AI image; the edited file
     *  becomes the image that will be sent. */
    private val aiEditorLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val path = res.data?.getStringExtra(PhotoEditorActivity.EXTRA_RESULT_PATH)
        if (res.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            val uri = android.net.Uri.fromFile(java.io.File(path))
            pendingAiImageUri = uri
            lifecycleScope.launch {
                val prepared = withContext(Dispatchers.IO) { prepareAiImage(uri) }
                if (prepared != null) {
                    pendingAiImageB64 = prepared.second
                    pendingAiImageBmp = prepared.first
                    b.imgAiPending.setImageBitmap(prepared.first)
                    b.aiImagePreview.visibility = View.VISIBLE
                }
            }
        }
    }

    private val aiImagePicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val prepared = withContext(Dispatchers.IO) { prepareAiImage(uri) }
                if (prepared != null) {
                    pendingAiImageB64 = prepared.second
                    pendingAiImageBmp = prepared.first
                    b.imgAiPending.setImageBitmap(prepared.first)
                    b.aiImagePreview.visibility = View.VISIBLE
                } else {
                    Toast.makeText(this@AiChatActivity, "تعذر قراءة الصورة", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Downscales to <=1024px JPEG and base64s it for the vision endpoint. */
    private fun prepareAiImage(uri: android.net.Uri): Pair<android.graphics.Bitmap, String>? = try {
        val original = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            ?: return null
        val maxSide = 800
        val scale = minOf(1f, maxSide.toFloat() / maxOf(original.width, original.height).coerceAtLeast(1))
        val bmp = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(original, (original.width * scale).toInt().coerceAtLeast(1), (original.height * scale).toInt().coerceAtLeast(1), true)
        } else original
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
        bmp to android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    } catch (_: Throwable) { null }

    private fun clearPendingAiImage() {
        pendingAiImageB64 = null
        pendingAiImageBmp = null
        pendingAiImageUri = null
        b.aiImagePreview.visibility = View.GONE
    }

    private fun aiImageDir(): java.io.File = java.io.File(cacheDir, "ai_images").apply { mkdirs() }

    private fun aiImageFile(fileName: String): java.io.File = java.io.File(aiImageDir(), fileName)

    private fun parseAiImageToken(text: String): Pair<String, String>? {
        if (!text.startsWith("[[AIIMG:")) return null
        val rest = text.removePrefix("[[AIIMG:")
        val fileName = rest.substringBefore("]]", "")
        if (fileName.isBlank()) return null
        return fileName to rest.substringAfter("]]", "")
    }

    private val drawStyles = listOf(
        "بدون ستايل" to "",
        "📷 واقعي" to ", photorealistic, ultra detailed, natural lighting",
        "🎨 كرتون" to ", cute cartoon illustration style, vibrant colors",
        "⛩️ أنمي" to ", anime style, studio quality, detailed"
    )
    private var drawStyleIdx = 0

    private fun onDrawButton() {
        val typed = b.etAiInput.text?.toString()?.trim().orEmpty()
        if (typed.isNotBlank()) {
            b.etAiInput.text?.clear()
            generateImageFlow(typed)
            return
        }
        val input = android.widget.EditText(this).apply {
            hint = "اوصف الصورة اللي في دماغك… مثال: قطة لابسة نضارة على البحر وقت الغروب"
            setSingleLine(false)
            maxLines = 3
        }
        val styleGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.HORIZONTAL
            drawStyles.forEachIndexed { idx, (label, _) ->
                addView(android.widget.RadioButton(this@AiChatActivity).apply {
                    text = label
                    id = idx
                    minHeight = dp(48)
                    textSize = 13f
                })
            }
            check(drawStyleIdx)
        }
        val twoCopies = android.widget.CheckBox(this).apply {
            text = "نسختين — أختار منهم الأجمل (بياخد وقت أطول)"
            minHeight = dp(48)
            textSize = 13.5f
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(styleGroup)
            addView(twoCopies)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("🎨 أولّد لك صورة")
            .setView(container)
            .setPositiveButton("ولّد 🎨") { _, _ ->
                val desc = input.text?.toString()?.trim().orEmpty()
                if (desc.isNotBlank()) {
                    drawStyleIdx = styleGroup.checkedRadioButtonId.coerceAtLeast(0)
                    generateImageFlow(desc, drawStyles[drawStyleIdx].second, if (twoCopies.isChecked) 2 else 1)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Text-to-image: user describes it, the AI paints and shows it inline. */
    private fun generateImageFlow(rawPrompt: String, styleSuffix: String = "", copies: Int = 1) {
        if (sending) return
        var prompt = rawPrompt.trim()
        for (hint in drawHints) {
            if (prompt.startsWith(hint)) {
                prompt = prompt.removePrefix(hint).trim().trimStart(':', '：', '-', ' ').trim()
                break
            }
        }
        if (prompt.isBlank()) {
            Toast.makeText(this, "اوصف الصورة الأول 🎨", Toast.LENGTH_SHORT).show()
            return
        }
        sending = true
        addRow(AiRow.User("🎨 ارسم لي: $prompt"))
        history.add("user" to "🎨 طلب توليد صورة: $prompt")
        setProgressRow("🎨 بيجهّز صورتك… 0%", 0)
        Toast.makeText(this, "🎨 جاري توليد الصورة… ممكن تاخد دقيقة", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            var made = 0
            for (copy in 1..copies.coerceIn(1, 2)) {
                val tag = if (copies > 1) " (نسخة $copy من $copies)" else ""
                val bytes = AiHelper.generateImage(store, prompt, styleSuffix) { pct ->
                    runOnUiThread { setProgressRow("🎨 بيرسم صورتك$tag… $pct%", pct) }
                }
                if (bytes == null) break
                val fileName = "ai_${System.currentTimeMillis()}_$copy.jpg"
                val saved = withContext(Dispatchers.IO) {
                    try {
                        aiImageFile(fileName).writeBytes(bytes)
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (saved) {
                    made++
                    addRow(AiRow.AiImage(fileName, prompt))
                    history.add("ai" to "[[AIIMG:$fileName]]$prompt")
                }
            }
            removeProgressRow()
            sending = false
            if (made == 0) {
                addRow(AiRow.Ai("🎨 خدمة توليد الصور مشغولة اللحظة دي. جرّب تاني كمان شوية، أو غيّر الوصف شوية."))
            }
            store.saveAiHistory(history)
        }
    }

    private val editHints = listOf(
        "عدّل", "عدل", "غيّر", "غير الصورة", "حوّل", "حول", "خلّي", "خلي",
        "اجعل", "لوّن", "لون", "شيل", "أزل", "ازل", "edit", "make it", "turn it", "remove"
    )

    /** Img2img: repaints the attached photo per the user's words and shows the result. */
    private fun editImageFlow(imageB64: String, prompt: String) {
        sending = true
        clearPendingAiImage()
        addRow(AiRow.User("🪄 عدّل الصورة: $prompt"))
        history.add("user" to "🪄 طلب تعديل صورة: $prompt")
        setProgressRow("🪄 بيعدّل صورتك… 0%", 0)
        Toast.makeText(this, "🪄 جاري تعديل الصورة… ممكن تاخد دقيقة", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val bytes = AiHelper.editImage(store, imageB64, prompt) { pct ->
                runOnUiThread { setProgressRow("🪄 بيعدّل صورتك… $pct%", pct) }
            }
            removeProgressRow()
            sending = false
            if (bytes != null) {
                val fileName = "ai_edit_${System.currentTimeMillis()}.jpg"
                val saved = withContext(Dispatchers.IO) {
                    try {
                        aiImageFile(fileName).writeBytes(bytes)
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (saved) {
                    addRow(AiRow.AiImage(fileName, "🪄 $prompt"))
                    history.add("ai" to "[[AIIMG:$fileName]]🪄 $prompt")
                } else {
                    addRow(AiRow.Ai("🪄 الصورة اتعدلت بس مقدرتش أحفظها. جرّب تاني."))
                }
            } else {
                addRow(AiRow.Ai("🪄 خدمة تعديل الصور مشغولة اللحظة دي. جرّب تاني كمان شوية."))
            }
            store.saveAiHistory(history)
        }
    }

    /** Sends the pending photo: edit it if the caption asks for an edit, else understand it. */
    private fun sendImageChat(caption: String) {
        val image = pendingAiImageB64 ?: return
        if (sending) return
        val wantsEdit = caption.isNotBlank() && editHints.any { caption.contains(it) }
        if (wantsEdit) {
            editImageFlow(image, caption)
            return
        }
        sending = true
        clearPendingAiImage()
        val pastHistory = ArrayList(history)
        val display = if (caption.isNotBlank()) "📷 $caption" else "📷 صورة"
        addRow(AiRow.User(display))
        history.add("user" to display)
        addRow(AiRow.Typing)
        lifecycleScope.launch {
            val res = AiHelper.chatWithImage(store, pastHistory, caption, image)
            removeTypingRow()
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    addRow(AiRow.Ai(res.data))
                    history.add("ai" to res.data)
                    speakReply(res.data)
                }
                is ApiResult.Error -> addRow(AiRow.Ai("📷 خدمة الصور مشغولة دلوقتي، جرّب تاني كمان شوية"))
            }
            store.saveAiHistory(history)
        }
    }

    // ---------------- voice: listen + speak + call ----------------

    private fun updateVoiceToggleIcon() {
        b.btnAiVoice.setImageResource(
            if (store.isAiVoiceReplies()) R.drawable.ic_sound_on else R.drawable.ic_sound_off
        )
        b.btnAiVoice.alpha = if (store.isAiVoiceReplies()) 1f else 0.55f
    }

    private fun checkMicAndRecord() {
        if (aiRecording) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) beginAiRecording() else aiMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun beginAiRecording() {
        if (aiRecording) return
        if (sending) {
            Toast.makeText(this, "استنى الرد الحالي يخلص 🙏", Toast.LENGTH_SHORT).show()
            return
        }
        stopSpeaking()
        val rec = MediaHelper.VoiceRecorder(this)
        if (!rec.start()) {
            Toast.makeText(this, "تعذر بدء التسجيل", Toast.LENGTH_SHORT).show()
            if (callActive) b.tvCallStatus.text = "دوس على المايك واتكلم 🎙️"
            return
        }
        aiRecorder = rec
        aiRecording = true
        recSeconds = 0
        b.tvAiRecTimer.text = "0:00"
        if (!callActive) {
            b.aiComposer.visibility = View.GONE
            b.aiRecBar.visibility = View.VISIBLE
        } else {
            b.tvCallStatus.text = "🎙️ بيسمعك... اتكلم براحتك"
            setOrbPulsing(true)
            callSawSpeech = false
            callLastSpeechMs = System.currentTimeMillis()
            recHandler.postDelayed(callSilenceTick, 400L)
        }
        b.aiRecWave.start()
        recHandler.postDelayed(recTick, 1000L)
    }

    private fun cancelAiRecording() {
        aiRecorder?.cancel()
        aiRecorder = null
        aiRecording = false
        recHandler.removeCallbacks(recTick)
        recHandler.removeCallbacks(callSilenceTick)
        b.aiRecWave.stop()
        b.aiRecBar.visibility = View.GONE
        if (!callActive) b.aiComposer.visibility = View.VISIBLE
        if (callActive) {
            b.tvCallStatus.text = "دوس على المايك واتكلم 🎙️"
            setOrbPulsing(false)
        }
    }

    private fun finishAiRecording() {
        val rec = aiRecorder ?: return
        aiRecorder = null
        aiRecording = false
        recHandler.removeCallbacks(recTick)
        recHandler.removeCallbacks(callSilenceTick)
        b.aiRecWave.stop()
        b.aiRecBar.visibility = View.GONE
        if (!callActive) b.aiComposer.visibility = View.VISIBLE
        setOrbPulsing(false)
        val data = rec.stopAndRead()
        if (data == null) {
            Toast.makeText(this, "الريكورد قصير أو فاضي — جرّب تاني", Toast.LENGTH_SHORT).show()
            if (callActive) b.tvCallStatus.text = "دوس على المايك واتكلم 🎙️"
            return
        }
        val question = b.etAiInput.text?.toString()?.trim().orEmpty()
        if (question.isNotEmpty()) b.etAiInput.text?.clear()
        sendAiAudio(data.first, data.second, question)
    }

    /** Sends a voice note: the AI listens and answers (and speaks, if voice mode is on). */
    private fun sendAiAudio(bytes: ByteArray, secs: Int, question: String) {
        if (sending) return
        sending = true
        val pastHistory = ArrayList(history)
        val label = "🎙️ رسالة صوتية (%d:%02d)".format(secs / 60, secs % 60)
        addRow(AiRow.User(if (question.isNotBlank()) "$label — $question" else label))
        history.add("user" to label)
        addRow(AiRow.Typing)
        if (callActive) b.tvCallStatus.text = "🤔 سمعتك... بيفكر"
        lifecycleScope.launch {
            val res = AiHelper.chatWithAudio(store, pastHistory, bytes, "audio/mp4", question)
            removeTypingRow()
            sending = false
            when (res) {
                is ApiResult.Success -> {
                    if (res.data.transcript.isNotBlank() && !callActive) {
                        addRow(AiRow.Ai("🎧 سمعتك بتقول: «${res.data.transcript}»"))
                    }
                    addRow(AiRow.Ai(res.data.answer))
                    history.add("ai" to res.data.answer)
                    speakReply(res.data.answer) { if (callActive) startCallListening() }
                }
                is ApiResult.Error -> {
                    addRow(AiRow.Ai("🎙️ خدمة السمع مشغولة دلوقتي، جرّب تاني"))
                    if (callActive) b.tvCallStatus.text = "دوس على المايك واتكلم 🎙️"
                }
            }
            store.saveAiHistory(history)
        }
    }

    private fun voicePitch(): Float = when (store.getAiVoiceStyle()) {
        1 -> 1.30f
        2 -> 0.75f
        else -> 1.0f
    }

    /** Speaks the reply: server model voice first, the device voice as fallback. */
    // v1.69: incrementing this abandons any in-flight chunked narration.
    private var speakGeneration = 0

    private fun speakReply(text: String, force: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!force && !callActive && !store.isAiVoiceReplies()) {
            onDone?.invoke()
            return
        }
        val clean = AiHelper.cleanForSpeech(text)
        if (clean.isBlank()) {
            onDone?.invoke()
            return
        }
        // v1.69: speak the WHOLE reply — previously everything past ~420
        // chars was silently cut mid-sentence. Split at sentence/clause
        // boundaries into <=380-char chunks and play them back-to-back.
        val chunks = chunkForSpeech(clean, 380)
        if (chunks.isEmpty()) {
            onDone?.invoke()
            return
        }
        if (callActive) b.tvCallStatus.text = "🔊 بيرد عليك بصوته..."
        val gen = ++speakGeneration
        speakChunks(chunks, 0, gen, onDone)
    }

    private fun speakChunks(chunks: List<String>, index: Int, gen: Int, onDone: (() -> Unit)?) {
        if (gen != speakGeneration) return
        if (index >= chunks.size) {
            onDone?.invoke()
            return
        }
        val chunk = chunks[index]
        lifecycleScope.launch {
            if (gen != speakGeneration) return@launch
            val wav = AiHelper.synthesizeSpeech(chunk, store.getAiVoiceStyle())
            if (gen != speakGeneration) return@launch
            if (wav != null) {
                playWavThen(wav) {
                    if (gen == speakGeneration) speakChunks(chunks, index + 1, gen, onDone)
                }
            } else {
                if (callActive && index == 0) {
                    b.tvCallStatus.text = "⚠️ الصوت العصبي مش متاح اللحظة دي — بيرد بصوت الجهاز مؤقتًا"
                }
                speakWithDeviceTts(chunk) {
                    if (gen == speakGeneration) speakChunks(chunks, index + 1, gen, onDone)
                }
            }
        }
    }

    /** Splits long text at sentence/clause boundaries into speakable chunks. */
    private fun chunkForSpeech(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val out = ArrayList<String>()
        var rest = text.trim()
        while (rest.length > maxLen) {
            val window = rest.substring(0, maxLen)
            val sentenceCut = maxOf(
                window.lastIndexOf(". "), window.lastIndexOf("؟ "),
                window.lastIndexOf("! "), window.lastIndexOf("، ")
            )
            val cut = when {
                sentenceCut > maxLen / 3 -> sentenceCut + 1
                window.lastIndexOf(' ') > maxLen / 3 -> window.lastIndexOf(' ')
                else -> maxLen
            }
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotBlank()) out.add(rest)
        return out
    }

    private fun playWavThen(bytes: ByteArray, onDone: () -> Unit) {
        try {
            // Stop any previous player WITHOUT abandoning the chunk chain
            // (stopSpeaking() would bump speakGeneration and kill it).
            stopPlayersOnly()
            // Server may return WAV (Gemini) or MP3 (Edge neural voices):
            // name the temp file by its real format so playback never trips.
            val isMp3 = bytes.size > 3 &&
                ((bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) ||
                    (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0))
            val file = java.io.File(cacheDir, "ai_tts_${System.currentTimeMillis()}." + if (isMp3) "mp3" else "wav")
            file.writeBytes(bytes)
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                try { mp.release() } catch (_: Throwable) {}
                if (mediaPlayer === mp) mediaPlayer = null
                file.delete()
                onDone()
            }
            mp.setOnErrorListener { _, _, _ ->
                try { mp.release() } catch (_: Throwable) {}
                if (mediaPlayer === mp) mediaPlayer = null
                file.delete()
                onDone()
                true
            }
            mp.prepare()
            mp.start()
        } catch (_: Throwable) {
            onDone()
        }
    }

    private fun speakWithDeviceTts(text: String, onDone: () -> Unit) {
        ensureDeviceTts()
        val tts = deviceTts
        if (tts == null || !deviceTtsReady) {
            // Voice engine still warming up: don't stall the conversation.
            onDone()
            return
        }
        pendingSpeakDone = onDone
        try {
            tts.setPitch(voicePitch())
        } catch (_: Throwable) {
        }
        val out = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wesal_ai_utterance")
        if (out == TextToSpeech.ERROR) {
            pendingSpeakDone = null
            onDone()
        }
    }

    private fun ensureDeviceTts() {
        if (deviceTts != null) return
        deviceTts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                try { deviceTts?.setLanguage(java.util.Locale("ar")) } catch (_: Throwable) {}
                deviceTtsReady = true
            }
        }
        deviceTts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                runOnUiThread {
                    val cb = pendingSpeakDone
                    pendingSpeakDone = null
                    cb?.invoke()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                runOnUiThread {
                    val cb = pendingSpeakDone
                    pendingSpeakDone = null
                    cb?.invoke()
                }
            }
        })
    }

    private fun stopSpeaking() {
        speakGeneration++
        stopPlayersOnly()
    }

    private fun stopPlayersOnly() {
        pendingSpeakDone = null
        try { mediaPlayer?.stop() } catch (_: Throwable) {}
        try { mediaPlayer?.release() } catch (_: Throwable) {}
        mediaPlayer = null
        try { deviceTts?.stop() } catch (_: Throwable) {}
    }

    // ---------------- voice-call mode ----------------

    private fun startCallMode() {
        if (callActive) return
        callActive = true
        b.callOverlay.visibility = View.VISIBLE
        b.tvCallTitle.text = "مكالمة مع ${store.getAiName()} 📞"
        b.tvCallStatus.text = "👋 بيحيّيك..."
        Motion.pop(b.btnCallOrb)
        // The AI greets first, then starts listening on its own: fully hands-free.
        speakReply("أهلاً بيك! أنا سامعك، اتكلم براحتك وهرد عليك على طول") {
            if (callActive) startCallListening()
        }
    }

    private fun endCallMode() {
        callActive = false
        if (aiRecording) cancelAiRecording()
        stopSpeaking()
        setOrbPulsing(false)
        b.callOverlay.visibility = View.GONE
    }

    private fun onCallOrbTap() {
        if (!callActive) return
        when {
            aiRecording -> finishAiRecording()
            sending -> Unit // thinking: ignore taps
            else -> {
                stopSpeaking()
                checkMicAndRecord()
            }
        }
    }

    /** After the AI finishes speaking in a call, it listens again on its own. */
    private fun startCallListening() {
        if (!callActive || aiRecording || sending) return
        b.tvCallStatus.text = "🎙️ بيسمعك... اتكلم براحتك"
        checkMicAndRecord()
    }

    private fun setOrbPulsing(on: Boolean) {
        orbPulse?.cancel()
        orbPulse = null
        if (!on) {
            b.btnCallOrb.scaleX = 1f
            b.btnCallOrb.scaleY = 1f
            return
        }
        orbPulse = android.animation.ObjectAnimator.ofFloat(b.btnCallOrb, "scaleX", 1f, 1.13f).apply {
            duration = 520L
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { b.btnCallOrb.scaleY = it.animatedValue as Float }
            start()
        }
    }

    override fun onPause() {
        super.onPause()
        if (aiRecording) cancelAiRecording()
        stopSpeaking()
    }

    override fun onDestroy() {
        if (callActive) endCallMode()
        stopSpeaking()
        try { deviceTts?.shutdown() } catch (_: Throwable) {}
        super.onDestroy()
    }

    /** Friendly one-time setup for the Google (Gemini) link. */
    private fun promptGeminiKey() {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle("🌟 ربط الذكاء بجوجل Gemini")
            .setMessage("وصال مربوط بجوجل Gemini. هات مفتاح مجاني في ثواني من:\naistudio.google.com/apikey\n\nانسخه والصقه هنا مرة واحدة بس — هيتحفظ على جهازك. من غير مفتاح الذكاء هيشتغل برضه بالوضع المجاني الاحتياطي.")
            .setPositiveButton("لصق المفتاح 🔑") { _, _ -> promptApiKey() }
            .setNegativeButton("بعدين", null)
            .show()
    }

    /** Free AI Horde key = priority in the image-generation queue. */
    private fun promptHordeKey() {
        val input = EditText(this).apply {
            hint = "الصق مفتاح AI Horde هنا"
            setText(store.getAiHordeKey())
            setSingleLine(true)
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(TextView(this@AiChatActivity).apply {
                text = "هات مفتاح مجاني من stablehorde.net (تسجيل برقمك أو إيميلك، من غير فلوس) والصقه هنا مرة واحدة. من غير مفتاح الصور بتتولد برضه بس في الطابور العام (حوالي دقيقة). المفتاح بيتحفظ على جهازك بس."
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.text_secondary))
                setPadding(0, dp(8), 0, 0)
            })
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("🎨 مفتاح توليد الصور")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                store.setAiHordeKey(input.text?.toString()?.trim().orEmpty())
                Toast.makeText(this, "تم الحفظ ✓ الصور الجاية أسرع", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PREFILL = "extra_ai_prefill"
    }
}
