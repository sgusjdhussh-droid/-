package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityStatusViewerBinding
import kotlinx.coroutines.launch
import java.io.File

/** Full-screen status (story) viewer with progress segments and auto-advance. */
class StatusViewerActivity : AppCompatActivity() {

    private lateinit var b: ActivityStatusViewerBinding
    private lateinit var store: LocalStore
    private var owner: OwnerStatuses? = null
    private var index: Int = 0
    private val handler = Handler(Looper.getMainLooper())
    private var progressAnimator: ValueAnimator? = null
    private var segmentFills: List<View> = emptyList()

    private val advanceRunnable = Runnable { next() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityStatusViewerBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = LocalStore(this)

        val ownerHash = intent.getStringExtra(EXTRA_OWNER_HASH).orEmpty()
        owner = StatusRepository.ownerByHash(ownerHash)
        val current = owner
        if (current == null || current.items.isEmpty()) {
            finish()
            return
        }

        buildSegments(current.items.size)
        b.tvViewerName.text = if (current.mine) "حالتك" else current.ownerName
        UiKit.avatarGradient(b.tvViewerAvatar, current.ownerHash)
        b.tvViewerAvatar.text = current.ownerName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
        b.btnDeleteStatus.visibility = if (current.mine) View.VISIBLE else View.GONE

        b.btnCloseStatus.setOnClickListener { finish() }
        b.zoneNext.setOnClickListener { next() }
        b.zonePrev.setOnClickListener { prev() }
        b.btnDeleteStatus.setOnClickListener { deleteCurrent() }

        showAt(0)
    }

    private fun buildSegments(count: Int) {
        b.statusSegments.removeAllViews()
        val fills = ArrayList<View>()
        val density = resources.displayMetrics.density
        for (i in 0 until count) {
            val seg = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, (3.5f * density).toInt(), 1f).apply {
                    marginStart = if (i == 0) 0 else (4 * density).toInt()
                }
                setBackgroundColor(0x55FFFFFF)
            }
            val fill = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
            seg.addView(fill)
            fills.add(fill)
            b.statusSegments.addView(seg)
        }
        segmentFills = fills
    }

    private fun showAt(i: Int) {
        val current = owner ?: return
        if (i !in current.items.indices) {
            finish()
            return
        }
        index = i
        val bundle = current.items[i]
        val content = bundle.content

        handler.removeCallbacks(advanceRunnable)
        progressAnimator?.cancel()
        b.vvStatus.stopPlayback()

        for ((idx, fill) in segmentFills.withIndex()) {
            fill.layoutParams = fill.layoutParams.apply {
                width = when {
                    idx < i -> (fill.parent as View).width
                    else -> 0
                }
            }
        }

        b.ivStatusMedia.visibility = View.GONE
        b.vvStatus.visibility = View.GONE
        b.tvStatusText.visibility = View.GONE
        b.bgStatusGradient.visibility = View.GONE
        b.btnMusic.visibility = View.GONE

        b.tvViewerTime.text = "⏳ بتنتهي ${TimeFormatter.formatRoomListTime(bundle.post.expiresAtMs)} • ${TimeFormatter.formatRoomListTime(bundle.post.createdAtMs)}"
        b.btnMusic.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(content.musicUrl)))
            } catch (_: Throwable) {
                Toast.makeText(this, "تعذر فتح الرابط", Toast.LENGTH_SHORT).show()
            }
        }

        when (content.kind) {
            "photo" -> {
                val bmp = MediaHelper.decodeBase64Bitmap(content.mediaBase64, 1400)
                if (bmp != null) {
                    b.ivStatusMedia.setImageBitmap(bmp)
                    b.ivStatusMedia.visibility = View.VISIBLE
                }
                startProgress(5_000L)
            }
            "video" -> {
                try {
                    val bytes = Base64.decode(content.mediaBase64, Base64.DEFAULT)
                    val tmp = File.createTempFile("wesal_status", ".mp4", cacheDir)
                    tmp.writeBytes(bytes)
                    b.vvStatus.visibility = View.VISIBLE
                    b.vvStatus.setVideoPath(tmp.absolutePath)
                    b.vvStatus.setOnCompletionListener { next() }
                    b.vvStatus.setOnPreparedListener { mp ->
                        startProgress((mp.duration).toLong().coerceIn(1_000L, 120_000L))
                        b.vvStatus.start()
                    }
                    b.vvStatus.setOnErrorListener { _, _, _ ->
                        Toast.makeText(this, "تعذر تشغيل الفيديو", Toast.LENGTH_SHORT).show()
                        next()
                        true
                    }
                } catch (_: Throwable) {
                    next()
                }
            }
            "music" -> {
                b.bgStatusGradient.visibility = View.VISIBLE
                b.tvStatusText.visibility = View.VISIBLE
                b.tvStatusText.text = content.text.ifBlank { "🎵" }
                b.btnMusic.visibility = if (content.musicUrl.isNotBlank()) View.VISIBLE else View.GONE
                startProgress(8_000L)
            }
            else -> {
                b.bgStatusGradient.visibility = View.VISIBLE
                b.tvStatusText.visibility = View.VISIBLE
                b.tvStatusText.text = content.text
                startProgress(5_000L)
            }
        }
    }

    private fun startProgress(durationMs: Long) {
        val fill = segmentFills.getOrNull(index) ?: return
        val segWidth = (fill.parent as? View)?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        progressAnimator?.cancel()
        progressAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                fill.layoutParams = fill.layoutParams.apply { width = (segWidth * f).toInt() }
            }
            start()
        }
        handler.removeCallbacks(advanceRunnable)
        if (!UiKit.animationsEnabled(this)) {
            // Reduced motion: no auto-advance pressure, longer dwell
            handler.postDelayed(advanceRunnable, durationMs + 4_000L)
        } else {
            handler.postDelayed(advanceRunnable, durationMs)
        }
    }

    private fun next() {
        val current = owner ?: return
        if (index + 1 >= current.items.size) finish() else showAt(index + 1)
    }

    private fun prev() {
        if (index > 0) showAt(index - 1)
    }

    private fun deleteCurrent() {
        val current = owner ?: return
        val bundle = current.items.getOrNull(index) ?: return
        lifecycleScope.launch {
            val res = SupabaseApi.deleteStatus(store.getMyPhoneHash(), store.getAuthTokenHash(), bundle.post.id)
            if (res is ApiResult.Success) {
                Toast.makeText(this@StatusViewerActivity, "تم حذف الحالة ✓", Toast.LENGTH_SHORT).show()
                val remaining = current.items.filterIndexed { i, _ -> i != index }
                if (remaining.isEmpty()) {
                    StatusRepository.owners = StatusRepository.owners.filter { it.ownerHash != current.ownerHash }
                    finish()
                } else {
                    owner = current.copy(items = remaining)
                    StatusRepository.owners = StatusRepository.owners.map {
                        if (it.ownerHash == current.ownerHash) owner!! else it
                    }
                    buildSegments(remaining.size)
                    showAt(index.coerceAtMost(remaining.size - 1))
                }
            } else {
                Toast.makeText(this@StatusViewerActivity, "تعذر حذف الحالة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onPause() {
        handler.removeCallbacks(advanceRunnable)
        progressAnimator?.pause()
        try { if (b.vvStatus.isPlaying) b.vvStatus.pause() } catch (_: Throwable) {
        }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(advanceRunnable)
        progressAnimator?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OWNER_HASH = "extra_status_owner_hash"
    }
}
