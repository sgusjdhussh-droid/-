package com.wesal.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Local Wesal UI over DiceBear's documented API; never scrapes the Made Good site. */
class AvatarMakerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_RESULT_PATH = "avatar_maker_result_path"
        const val EXTRA_RESULT_URL = "avatar_maker_source_url"
        private const val PURPLE = 0xFF8D39D5.toInt()
        private const val PANEL = 0xFF211A35.toInt()
        private const val CACHE_LIMIT = 700_000
    }

    private data class Candidate(val style: DiceBearAvatarSource.Style, val sourceUrl: String, val bytes: ByteArray, val bitmap: Bitmap)

    private lateinit var preview: ImageView
    private lateinit var grid: LinearLayout
    private lateinit var progress: TextView
    private lateinit var saveButton: Button
    private var candidates: List<Candidate> = emptyList()
    private var selected: Candidate? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(24, 18, 38)
        window.navigationBarColor = Color.rgb(24, 18, 38)
        setContentView(buildContent())
        loadCatalog()
    }

    private fun buildContent(): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(24, 18, 38))
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        root.addView(TextView(this).apply {
            text = "اختار أيقونتك 🎨"
            setTextColor(Color.WHITE)
            textSize = 23f
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(-1, dp(45)))
        root.addView(TextView(this).apply {
            text = "اختار شكل من المكتبة، اضغط عليه للمعاينة، وبعدها احفظه في حسابك."
            setTextColor(0xFFD4CBE8.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(PANEL, dp(22))
            clipToOutline = true
        }
        root.addView(preview, LinearLayout.LayoutParams(dp(142), dp(142)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(10)
        })
        progress = TextView(this).apply {
            text = "جاري تحميل مكتبة الأيقونات…"
            setTextColor(0xFFE9DDFB.toInt())
            gravity = Gravity.CENTER
            textSize = 13f
        }
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(30)))

        val scroll = ScrollView(this)
        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(grid)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val refresh = Button(this).apply {
            text = "تغيير الاختيارات"
            setTextColor(Color.WHITE)
            background = rounded(PANEL, dp(16))
            setOnClickListener { loadCatalog() }
        }
        root.addView(refresh, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val cancel = Button(this).apply {
            text = "إلغاء"
            setTextColor(0xFFE2D9F3.toInt())
            setOnClickListener { setResult(RESULT_CANCELED); finish() }
        }
        saveButton = Button(this).apply {
            text = "اعتماد الأيقونة ✓"
            isEnabled = false
            setTextColor(Color.WHITE)
            background = rounded(PURPLE, dp(16))
            setOnClickListener { confirmSelection() }
        }
        actions.addView(cancel, LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(saveButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(8) })
        root.addView(actions, LinearLayout.LayoutParams(-1, dp(58)))
        return root
    }

    private fun loadCatalog() {
        progress.text = "جاري تجهيز أيقونات جديدة…"
        saveButton.isEnabled = false
        selected = null
        lifecycleScope.launch {
            val generated = withContext(Dispatchers.IO) {
                coroutineScope {
                    DiceBearAvatarSource.styles.take(6).map { style ->
                        async {
                            runCatching {
                                val seed = UUID.randomUUID().toString()
                                val url = DiceBearAvatarSource.imageUrl(style.slug, seed) ?: return@runCatching null
                                val bytes = download(url)
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                                Candidate(style, url, bytes, bitmap)
                            }.getOrNull()
                        }
                    }.awaitAll().filterNotNull()
                }
            }
            candidates = generated
            grid.removeAllViews()
            if (generated.isEmpty()) {
                progress.text = "تعذر تحميل الأيقونات. افحص اتصال الإنترنت وحاول مرة أخرى."
                return@launch
            }
            progress.text = "اختار أيقونة للمعاينة — التصاميم المعروضة مرخصة CC0."
            val rowHeight = (resources.displayMetrics.density * 126).toInt()
            generated.chunked(3).forEach { rowItems ->
                val row = LinearLayout(this@AvatarMakerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                rowItems.forEach { candidate -> row.addView(candidateTile(candidate), LinearLayout.LayoutParams(0, rowHeight, 1f)) }
                grid.addView(row, LinearLayout.LayoutParams(-1, rowHeight))
            }
            choose(generated.first())
        }
    }

    private fun candidateTile(candidate: Candidate): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = rounded(PANEL, dp(15))
            isClickable = true
            isFocusable = true
            setOnClickListener { choose(candidate) }
        }
        tile.addView(ImageView(this).apply {
            setImageBitmap(candidate.bitmap)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.WHITE, dp(12))
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(76), dp(76)))
        tile.addView(TextView(this).apply {
            text = candidate.style.label
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        return tile
    }

    private fun choose(candidate: Candidate) {
        selected = candidate
        preview.setImageBitmap(candidate.bitmap)
        saveButton.isEnabled = true
    }

    private fun confirmSelection() {
        val candidate = selected ?: return
        val output = File(cacheDir, "wesal-avatar-${UUID.randomUUID()}.png")
        runCatching { output.writeBytes(candidate.bytes) }
            .onSuccess {
                setResult(RESULT_OK, intent.putExtra(EXTRA_RESULT_PATH, output.absolutePath)
                    .putExtra(EXTRA_RESULT_URL, candidate.sourceUrl))
                finish()
            }
            .onFailure { Toast.makeText(this, "تعذر تجهيز الأيقونة للحفظ", Toast.LENGTH_SHORT).show() }
    }

    private fun download(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 12_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept", "image/png")
            conn.setRequestProperty("User-Agent", "Wesal-Android")
            check(conn.responseCode in 200..299) { "Avatar source HTTP ${conn.responseCode}" }
            val bytes = conn.inputStream.use { it.readBytes() }
            check(bytes.isNotEmpty() && bytes.size <= CACHE_LIMIT) { "Avatar response size invalid" }
            check(BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null) { "Avatar response is not a bitmap" }
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }
}
