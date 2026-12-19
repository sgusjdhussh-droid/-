package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityVideoTrimBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The trimming screen for a video.
 *
 * The strip under the video shows the frames of the clip; the two
 * handles say where the video starts and where it ends. The chosen
 * part comes back as a new file — the video is cut, not re-encoded,
 * so it keeps its quality.
 */
class VideoTrimActivity : AppCompatActivity() {

    companion object {
        /** The video to trim: a readable file path. */
        const val EXTRA_FILE_PATH = "trim_file_path"

        /** The trimmed video (a file in the cache). */
        const val EXTRA_RESULT_PATH = "trim_result_path"

        /** The longest clip the user may keep, in seconds (0 = no limit). */
        const val EXTRA_MAX_SECONDS = "trim_max_seconds"
    }

    private lateinit var b: ActivityVideoTrimBinding
    private var source: File? = null
    private var durationMs: Long = 0L
    private val handler = Handler(Looper.getMainLooper())

    /** The play head of the preview, so the strip can follow it. */
    private val ticker = object : Runnable {
        override fun run() {
            val view = b.trimVideo
            try {
                if (view.isPlaying) {
                    val pos = view.currentPosition
                    val total = durationMs.coerceAtLeast(1L)
                    val f = (pos.toFloat() / total).coerceIn(0f, 1f)
                    // The play head walks between the two handles.
                    b.trimBar.invalidate()
                    if (f > b.trimBar.endFraction) {
                        view.seekTo((b.trimBar.startFraction * total).toInt())
                    }
                }
            } catch (_: Throwable) {
            }
            handler.postDelayed(this, 120L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityVideoTrimBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)

        val path = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        if (path.isBlank()) {
            finish()
            return
        }
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) {
            Toast.makeText(this, "تعذر فتح الفيديو", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        source = file

        b.trimProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) {
                val dur = MediaHelper.videoDurationMs(file)
                val frames = MediaHelper.videoFrames(file, 12)
                dur to frames
            }
            b.trimProgress.visibility = View.GONE
            durationMs = info.first
            if (durationMs <= 0L) {
                Toast.makeText(this@VideoTrimActivity, "تعذر قراءة مدة الفيديو", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            b.trimBar.frames = info.second

            val maxSeconds = intent.getIntExtra(EXTRA_MAX_SECONDS, 0)
            if (maxSeconds > 0) {
                b.trimBar.maxFraction =
                    (maxSeconds * 1000f / durationMs).coerceIn(0.05f, 1f)
            }
            b.trimBar.onRangeChanged = { start, end -> showRange(start, end) }

            b.trimVideo.setVideoPath(file.absolutePath)
            b.trimVideo.setOnPreparedListener { mp ->
                mp.isLooping = false
                b.btnTrimPlay.visibility = View.VISIBLE
            }
            b.trimVideo.setOnErrorListener { _, _, _ ->
                Toast.makeText(this@VideoTrimActivity, "تعذر تشغيل الفيديو", Toast.LENGTH_SHORT).show()
                true
            }
            showRange(0f, 1f)
            handler.postDelayed(ticker, 200L)
        }

        b.btnTrimBack.setOnClickListener { finish() }
        b.btnTrimSave.setOnClickListener { save() }
        b.btnTrimPlay.setOnClickListener { togglePlay() }
        b.btnTrimStart.setOnClickListener {
            b.trimBar.endFraction = 1f
            b.trimBar.startFraction = 0f
            showRange(0f, 1f)
        }
        b.btnTrimEnd.setOnClickListener {
            b.trimBar.startFraction = 0f
            b.trimBar.endFraction = 1f
            showRange(0f, 1f)
        }
        b.btnTrimPlayClip.setOnClickListener { playClip() }
    }

    private fun showRange(start: Float, end: Float) {
        val total = durationMs.coerceAtLeast(1L)
        val from = (start * total).toLong()
        val to = (end * total).toLong()
        b.tvTrimInfo.text = "من ${format(from)} لحد ${format(to)}  •  المدة ${format(to - from)}"
    }

    private fun format(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        return "${totalSec / 60}:${(totalSec % 60).toString().padStart(2, '0')}"
    }

    private fun togglePlay() {
        val view = b.trimVideo
        try {
            if (view.isPlaying) {
                view.pause()
                b.btnTrimPlay.setImageResource(R.drawable.ic_play)
            } else {
                view.start()
                b.btnTrimPlay.setImageResource(R.drawable.ic_pause)
            }
        } catch (_: Throwable) {
        }
    }

    /** Plays only the part the user chose, again and again. */
    private fun playClip() {
        val view = b.trimVideo
        val total = durationMs.coerceAtLeast(1L)
        try {
            view.seekTo((b.trimBar.startFraction * total).toInt())
            view.start()
            b.btnTrimPlay.setImageResource(R.drawable.ic_pause)
        } catch (_: Throwable) {
        }
    }

    private fun save() {
        val file = source ?: return
        val total = durationMs.coerceAtLeast(1L)
        val startMs = (b.trimBar.startFraction * total).toLong()
        val endMs = (b.trimBar.endFraction * total).toLong()
        if (endMs - startMs < 500L) {
            Toast.makeText(this, "اختار جزء أطول شوية", Toast.LENGTH_SHORT).show()
            return
        }
        b.btnTrimSave.isEnabled = false
        b.trimProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                val target = File(cacheDir, "wesal_trim_${System.currentTimeMillis()}.mp4")
                val ok = MediaHelper.trimVideo(file, startMs, endMs, target)
                if (ok) target else null
            }
            b.trimProgress.visibility = View.GONE
            if (out == null) {
                b.btnTrimSave.isEnabled = true
                Toast.makeText(this@VideoTrimActivity, "تعذر قص الفيديو", Toast.LENGTH_SHORT).show()
                return@launch
            }
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_PATH, out.absolutePath))
            finish()
        }
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        try { b.trimVideo.pause() } catch (_: Throwable) { }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }
}
