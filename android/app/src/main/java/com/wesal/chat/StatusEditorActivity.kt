package com.wesal.chat

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.wesal.chat.databinding.ActivityStatusEditorBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The status editor.
 *
 * A photo (or video) + optional song + optional caption + audience +
 * send, laid out like the reference screenshots: the tools sit at the
 * top-right (music ♪, text Aa, draw ✎), the caption field and the
 * send button sit at the bottom.
 *
 * The song always comes from Wesal's own music search — the phone's
 * music library is never read.
 */
class StatusEditorActivity : AppCompatActivity() {

    companion object {
        /** A photo: a readable content:// or file:// URI. */
        const val EXTRA_MEDIA_URI = "status_editor_uri"

        /** A video: the raw bytes, already read by the caller. */
        const val EXTRA_MEDIA_BASE64 = "status_editor_base64"

        /**
         * A video (or a picture) as a FILE.
         *
         * A video is bigger than an intent may ever be, so it travels
         * as a path — and that is also what makes the trimming
         * possible.
         */
        const val EXTRA_MEDIA_FILE = "status_editor_file"
        const val EXTRA_MEDIA_MIME = "status_editor_mime"
        const val EXTRA_MEDIA_KIND = "status_editor_kind"
    }

    private lateinit var b: ActivityStatusEditorBinding
    private lateinit var store: LocalStore

    private var mediaKind: String = "photo"
    private var photoUri: String = ""
    private var videoBase64: String = ""
    private var videoMime: String = "video/mp4"

    /** The video as a file: bigger than an intent, and trimmable. */
    private var videoFilePath: String = ""
    private var muteVideoAudio: Boolean = false
    private var editorVideoPlayer: ExoPlayer? = null
    private var musicPreviewPlayer: ExoPlayer? = null
    private var resumeVideoPreview = false
    private var track: MusicTrack? = null
    private var previewing = false
    private var videoDurationMs = 0L
    private var musicStartMs = 0L
    private var updatingTimeline = false
    private val syncHandler = Handler(Looper.getMainLooper())
    private val syncMusicToVideo = object : Runnable {
        override fun run() {
            val video = editorVideoPlayer
            val music = musicPreviewPlayer
            if (previewing && video?.isPlaying == true && music?.isPlaying == true) {
                val expected = musicStartMs + video.currentPosition.coerceAtLeast(0L)
                val limit = music.duration.takeIf { it > 0L } ?: (track?.durationMs ?: 0L)
                if (limit > 0L && expected >= limit) {
                    music.pause()
                } else if (kotlin.math.abs(music.currentPosition - expected) > 150L) {
                    music.seekTo(expected)
                }
            }
            syncHandler.postDelayed(this, 250L)
        }
    }
    private val timelineTicker = object : Runnable {
        override fun run() {
            val player = editorVideoPlayer
            if (mediaKind == "video" && player != null && videoDurationMs > 0L) {
                val pos = player.currentPosition.coerceIn(0L, videoDurationMs)
                updatingTimeline = true
                b.sbVideoTimeline.progress = StatusTimeline.toProgress(pos, videoDurationMs)
                b.tvVideoTimelineTime.text = "${StatusTimeline.format(pos)} / ${StatusTimeline.format(videoDurationMs)}"
                updatingTimeline = false
            }
            syncHandler.postDelayed(this, 80L)
        }
    }

