package com.wesal.chat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityFileViewerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/** In-app reader/player for common chat attachments. Unknown office/archive formats fall back to Android's app chooser. */
class FileViewerActivity : AppCompatActivity() {
    private lateinit var b: ActivityFileViewerBinding
    private lateinit var file: File
    private var mime: String = "application/octet-stream"
    private var pdfPage = 0
    private var pdfPageCount = 0
    private var mediaPlayer: ExoPlayer? = null
    private var pdfImage: ImageView? = null
    private var pdfCounter: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFileViewerBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        file = File(path)
        mime = intent.getStringExtra(EXTRA_MIME).orEmpty().ifBlank { "application/octet-stream" }
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { file.name }
        if (!file.isFile || file.length() <= 0L) {
            Toast.makeText(this, "الملف غير موجود أو فارغ", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        b.tvViewerTitle.text = name
        b.btnViewerBack.setOnClickListener { finish() }
        b.btnViewerExternal.setOnClickListener { openExternally() }
        showFile()
    }

    private fun showFile() {
        val type = effectiveMime()
        when {
            type.startsWith("image/") -> showImage()
            type.startsWith("video/") || type.startsWith("audio/") -> showMedia()
            type == "application/pdf" || file.extension.equals("pdf", true) -> showPdf()
            type == "text/html" || file.extension.lowercase() in setOf("html", "htm") -> showHtml()
            type.startsWith("text/") || file.extension.lowercase() in TEXT_EXTENSIONS -> showText()
            else -> openExternally()
        }
    }

    private fun effectiveMime(): String = mime.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        ?: "application/octet-stream"

    private fun showImage() {
        startActivity(
            Intent(this, ImageViewerActivity::class.java)
                .putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                .putExtra(ImageViewerActivity.EXTRA_META, file.name)
                .putExtra(ImageViewerActivity.EXTRA_HIDE_SAVE, true)
        )
        finish()
    }

    private fun showMedia() {
        val view = PlayerView(this).apply {
            layoutParams = FrameLayoutParams.MATCH
            setBackgroundColor(Color.BLACK)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            useController = true
        }
        b.viewerContainer.addView(view)
        val player = ExoPlayer.Builder(this).build()
        mediaPlayer = player
        view.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && !player.isPlaying) player.play()
            }

            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@FileViewerActivity,
                    if (effectiveMime().startsWith("audio/")) "تعذر تشغيل هذا الملف الصوتي. جرّب فتحه بتطبيق آخر من زر المشاركة."
                    else "تعذر تشغيل هذا الفيديو على الجهاز. جرّب فتحه بتطبيق آخر من زر المشاركة.",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
    }

    private fun showPdf() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        pdfImage = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF25222D.toInt())
        }
        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 8, 12, 8)
        }
        fun pageButton(title: String, action: () -> Unit) = TextView(this).apply {
            text = title
            textSize = 15f
            minHeight = (48 * resources.displayMetrics.density).toInt()
            minWidth = (48 * resources.displayMetrics.density).toInt()
            isFocusable = true
            contentDescription = title
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(24, 12, 24, 12)
            setOnClickListener { action() }
        }
        controls.addView(pageButton("السابق") { renderPdfPage(pdfPage - 1) })
        pdfCounter = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            minWidth = 74
        }
        controls.addView(pdfCounter)
        controls.addView(pageButton("التالي") { renderPdfPage(pdfPage + 1) })
        column.addView(pdfImage)
        column.addView(controls)
        b.viewerContainer.addView(column)
        renderPdfPage(0)
    }

    private fun renderPdfPage(index: Int) {
        b.viewerContainer.isEnabled = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { renderer ->
                            if (renderer.pageCount <= 0) return@withContext null
                            val pageIndex = index.coerceIn(0, renderer.pageCount - 1)
                            renderer.openPage(pageIndex).use { page ->
                                val widthLimit = (resources.displayMetrics.widthPixels * 1.4f).toInt().coerceIn(900, 1800)
                                val scale = widthLimit.toFloat() / page.width.coerceAtLeast(1)
                                val bitmap = Bitmap.createBitmap(
                                    widthLimit,
                                    (page.height * scale).toInt().coerceAtLeast(1),
                                    Bitmap.Config.ARGB_8888
                                )
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(bitmap, pageIndex, renderer.pageCount)
                            }
                        }
                    }
                } catch (_: Exception) { null }
            }
            if (result == null) {
                Toast.makeText(this@FileViewerActivity, "تعذر قراءة ملف PDF", Toast.LENGTH_LONG).show()
                return@launch
            }
            pdfImage?.setImageBitmap(result.first)
            pdfPage = result.second
            pdfPageCount = result.third
            pdfCounter?.text = "${pdfPage + 1} / $pdfPageCount"
            b.viewerContainer.isEnabled = true
        }
    }

    private fun showText() {
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    FileInputStream(file).use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (total < MAX_TEXT_BYTES) {
                            val n = input.read(buffer, 0, minOf(buffer.size, MAX_TEXT_BYTES - total))
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            total += n
                        }
                        String(out.toByteArray(), Charsets.UTF_8)
                    }
                } catch (_: Exception) { "تعذر قراءة الملف النصي" }
            }
            val scroll = ScrollView(this@FileViewerActivity)
            val body = TextView(this@FileViewerActivity).apply {
                text = content + if (file.length() > MAX_TEXT_BYTES) "\n\n… تم اختصار المعاينة لحماية الذاكرة" else ""
                setTextColor(Color.WHITE)
                textSize = 14f
                setTextIsSelectable(true)
                movementMethod = LinkMovementMethod.getInstance()
                setPadding(18, 14, 18, 24)
            }
            scroll.addView(body)
            b.viewerContainer.addView(scroll)
        }
    }

    private fun showHtml() {
        lifecycleScope.launch {
            val html = withContext(Dispatchers.IO) {
                try { file.readText(Charsets.UTF_8).take(MAX_TEXT_BYTES) }
                catch (_: Exception) { "<p>تعذر قراءة صفحة HTML</p>" }
            }
            val web = WebView(this@FileViewerActivity).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = WebViewClient()
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
            b.viewerContainer.addView(web)
        }
    }

    private fun openExternally() {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, effectiveMime())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(view, "فتح الملف بتطبيق مناسب"))
            finish()
        } catch (_: Exception) {
            Toast.makeText(this, "لا يوجد تطبيق مناسب لفتح هذا النوع من الملفات", Toast.LENGTH_LONG).show()
        }
    }

    override fun onPause() {
        mediaPlayer?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        pdfImage?.setImageDrawable(null)
        mediaPlayer?.release()
        mediaPlayer = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PATH = "file_viewer_path"
        const val EXTRA_MIME = "file_viewer_mime"
        const val EXTRA_NAME = "file_viewer_name"
        private const val MAX_TEXT_BYTES = 1_048_576
        private val TEXT_EXTENSIONS = setOf("txt", "md", "log", "csv", "json", "xml", "yaml", "yml", "ini", "cfg")
    }

    private object FrameLayoutParams {
        val MATCH: ViewGroup.LayoutParams get() = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }
}