    private val palette = listOf(
        Color.WHITE, Color.BLACK, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(),
        0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(),
        0xFF8E24AA.toInt(), 0xFFEC407A.toInt()
    )

    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val path = result.data?.getStringExtra(CropActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank()) {
                photoUri = Uri.fromFile(File(path)).toString()
                loadPhoto()
                toast("اتقصّت الصورة ✓")
            }
        }
    }

    private val drawLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val path = result.data?.getStringExtra(PhotoEditorActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank()) {
                photoUri = Uri.fromFile(File(path)).toString()
                loadPhoto()
                toast("اتعدّل الرسم ✓")
            }
        }
    }

    private val trimLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val path = result.data?.getStringExtra(VideoTrimActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank() && File(path).isFile) {
                // Keep the original media untouched; the trim screen returns a new cache file.
                videoFilePath = path
                videoBase64 = ""
                loadVideo()
                toast("اتقصّ الفيديو ✓")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The editor keeps the fullscreen dark theme from the manifest:
        // it is a dark canvas, whatever the app accent is.
        b = ActivityStatusEditorBinding.inflate(layoutInflater)
        // The picture stays edge to edge; only the tools move away from
        // the system bars.
        MediaInsets.edgeToEdge(this, canvas = 0xFF0B0814.toInt())
        setContentView(b.root)
        applyControlInsets()
        Motion.pressAll(b.root)
        store = LocalStore(this)
        AudioPlayerEngine.init(this)

        mediaKind = intent.getStringExtra(EXTRA_MEDIA_KIND).orEmpty().ifBlank { "photo" }
        photoUri = intent.getStringExtra(EXTRA_MEDIA_URI).orEmpty()
        videoBase64 = intent.getStringExtra(EXTRA_MEDIA_BASE64).orEmpty()
        videoMime = intent.getStringExtra(EXTRA_MEDIA_MIME).orEmpty().ifBlank { "video/mp4" }
        videoFilePath = intent.getStringExtra(EXTRA_MEDIA_FILE).orEmpty()

        if ((mediaKind == "photo" && photoUri.isBlank()) ||
            (mediaKind == "video" && videoBase64.isBlank() && videoFilePath.isBlank())
        ) {
            finish()
            return
        }

        if (mediaKind == "video") {
            // Video has its own non-destructive trim flow; still-image drawing is not offered.
            b.btnEditorDraw.visibility = View.GONE
            b.btnEditAi.visibility = View.GONE
            b.btnEditorCrop.contentDescription = "قص الفيديو"
            b.btnVideoMute.visibility = View.VISIBLE
            b.btnVideoMute.setOnClickListener {
                muteVideoAudio = !muteVideoAudio
                applyEditorVideoVolume()
                updateVideoMuteButton()
            }
            updateVideoMuteButton()
            loadVideo()
        } else {
            loadPhoto()
        }

        b.btnEditorClose.setOnClickListener { finish() }
        b.btnEditorMusic.setOnClickListener {
            StatusMusicPicker.show(this) { picked -> applyTrack(picked) }
        }
        b.btnEditorText.setOnClickListener { askOverlayText() }
        // The caption can be bigger or smaller: the user asked for the
        // text to be as big as they want it.
        b.btnCaptionBigger.setOnClickListener { bumpCaptionSize(1f) }
        b.btnCaptionSmaller.setOnClickListener { bumpCaptionSize(-1f) }
        b.btnEditorDraw.setOnClickListener { openDrawEditor() }
        b.btnEditorCrop.setOnClickListener { openCropEditor() }
        // A long press on the picture looks at it up close before it is
        // published.
        b.ivEditorMedia.setOnLongClickListener {
            openZoomPreview()
            true
        }
        b.btnEditAi.setOnClickListener { askAiEdit() }
        b.chipRemove.setOnClickListener { clearTrack() }
        b.chipPlay.setOnClickListener { togglePreview() }
        b.tvEditorAudience.text = StatusPublisher.audienceLabel(store)
        b.tvEditorAudience.setOnClickListener {
            StatusPublisher.askAudience(this, store, StatusContent(kind = mediaKind)) {
                b.tvEditorAudience.text = StatusPublisher.audienceLabel(store)
            }
        }
        b.btnEditorSend.setOnClickListener { send() }
    }

    // ---------------- media ----------------

    private fun loadPhoto() {
        b.ivEditorMedia.visibility = View.VISIBLE
        b.vvEditorMedia.visibility = View.GONE
        try {
            val uri = Uri.parse(photoUri)
            b.ivEditorMedia.setImageURI(uri)
            if (b.ivEditorMedia.drawable == null) {
                val bmp = MediaHelper.decodeBase64Bitmap(
                    android.util.Base64.encodeToString(
                        contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0),
                        android.util.Base64.NO_WRAP
                    ),
                    1400
                )
                if (bmp != null) b.ivEditorMedia.setImageBitmap(bmp)
            }
        } catch (_: Throwable) {
            toast("تعذر فتح الصورة")
        }
    }

    private fun loadVideo() {
        b.ivEditorMedia.visibility = View.GONE
        b.vvEditorMedia.visibility = View.VISIBLE
        b.editorVideoTimeline.visibility = View.VISIBLE
        try {
            val path = if (videoFilePath.isNotBlank() && File(videoFilePath).exists()) {
                videoFilePath
            } else {
                val bytes = android.util.Base64.decode(videoBase64, android.util.Base64.DEFAULT)
                val tmp = File.createTempFile("wesal_status_edit", ".mp4", cacheDir)
                tmp.writeBytes(bytes)
                videoFilePath = tmp.absolutePath
                videoBase64 = ""
                tmp.absolutePath
            }
            editorVideoPlayer?.release()
            editorVideoPlayer = ExoPlayer.Builder(this).build().apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            videoDurationMs = duration.coerceAtLeast(0L)
                            b.tvVideoTimelineTime.text = "00:00 / ${StatusTimeline.format(videoDurationMs)}"
                            configureMusicTimeline()
                            if (videoDurationMs <= 0L) toast("تعذر قراءة مدة الفيديو")
                        }
                        if (playbackState == Player.STATE_ENDED) {
                            musicPreviewPlayer?.pause()
                            previewing = false
                            b.chipPlay.setImageResource(R.drawable.ic_play)
                        }
                    }
                })
                setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
                prepare()
                playWhenReady = true
            }.also { player ->
                b.vvEditorMedia.player = player
            }
            b.sbVideoTimeline.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser || updatingTimeline || videoDurationMs <= 0L) return
                    val position = StatusTimeline.toPosition(progress, videoDurationMs)
                    editorVideoPlayer?.seekTo(position)
                    if (previewing) {
                        val music = musicPreviewPlayer
                        val expected = musicStartMs + position
                        val limit = music?.duration?.takeIf { it > 0L } ?: (track?.durationMs ?: 0L)
                        if (limit > 0L && expected >= limit) music?.pause()
                        else music?.seekTo(expected)
                    }
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar) = Unit
            })
            syncHandler.removeCallbacks(timelineTicker)
            syncHandler.post(timelineTicker)
            syncHandler.removeCallbacks(syncMusicToVideo)
            syncHandler.post(syncMusicToVideo)
        } catch (_: Throwable) {
            toast("تعذر تشغيل الفيديو")
        }
    }

    private fun applyEditorVideoVolume() {
        runCatching { editorVideoPlayer?.volume = if (muteVideoAudio) 0f else 1f }
    }

    /** Selects an audio offset that fits the actual video duration; short music is never looped. */
    private fun configureMusicTimeline() {
        val selectedTrack = track
        if (mediaKind != "video" || selectedTrack == null) {
            b.tvMusicTimelineTime.visibility = View.GONE
            b.sbMusicTimeline.visibility = View.GONE
            return
        }
        val knownMusicDuration = musicPreviewPlayer?.duration?.takeIf { it > 0L }
            ?: selectedTrack.durationMs.coerceAtLeast(0L)
        val maxStart = StatusTimeline.maxMusicStart(knownMusicDuration, videoDurationMs)
        musicStartMs = musicStartMs.coerceIn(0L, maxStart)
        b.tvMusicTimelineTime.visibility = View.VISIBLE
        b.tvMusicTimelineTime.text = if (knownMusicDuration in 1 until videoDurationMs) {
            "الموسيقى أقصر من الفيديو — ستنتهي دون تكرار"
        } else {
            "بداية الموسيقى: ${StatusTimeline.format(musicStartMs)}"
        }
        b.sbMusicTimeline.visibility = if (maxStart > 0L) View.VISIBLE else View.GONE
        b.sbMusicTimeline.max = StatusTimeline.PROGRESS_MAX
        b.sbMusicTimeline.progress = StatusTimeline.toProgress(musicStartMs, maxStart)
        b.sbMusicTimeline.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || maxStart <= 0L) return
                musicStartMs = StatusTimeline.toPosition(progress, maxStart)
                b.tvMusicTimelineTime.text = "بداية الموسيقى: ${StatusTimeline.format(musicStartMs)}"
                if (previewing) {
                    val expected = musicStartMs + (editorVideoPlayer?.currentPosition ?: 0L)
                    val limit = musicPreviewPlayer?.duration?.takeIf { it > 0L } ?: knownMusicDuration
                    if (limit > 0L && expected >= limit) musicPreviewPlayer?.pause()
                    else musicPreviewPlayer?.seekTo(expected)
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar) = Unit
        })
    }

    private fun updateVideoMuteButton() {
        b.btnVideoMute.setImageResource(if (muteVideoAudio) R.drawable.ic_sound_off else R.drawable.ic_sound_on)
        b.btnVideoMute.contentDescription = if (muteVideoAudio) "تشغيل صوت الفيديو الأصلي" else "كتم صوت الفيديو الأصلي"
    }

    /**
     * The media fills the screen; the bars around it must not hide
     * under the status bar or the gesture bar.
     */
    private fun applyControlInsets() {
        val captionMargin =
            (b.captionBar.layoutParams as? android.widget.FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val aiMargin =
            (b.aiRow.layoutParams as? android.widget.FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val chipMargin =
            (b.musicChip.layoutParams as? android.widget.FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val topPad = b.editorTopBar.paddingTop
        val topPadStart = b.editorTopBar.paddingLeft
        val topPadEnd = b.editorTopBar.paddingRight
        val bottomPad = b.editorBottomBar.paddingBottom
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(b.editorRoot) { _, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            val cutout =
                insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val ime =
                insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            val top = MediaInsets.topOffset(bars.top, cutout.top)
            val bottom = MediaInsets.bottomOffset(bars.bottom, cutout.bottom)
            // In landscape the notch sits on a side: the bar steps
            // aside from it as well.
            val side = MediaInsets.sideOffset(cutout.left, cutout.right)
            b.editorTopBar.setPadding(
                topPadStart + side,
                topPad + top,
                topPadEnd + side,
                b.editorTopBar.paddingBottom
            )
            // While the keyboard is closed the row stays on the edge of
            // the screen and only its buttons move above the gesture
            // bar. While it is open the whole row rides on the
            // keyboard.
            val keyboard = ime.bottom
            b.editorBottomBar.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = keyboard
            }
            b.editorBottomBar.setPadding(
                b.editorBottomBar.paddingLeft,
                b.editorBottomBar.paddingTop,
                b.editorBottomBar.paddingRight,
                // The row keeps its own spacing: it either rides on
                // the keyboard or stands on the edge of the screen.
                if (keyboard > 0) bottomPad else bottomPad + bottom
            )
            val lift = MediaInsets.bottomLift(keyboard, bottom)
            b.captionBar.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(captionMargin, lift)
            }
            // The rows above the caption keep the same spacing.
            b.aiRow.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(aiMargin, lift)
            }
            b.musicChip.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(chipMargin, lift)
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(b.editorRoot)
    }

    // ---------------- tools ----------------

    /**
     * Looks at the picture of the status up close, before publishing it.
     *
     * A long press on the picture opens the zoom viewer (pinch, double
     * tap, drag) — the same one the chats use. It is how the user
     * checks a face, a number or a small text before the whole world
     * sees it.
     */
    private fun openZoomPreview() {
        if (photoUri.isBlank() || mediaKind != "photo") return
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                MediaHelper.copyUriToCacheFile(this@StatusEditorActivity, Uri.parse(photoUri), "wesal_status_zoom")
            }
            if (file == null) {
                toast("تعذر تجهيز الصورة للتكبير")
                return@launch
            }
            startActivity(
                Intent(this@StatusEditorActivity, ImageViewerActivity::class.java)
                    .putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                    .putExtra(ImageViewerActivity.EXTRA_META, "معاينة الحالة")
                    .putExtra(ImageViewerActivity.EXTRA_HIDE_SAVE, true)
            )
        }
    }

    private fun openCropEditor() {
        if (mediaKind == "video") {
            openVideoTrimEditor()
            return
        }
        if (photoUri.isBlank()) return
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                MediaHelper.copyUriToCacheFile(this@StatusEditorActivity, Uri.parse(photoUri), "wesal_status_crop")
            }
            if (file == null) {
                toast("تعذر تجهيز الصورة للقص")
                return@launch
            }
            cropLauncher.launch(
                Intent(this@StatusEditorActivity, CropActivity::class.java)
                    .putExtra(CropActivity.EXTRA_URI, Uri.fromFile(file).toString())
            )
        }
    }

    private fun openVideoTrimEditor() {
        lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) {
                runCatching {
                    val existing = videoFilePath.takeIf { it.isNotBlank() }?.let(::File)
                    if (existing != null && existing.isFile && existing.length() > 0L) {
                        existing
                    } else {
                        val bytes = android.util.Base64.decode(videoBase64, android.util.Base64.DEFAULT)
                        if (bytes.isEmpty()) null else File.createTempFile(
                            "wesal_status_trim_source", ".mp4", cacheDir
                        ).apply { writeBytes(bytes) }
                    }
                }.getOrNull()
            }
            if (source == null) {
                toast("تعذر تجهيز الفيديو للقص")
                return@launch
            }
            videoFilePath = source.absolutePath
            videoBase64 = ""
            trimLauncher.launch(
                Intent(this@StatusEditorActivity, VideoTrimActivity::class.java)
                    .putExtra(VideoTrimActivity.EXTRA_FILE_PATH, source.absolutePath)
                    .putExtra(VideoTrimActivity.EXTRA_MAX_SECONDS, 30)
            )
        }
    }

    private fun openDrawEditor() {
        if (photoUri.isBlank()) return
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                MediaHelper.copyUriToCacheFile(this@StatusEditorActivity, Uri.parse(photoUri), "wesal_status_draw")
            }
            if (file == null) {
                toast("تعذر تجهيز الصورة للرسم")
            } else {
                drawLauncher.launch(
                    Intent(this@StatusEditorActivity, PhotoEditorActivity::class.java)
                        .putExtra(PhotoEditorActivity.EXTRA_URI, Uri.fromFile(file).toString())
                )
            }
        }
    }

    /** A text overlay dropped on top of the media (drag to place it). */
    /** The caption size, in steps of one sp. */
    private var captionSizeSp = 14.5f

    /** The size the user picked last time: they usually want the same. */
    private var lastOverlaySizeSp = 22f

    /** Makes the caption bigger or smaller, and says so. */
    private fun bumpCaptionSize(deltaSp: Float) {
        captionSizeSp = (captionSizeSp + deltaSp * 2f).coerceIn(11f, 34f)
        b.etEditorCaption.textSize = captionSizeSp
        toast("حجم النص: ${captionSizeSp.toInt()}")
    }

    private fun askOverlayText() {
        val input = EditText(this).apply {
            hint = "اكتب النص... ✍️"
            setSingleLine(false)
            maxLines = 3
        }
        var color = Color.WHITE
        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val dotViews = mutableListOf<TextView>()
        palette.forEachIndexed { index, c ->
            val dot = TextView(this).apply {
                text = "⬤"
                textSize = 26f
                minWidth = dp(48)
                minHeight = dp(48)
                gravity = android.view.Gravity.CENTER
                setTextColor(c)
                setPadding(12, 4, 12, 4)
                Motion.pressable(this)
                setOnClickListener {
                    color = c
                    dotViews.forEachIndexed { i, v -> v.alpha = if (i == index) 1f else 0.4f }
                }
            }
            dot.alpha = if (index == 0) 1f else 0.4f
            dotViews.add(dot)
            dots.addView(dot)
        }
        // The size of the text, with a live preview: the user asked to
        // be able to make the text as big as they want it.
        var sizeSp = lastOverlaySizeSp
        val preview = TextView(this).apply {
            setTextColor(color)
            textSize = sizeSp
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(2))
        }
        val sizeLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFFCCCCCC.toInt())
            gravity = android.view.Gravity.CENTER
        }
        fun refreshSize() {
            sizeLabel.text = "الحجم: ${sizeSp.toInt()}"
            preview.textSize = sizeSp
            preview.setTextColor(color)
            preview.text = input.text?.toString().orEmpty()
        }
        val smaller = TextView(this).apply {
            text = "A−"
            textSize = 18f
            minWidth = dp(48)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(14), dp(6), dp(14), dp(6))
            Motion.pressable(this)
            setOnClickListener {
                sizeSp = (sizeSp - 4f).coerceAtLeast(12f)
                refreshSize()
            }
        }
        val bigger = TextView(this).apply {
            text = "A+"
            textSize = 24f
            minWidth = dp(48)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(14), dp(6), dp(14), dp(6))
            Motion.pressable(this)
            setOnClickListener {
                sizeSp = (sizeSp + 4f).coerceAtMost(72f)
                refreshSize()
            }
        }
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(sizeLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(smaller)
            addView(bigger)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(dots)
            addView(sizeRow)
            addView(preview)
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                preview.text = s?.toString().orEmpty()
            }
        })
        refreshSize()
        MaterialAlertDialogBuilder(this)
            .setTitle("✍️ نص على الحالة")
            .setView(container)
            .setPositiveButton("إضافة") { _, _ ->
                val t = input.text?.toString()?.trim().orEmpty()
                if (t.isBlank()) {
                    toast("اكتب النص الأول")
                } else {
                    lastOverlaySizeSp = sizeSp
                    addOverlay(t, color, sizeSp)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }


    private fun addOverlay(text: String, color: Int, sizeSp: Float = 22f) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(8f, 0f, 2f, Color.argb(170, 0, 0, 0))
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = android.view.Gravity.CENTER }
        b.overlayLayer.addView(tv, lp)
        makeDraggable(tv)
        b.btnEditorText.setBackgroundResource(R.drawable.bg_editor_pick_active)
    }

    private fun makeDraggable(tv: TextView) {
        tv.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.alpha = 0.85f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val parent = v.parent as? View
                    val loc = IntArray(2)
                    parent?.getLocationOnScreen(loc)
                    v.x = ev.rawX - loc[0] - v.width / 2f
                    v.y = ev.rawY - loc[1] - v.height / 2f
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.alpha = 1f
                    v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    /** "Edit with AI": repaints the photo from what the user writes. */
    private fun askAiEdit() {
        val input = EditText(this).apply {
            hint = "قول عايز تغيّر إيه في الصورة... 🪄"
            minLines = 2
            maxLines = 3
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("✨ عدّل بالذكاء الاصطناعي")
            .setView(container)
            .setPositiveButton("عدّل") { _, _ ->
                val prompt = input.text?.toString()?.trim().orEmpty()
                if (prompt.isBlank()) {
                    toast("اكتب عايز تغيّر إيه الأول")
                } else {
                    runAiEdit(prompt)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runAiEdit(prompt: String) {
        if (photoUri.isBlank()) {
            toast("التعديل بالذكاء الاصطناعي للصور بس")
            return
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("🪄 جاري التعديل...")
            .setMessage("بيعدّل صورتك... ممكن تاخد دقيقة.")
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.show()
        lifecycleScope.launch {
            val b64 = withContext(Dispatchers.IO) {
                MediaHelper.compressImageUri(this@StatusEditorActivity, android.net.Uri.parse(photoUri))?.base64
            }
            if (b64 == null) {
                dialog.dismiss()
                toast("تعذر تجهيز الصورة")
                return@launch
            }
            val bytes = AiHelper.editImage(store, b64, prompt) { pct ->
                runOnUiThread { dialog.setMessage("🪄 بيعدّل صورتك... $pct%") }
            }
            dialog.dismiss()
            if (bytes == null || bytes.isEmpty()) {
                toast("خدمة التعديل مشغولة — جرّب تاني")
                return@launch
            }
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(cacheDir, "wesal_ai_edit_${System.currentTimeMillis()}.jpg")
                    f.writeBytes(bytes)
                    f
                }.getOrNull()
            }
            if (file == null) {
                toast("تعذر حفظ الصورة")
            } else {
                photoUri = android.net.Uri.fromFile(file).toString()
                loadPhoto()
                toast("🪄 اتعدّلت الصورة")
            }
        }
    }

    // ---------------- music ----------------

    private fun applyTrack(t: MusicTrack) {
        track = t
        musicStartMs = 0L
        previewing = false
        musicPreviewPlayer?.release()
        musicPreviewPlayer = runCatching {
            ExoPlayer.Builder(this).build().apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) configureMusicTimeline()
                        if (playbackState == Player.STATE_ENDED) {
                            b.chipPlay.setImageResource(R.drawable.ic_play)
                        }
                    }
                })
                setMediaItem(MediaItem.fromUri(Uri.parse(t.previewUrl)))
                prepare()
            }
        }.getOrNull()
        b.musicChip.visibility = View.VISIBLE
        val label = if (t.artist.isBlank()) t.title else "${t.title} — ${t.artist}"
        b.chipText.text = label
        b.btnEditorMusic.setBackgroundResource(R.drawable.bg_editor_pick_active)
        b.btnEditorMusic.setImageResource(R.drawable.ic_music_note)
        if (t.artworkUrl.isNotBlank()) {
            RemoteImageLoader.load(lifecycleScope, t.artworkUrl, b.chipArtwork)
        } else {
            b.chipArtwork.setImageResource(R.drawable.ic_music_note)
        }
        toast("🎵 ${t.title} اتضافت للحالة")
    }

    private fun clearTrack() {
        track = null
        musicStartMs = 0L
        previewing = false
        b.tvMusicTimelineTime.visibility = View.GONE
        b.sbMusicTimeline.visibility = View.GONE
        musicPreviewPlayer?.release()
        musicPreviewPlayer = null
        AudioPlayerEngine.stopAll()
        b.musicChip.visibility = View.GONE
        b.chipPlay.setImageResource(R.drawable.ic_play)
        b.btnEditorMusic.setBackgroundResource(R.drawable.bg_icon_circle_dark)
        b.btnEditorMusic.setImageResource(R.drawable.ic_music_note)
    }

    private fun togglePreview() {
        if (track == null) return
        val music = musicPreviewPlayer ?: return
        if (previewing) {
            editorVideoPlayer?.pause()
            music.pause()
            previewing = false
        } else {
            val video = editorVideoPlayer
            if (video != null) {
                if (video.playbackState == Player.STATE_ENDED) video.seekTo(0L)
                val videoPosition = video.currentPosition.coerceAtLeast(0L)
                val musicDuration = music.duration.takeIf { it > 0L } ?: (track?.durationMs ?: 0L)
                val musicPosition = musicStartMs + videoPosition
                if (musicDuration <= 0L || musicPosition < musicDuration) {
                    music.seekTo(musicPosition)
                    music.playWhenReady = true
                } else {
                    music.pause()
                }
                video.playWhenReady = true
            } else {
                if (music.playbackState == Player.STATE_ENDED) music.seekTo(0L)
                music.playWhenReady = true
            }
            previewing = true
        }
        b.chipPlay.setImageResource(if (previewing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    // ---------------- publish ----------------

    /**
     * The state of the publish, shown over the picture.
     *
     * The bar is the real one (the bytes that went out), a failure says
     * so and offers a retry, and a success glows for a moment before
     * the screen closes.
     */
    private fun showPublishState(state: StatusPublisher.PublishState) {
        when (state) {
            is StatusPublisher.PublishState.Working -> {
                b.publishOverlay.visibility = View.VISIBLE
                b.tvPublishState.text = if (state.percent <= 0) {
                    "جاري تجهيز الحالة… ✨"
                } else {
                    "جاري الرفع… ${state.percent}%"
                }
                b.pbPublish.visibility = View.VISIBLE
                b.pbPublish.progress = state.percent
                b.tvPublishPercent.visibility = View.VISIBLE
                b.tvPublishPercent.text = "${state.percent}%"
                b.btnPublishRetry.visibility = View.GONE
            }
            is StatusPublisher.PublishState.Queued -> {
                b.publishOverlay.visibility = View.VISIBLE
                b.tvPublishState.text = "📥 اتحفظت وهتتنشر أول ما الإنترنت يرجع"
                b.pbPublish.visibility = View.GONE
                b.tvPublishPercent.visibility = View.GONE
                b.btnPublishRetry.visibility = View.GONE
            }
            is StatusPublisher.PublishState.Done -> {
                b.publishOverlay.visibility = View.VISIBLE
                b.tvPublishState.text = "✅ تم نشر حالتك"
                b.pbPublish.visibility = View.GONE
                b.tvPublishPercent.visibility = View.GONE
                b.btnPublishRetry.visibility = View.GONE
                // A short, warm glow: the screen is about to close and
                // the user should SEE that it worked.
                UiKit.pop(b.btnEditorSend)
                b.ivEditorMedia.animate()
                    .alpha(0.85f)
                    .setDuration(220L)
                    .withEndAction {
                        b.ivEditorMedia.animate().alpha(1f).setDuration(260L).start()
                    }
                    .start()
            }
            is StatusPublisher.PublishState.Failed -> {
                b.publishOverlay.visibility = View.VISIBLE
                b.tvPublishState.text = "❌ ${state.message}"
                b.pbPublish.visibility = View.GONE
                b.tvPublishPercent.visibility = View.GONE
                b.btnPublishRetry.visibility = View.VISIBLE
                b.btnPublishRetry.setOnClickListener {
                    b.publishOverlay.visibility = View.GONE
                    send()
                }
            }
        }
    }

    private fun send() {
        b.btnEditorSend.isEnabled = false
        val caption = b.etEditorCaption.text?.toString()?.trim().orEmpty()
        // The text lives as views on top of the photo:
        // they are burned into the picture here so the people who see
        // the status see exactly what the user arranged.
        val hasOverlays = mediaKind == "photo" && b.overlayLayer.childCount > 0
        lifecycleScope.launch {
            // Decoding happens off the UI thread, drawing the overlays
            // back on it (views can only be drawn there).
            val decoded = if (hasOverlays) withContext(Dispatchers.IO) {
                MediaHelper.decodeUriBitmap(this@StatusEditorActivity, Uri.parse(photoUri), 1600)
            } else null
            val rendered = drawOverlays(decoded)
            val prepared = withContext(Dispatchers.IO) { prepareMedia(rendered) }
            rendered?.recycle()
            if (prepared == null) {
                b.btnEditorSend.isEnabled = true
                toast("تعذر تجهيز الحالة — جرّب تاني")
                return@launch
            }
            val (base64, mime) = prepared
            val content = StatusContent(
                kind = mediaKind,
                text = caption,
                mediaBase64 = base64,
                mediaMime = mime,
                musicUrl = track?.previewUrl.orEmpty(),
                music = track,
                musicStartMs = musicStartMs,
                overlays = if (mediaKind == "video") collectVideoOverlays() else emptyList(),
                muteVideoAudio = mediaKind == "video" && muteVideoAudio
            )
            // No lifetime question: the status lives 12 hours and the
            // server takes it away by itself.
            StatusPublisher.publish(
                activity = this@StatusEditorActivity,
                store = store,
                content = content,
                onProgress = { state ->
                    runOnUiThread { showPublishState(state) }
                }
            ) { ok ->
                if (ok) {
                    // The success stays on the picture for a moment, so
                    // the user really sees it before the screen closes.
                    b.publishOverlay.postDelayed({ finish() }, 700L)
                } else {
                    b.btnEditorSend.isEnabled = true
                }
            }
        }
    }

    /** Keeps video text overlays as editable metadata instead of silently dropping them. */
    private fun collectVideoOverlays(): List<StatusTextOverlay> {
        val layer = b.overlayLayer
        if (layer.width <= 0 || layer.height <= 0) return emptyList()
        return (0 until minOf(layer.childCount, 30)).mapNotNull { index ->
            val view = layer.getChildAt(index) as? TextView ?: return@mapNotNull null
            val text = view.text?.toString()?.trim().orEmpty().take(500)
            if (text.isBlank()) return@mapNotNull null
            val width = view.width.takeIf { it > 0 } ?: view.measuredWidth
            val height = view.height.takeIf { it > 0 } ?: view.measuredHeight
            StatusTextOverlay(
                text = text,
                x = ((view.x + width / 2f) / layer.width).coerceIn(0f, 1f),
                y = ((view.y + height / 2f) / layer.height).coerceIn(0f, 1f),
                color = view.currentTextColor,
                sizeSp = view.textSize / resources.displayMetrics.scaledDensity
            )
        }
    }

    /**
     * Draws the photo with every text overlay on top of it.
     * The overlays are placed exactly where the user dragged them: the
     * view uses centre-crop, so the position is mapped back from the
     * screen to the real picture.
     */
    private fun drawOverlays(src: android.graphics.Bitmap?): android.graphics.Bitmap? {
        if (src == null) return null
        val layer = b.overlayLayer
        if (layer.childCount == 0) {
            src.recycle()
            return null
        }
        val vw = b.ivEditorMedia.width.toFloat()
        val vh = b.ivEditorMedia.height.toFloat()
        if (vw <= 0f || vh <= 0f || src.width <= 0 || src.height <= 0) {
            src.recycle()
            return null
        }
        val scale = maxOf(vw / src.width, vh / src.height)
        val offX = (vw - src.width * scale) / 2f
        val offY = (vh - src.height * scale) / 2f
        val canvas = android.graphics.Canvas(src)
        for (i in 0 until layer.childCount) {
            val child = layer.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val save = canvas.save()
            canvas.translate((child.x - offX) / scale, (child.y - offY) / scale)
            canvas.scale(1f / scale, 1f / scale)
            try {
                child.draw(canvas)
            } catch (_: Throwable) {
            }
            canvas.restoreToCount(save)
        }
        return src
    }

    /** (base64, mime) of the media that will travel inside the status. */
    private fun prepareMedia(rendered: android.graphics.Bitmap?): Pair<String, String>? = try {
        if (mediaKind == "video") {
            // The video travels as its bytes: the trimmed file first,
            // the old inline bytes only when there is no file.
            val bytes = if (videoFilePath.isNotBlank() && File(videoFilePath).exists()) {
                File(videoFilePath).readBytes()
            } else {
                android.util.Base64.decode(videoBase64, android.util.Base64.DEFAULT)
            }
            android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP) to videoMime
        } else if (rendered != null) {
            val img = MediaHelper.compressBitmap(this, rendered)
            if (img == null) null else img.base64 to img.mime
        } else {
            val img = MediaHelper.compressImageUri(this, Uri.parse(photoUri))
            if (img == null) null else img.base64 to img.mime
        }
    } catch (_: Throwable) {
        null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        if (mediaKind == "video") {
            resumeVideoPreview = editorVideoPlayer?.isPlaying == true
            if (resumeVideoPreview) editorVideoPlayer?.pause()
            if (previewing) musicPreviewPlayer?.pause()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (mediaKind == "video" && resumeVideoPreview) {
            resumeVideoPreview = false
            val video = editorVideoPlayer
            video?.playWhenReady = true
            if (previewing) {
                val music = musicPreviewPlayer
                val expected = musicStartMs + (video?.currentPosition ?: 0L)
                val maxDuration = music?.duration?.takeIf { it > 0L } ?: (track?.durationMs ?: 0L)
                if (maxDuration <= 0L || expected < maxDuration) {
                    music?.seekTo(expected)
                    music?.playWhenReady = true
                }
            }
        }
    }

    override fun onDestroy() {
        syncHandler.removeCallbacks(timelineTicker)
        syncHandler.removeCallbacks(syncMusicToVideo)
        AudioPlayerEngine.stopAll()
        b.vvEditorMedia.player = null
        editorVideoPlayer?.release()
        musicPreviewPlayer?.release()
        editorVideoPlayer = null
        musicPreviewPlayer = null
        super.onDestroy()
    }
}
