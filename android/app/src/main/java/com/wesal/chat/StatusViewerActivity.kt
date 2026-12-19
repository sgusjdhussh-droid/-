package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityStatusViewerBinding
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-screen status viewer: progress segments, auto-advance, close/menu controls,
 * reactions, view counts/viewers, and DM replies.
 */
class StatusViewerActivity : AppCompatActivity() {

    private lateinit var b: ActivityStatusViewerBinding
    private lateinit var store: LocalStore
    private lateinit var musicPanel: StatusMusicPanelController
    private var owner: OwnerStatuses? = null
    private var index: Int = 0
    private val handler = Handler(Looper.getMainLooper())
    private var progressAnimator: ValueAnimator? = null
    private var statusVideoPlayer: ExoPlayer? = null
    private var playbackListener: AudioPlayerEngine.Listener? = null
    private var segmentFills: List<View> = emptyList()

    private val advanceRunnable = Runnable { next() }
    private val syncStatusMusic = object : Runnable {
        override fun run() {
            val bundle = owner?.items?.getOrNull(index)
            val player = statusVideoPlayer
            val musicKey = bundle?.let { "status_${it.post.id}" }
            if (bundle?.content?.kind == "video" && player?.isPlaying == true &&
                musicKey != null && AudioPlayerEngine.isCurrent(musicKey) && AudioPlayerEngine.playing
            ) {
                val expected = bundle.content.musicStartMs + player.currentPosition.coerceAtLeast(0L)
                val duration = AudioPlayerEngine.durationMs().toLong()
                if ((duration <= 0L || expected < duration) &&
                    kotlin.math.abs(AudioPlayerEngine.positionMs().toLong() - expected) > 150L
                ) {
                    AudioPlayerEngine.seekToPositionMs(expected)
                }
            }
            handler.postDelayed(this, 250L)
        }
    }
    private val socialById = HashMap<Long, StatusSocial>()
    private val viewedIds = HashSet<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityStatusViewerBinding.inflate(layoutInflater)
        // The status itself stays edge to edge (it is a photo or a
        // video): only the controls move away from the system bars.
        MediaInsets.edgeToEdge(this, canvas = 0xFF0B0814.toInt())
        setContentView(b.root)
        applyControlInsets()
        Motion.pressAll(b.root)
        store = LocalStore(this)

        val ownerHash = intent.getStringExtra(EXTRA_OWNER_HASH).orEmpty()
        owner = StatusRepository.ownerByHash(ownerHash)
        val current = owner
        if (current == null || current.items.isEmpty()) {
            // The list of statuses can be empty when the screen was
            // opened straight from a chat (or after the cache was
            // dropped) — then we fetch it once before giving up.
            if (ownerHash.isNotBlank()) {
                lifecycleScope.launch {
                    val refreshed = StatusRepository.refresh(store)
                    val again = StatusRepository.ownerByHash(ownerHash)
                        ?: refreshed.owners.firstOrNull { it.ownerHash == ownerHash }
                    if (again == null || again.items.isEmpty()) {
                        finish()
                    } else {
                        owner = again
                        startWatching(again)
                    }
                }
            } else {
                finish()
            }
            return
        }
        startWatching(current)
    }

    /** The common part: the segments, the name and the first status. */
    private fun startWatching(current: OwnerStatuses) {
        AudioPlayerEngine.init(this)
        AudioPlayerEngine.onPlaybackError = { reason ->
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        }

        musicPanel = StatusMusicPanelController(
            host = this,
            panel = b.statusMusicPanel,
            badge = b.statusMusicBadge,
            badgeLabel = b.tvMusicBadgeLabel,
            btnPlay = b.btnMusicPlay,
            titleView = b.tvMusicTitle,
            artistView = b.tvMusicArtist,
            artworkView = b.ivMusicArt,
            barsView = b.musicBars,
            progressView = b.musicProgress,
            btnHide = b.btnMusicHide
        )
        // Tapping the music badge opens the controls; closing the panel keeps
        // playback going. Viewers cannot remove the status owner's badge.
        b.statusMusicBadge.setOnClickListener { musicPanel.toggle() }
        musicPanel.installMovableBadge()
        b.btnMusicPanelClose.setOnClickListener { musicPanel.closePanelKeepPlayback() }
        // Hiding/editing the music sticker belongs to the editor; viewers only play it.
        b.btnMusicHide.visibility = View.GONE
        b.btnMusicPlay.setOnClickListener { musicPanel.togglePlayback() }
        musicPanel.onPanelStateChanged = { expanded ->
            // While the player is open the status waits: the song, not
            // the timer, decides how long it stays on screen.
            if (expanded) pauseAutoAdvance() else resumeAutoAdvance()
        }

        b.voiceStatusBars.barColor = android.graphics.Color.WHITE
        playbackListener = object : AudioPlayerEngine.Listener {
            override fun onPlaybackChanged() {
                musicPanel.syncPlayback()
                val voiceKey = owner?.items?.getOrNull(index)?.post?.id?.let { "voice_$it" }
                val voicePlaying = voiceKey != null && AudioPlayerEngine.isCurrent(voiceKey) && AudioPlayerEngine.playing
                b.voiceStatusBars.animating = voicePlaying
                b.btnVoicePlay.setImageResource(if (voicePlaying) R.drawable.ic_pause else R.drawable.ic_play)
                b.btnVoicePlay.contentDescription = if (voicePlaying) "إيقاف التسجيل مؤقتًا" else "تشغيل الحالة الصوتية"
            }
        }
        AudioPlayerEngine.listener = playbackListener

        if (!current.mine) {
            val latestVisibleStatusId = current.items.maxOfOrNull { it.post.id } ?: 0L
            store.markStatusOwnerSeen(current.ownerHash, latestVisibleStatusId)
        }
        buildSegments(current.items.size)
        b.tvViewerName.text = if (current.mine) "حالتك" else store.getCustomName(current.ownerHash).trim().ifBlank { current.ownerName }
        bindOwnerAvatar(current)
        b.zoneNext.setOnClickListener { next() }
        b.zonePrev.setOnClickListener { prev() }
        b.btnStatusMenu.setOnClickListener { showStatusMenu() }
        b.btnStatusClose.setOnClickListener { finish() }
        b.btnStatusLike.setOnClickListener { toggleLike() }
        b.btnStatusReply.setOnClickListener { replyToStatus() }
        b.tvStatusViews.setOnClickListener { if (current.mine) showViewers() }

        loadSocial(current)
        showAt(0)
    }

    /** Shows the real profile photo in the status header when available. */
    private fun bindOwnerAvatar(current: OwnerStatuses) {
        val name = current.ownerName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
        val bitmap = if (current.mine && store.hasProfilePhoto()) {
            runCatching { android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath) }.getOrNull()
        } else {
            store.avatarBitmap(current.ownerHash)
        }
        if (bitmap == null) {
            b.tvViewerAvatar.text = name
            UiKit.avatarGradient(b.tvViewerAvatar, current.ownerHash)
            return
        }
        b.tvViewerAvatar.text = ""
        b.tvViewerAvatar.background = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
            .create(resources, bitmap).apply { isCircular = true }
    }

    /**
     * The media fills the screen; the buttons around it must not hide
     * under the status bar or the gesture bar.
     */
    private fun applyControlInsets() {
        val captionMargin =
            (b.tvStatusCaption.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val playMargin =
            (b.btnVoicePlay.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val badgeMargin =
            (b.statusMusicBadge.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin ?: 0
        val musicMargin =
            (b.statusMusicPanel.layoutParams as? FrameLayout.LayoutParams)?.topMargin ?: 0
        val topPad = b.statusTopBar.paddingTop
        val topPadStart = b.statusTopBar.paddingLeft
        val topPadEnd = b.statusTopBar.paddingRight
        val actionsPadBottom = b.statusActionsBar.paddingBottom
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(b.statusRoot) { _, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            val cutout =
                insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val top = MediaInsets.topOffset(bars.top, cutout.top)
            val bottom = MediaInsets.bottomOffset(bars.bottom, cutout.bottom)
            // In landscape the notch sits on a side: the bar steps
            // aside from it as well.
            val side = MediaInsets.sideOffset(cutout.left, cutout.right)
            b.statusTopBar.setPadding(
                topPadStart + side,
                topPad + top,
                topPadEnd + side,
                b.statusTopBar.paddingBottom
            )
            b.statusMusicPanel.updateLayoutParams<FrameLayout.LayoutParams> {
                topMargin = MediaInsets.controlMargin(musicMargin, top)
            }
            // The bottom bar keeps its background down to the edge of
            // the screen, and only its buttons move up.
            b.statusActionsBar.setPadding(
                b.statusActionsBar.paddingLeft,
                b.statusActionsBar.paddingTop,
                b.statusActionsBar.paddingRight,
                actionsPadBottom + bottom
            )
            b.tvStatusCaption.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(captionMargin, bottom)
            }
            b.btnVoicePlay.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(playMargin, bottom)
            }
            b.statusMusicBadge.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = MediaInsets.controlMargin(badgeMargin, bottom)
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(b.statusRoot)
    }

    private fun buildSegments(count: Int) {
        b.statusSegments.removeAllViews()
        val fills = ArrayList<View>()
        val density = resources.displayMetrics.density
        for (i in 0 until count) {
            val seg = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, (2f * density).toInt(), 1f).apply {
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
        AudioPlayerEngine.stopAll()
        val bundle = current.items[i]
        val content = bundle.content

        handler.removeCallbacks(advanceRunnable)
        handler.removeCallbacks(syncStatusMusic)
        progressAnimator?.cancel()
        statusVideoPlayer?.release()
        statusVideoPlayer = null
        b.vvStatus.player = null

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
        b.tvStatusCaption.visibility = View.GONE
        b.videoOverlayLayer.removeAllViews()
        b.videoOverlayLayer.visibility = View.GONE
        b.voiceStatusBars.animating = false
        b.voiceStatusBars.visibility = View.GONE
        b.btnVoicePlay.visibility = View.GONE
        b.btnVoicePlay.setImageResource(R.drawable.ic_play)

        applySocial(bundle)
        recordView(bundle)

        // Only WHEN it was posted — the lifetime is the server's
        // business, the user does not need a countdown.
        b.tvViewerTime.text = TimeFormatter.formatRoomListTime(bundle.post.createdAtMs)
        // The song of this status (if any) rides with the media.
        musicPanel.bind(content, "status_" + bundle.post.id)
        // A status that carries a song IS a music clip: it starts
        // playing by itself. The player panel stays closed — the badge
        // is there for the user who wants the controls.
        musicPanel.autoPlay()

        when (content.kind) {
            "photo" -> {
                if (content.text.isNotBlank()) {
                    b.tvStatusCaption.text = content.text
                    b.tvStatusCaption.visibility = View.VISIBLE
                }
                val bmp = MediaHelper.decodeBase64Bitmap(content.mediaBase64, 1400)
                if (bmp != null) {
                    b.ivStatusMedia.setImageBitmap(bmp)
                    b.ivStatusMedia.visibility = View.VISIBLE
                }
                // Tapping the picture opens it full screen, where it can
                // be zoomed and dragged with two fingers — a face or a
                // number in a small status photo is unreadable otherwise.
                b.ivStatusMedia.setOnClickListener { openZoomedPhoto(content) }
                b.ivStatusMedia.isClickable = true
                // A photo without a soundtrack lasts four seconds. When a
                // track is attached, keep this same photo/status active for
                // the whole rights-holder preview instead of advancing away
                // while its audio is still playing.
                val photoDuration = if (StatusMusic.trackOf(content) != null) {
                    StatusMusic.dwellMs(content)
                } else {
                    4_000L
                }
                startProgress(photoDuration)
            }
            "video" -> {
                showVideoOverlays(content.overlays)
                if (content.text.isNotBlank()) {
                    b.tvStatusCaption.text = content.text
                    b.tvStatusCaption.visibility = View.VISIBLE
                }
                try {
                    val bytes = Base64.decode(content.mediaBase64, Base64.DEFAULT)
                    val tmp = File.createTempFile("wesal_status", ".mp4", cacheDir)
                    tmp.writeBytes(bytes)
                    b.vvStatus.visibility = View.VISIBLE
                    b.vvStatus.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    val player = ExoPlayer.Builder(this).build()
                    player.volume = if (content.muteVideoAudio) 0f else 1f
                    statusVideoPlayer = player
                    b.vvStatus.player = player
                    player.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) {
                                val duration = player.duration
                                if (duration > 0L) {
                                    // Both the segment and auto-advance use the exact
                                    // duration reported by the decoded media.
                                    startProgress(duration, exactDuration = true)
                                    player.play()
                                    if (StatusMusic.trackOf(content) != null) {
                                        handler.removeCallbacks(syncStatusMusic)
                                        handler.post(syncStatusMusic)
                                    }
                                }
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            Toast.makeText(this@StatusViewerActivity, "تعذر تشغيل الفيديو", Toast.LENGTH_SHORT).show()
                            next()
                        }
                    })
                    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(tmp)))
                    player.prepare()
                } catch (_: Throwable) {
                    next()
                }
            }
            "voice" -> {
                b.bgStatusGradient.visibility = View.VISIBLE
                b.tvStatusText.visibility = View.VISIBLE
                b.tvStatusText.text = content.text.ifBlank { "تسجيل صوتي" }
                b.voiceStatusBars.visibility = View.VISIBLE
                b.btnVoicePlay.visibility = View.VISIBLE
                b.btnVoicePlay.contentDescription = "تشغيل الحالة الصوتية"
                b.btnVoicePlay.setOnClickListener { playVoice(bundle) }
                // The clip decides how long the status stays.
                val seconds = content.durationSec.coerceIn(3, AppConfig.MAX_VOICE_SECONDS)
                startProgress(seconds * 1000L)
            }
            "music" -> {
                b.bgStatusGradient.visibility = View.VISIBLE
                // Track metadata is shown by the single draggable music badge, not duplicated at center.
                b.tvStatusText.visibility = View.GONE
                startProgress(StatusMusic.dwellMs(content))
            }
            else -> {
                b.bgStatusGradient.visibility = View.VISIBLE
                b.tvStatusText.visibility = View.VISIBLE
                b.tvStatusText.text = content.text
                startProgress(5_000L)
            }
        }
    }

    /** Plays the clip of a voice status inside the viewer. */
    private fun playVoice(bundle: StatusBundle) {
        val key = "voice_" + bundle.post.id
        if (AudioPlayerEngine.isCurrent(key)) {
            AudioPlayerEngine.togglePause()
            return
        }
        val content = bundle.content
        if (content.mediaBase64.isBlank()) {
            Toast.makeText(this, "مفيش تسجيل في الحالة", Toast.LENGTH_SHORT).show()
            return
        }
        val bytes = try {
            Base64.decode(content.mediaBase64, Base64.DEFAULT)
        } catch (_: Throwable) {
            null
        }
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(this, "تعذر تشغيل التسجيل", Toast.LENGTH_SHORT).show()
            return
        }
        AudioPlayerEngine.playBytes(key, bytes, "m4a")
    }

    private fun startProgress(durationMs: Long, exactDuration: Boolean = false) {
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
        if (!exactDuration && !UiKit.animationsEnabled(this)) {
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

    /** The music player is open: the status waits for the user. */
    private fun pauseAutoAdvance() {
        handler.removeCallbacks(advanceRunnable)
        progressAnimator?.pause()
    }

    /** The player closed: the status carries on from where it stopped. */
    private fun resumeAutoAdvance() {
        val anim = progressAnimator ?: return
        val total = anim.duration
        val elapsed = anim.currentPlayTime
        try { anim.resume() } catch (_: Throwable) {
        }
        handler.removeCallbacks(advanceRunnable)
        handler.postDelayed(advanceRunnable, (total - elapsed).coerceAtLeast(800L))
    }

    private fun prev() {
        if (index > 0) showAt(index - 1)
    }

    private fun loadSocial(current: OwnerStatuses) {
        if (!store.isPhoneRegistered()) return
        val ids = current.items.map { it.post.id }.filter { it > 0L }
        if (ids.isEmpty()) return
        lifecycleScope.launch {
            val res = SupabaseApi.statusSocial(store.getMyPhoneHash(), store.getAuthTokenHash(), ids)
            if (res is ApiResult.Success) {
                for (item in res.data) socialById[item.statusId] = item
                owner?.items?.getOrNull(index)?.let { applySocial(it) }
            }
        }
    }

    private fun showVideoOverlays(overlays: List<StatusTextOverlay>) {
        if (overlays.isEmpty()) return
        val layer = b.videoOverlayLayer
        layer.visibility = View.VISIBLE
        layer.post {
            if (layer.width <= 0 || layer.height <= 0) return@post
            overlays.take(30).forEach { overlay ->
                val tv = TextView(this).apply {
                    text = overlay.text.take(500)
                    textSize = overlay.sizeSp.coerceIn(10f, 72f)
                    setTextColor(overlay.color)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setShadowLayer(8f, 0f, 2f, android.graphics.Color.argb(170, 0, 0, 0))
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    contentDescription = overlay.text
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                layer.addView(tv, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                tv.post {
                    tv.x = overlay.x.coerceIn(0f, 1f) * layer.width - tv.width / 2f
                    tv.y = overlay.y.coerceIn(0f, 1f) * layer.height - tv.height / 2f
                }
            }
        }
    }

    private fun applySocial(bundle: StatusBundle) {
        val current = owner ?: return
        val social = socialById[bundle.post.id]
        val liked = social?.likedByMe == true
        val likes = social?.likes ?: 0
        b.btnStatusLike.visibility = if (current.mine) View.GONE else View.VISIBLE
        b.btnStatusLike.text = if (liked) "إعجاب · $likes" else "إعجاب${if (likes > 0) " · $likes" else ""}"
        if (current.mine) {
            b.tvStatusViews.visibility = View.VISIBLE
            b.tvStatusViews.text = "${social?.views ?: 0} مشاهدة · ${social?.likes ?: 0} إعجاب"
        } else {
            b.tvStatusViews.visibility = View.GONE
        }
        b.btnStatusReply.visibility = if (current.mine) View.GONE else View.VISIBLE
        b.btnStatusReply.text = "رد"
    }

    /**
     * Opens the picture of the status full screen, where it can be
     * zoomed in and dragged around.
     *
     * The status itself is small on the phone: a face, a number or a
     * line of text in a photo is not readable there. The zoom viewer
     * (the same one the chats use) is already written and already
     * knows how to pinch, double-tap and fit the picture to the
     * screen.
     */
    private fun openZoomedPhoto(content: StatusContent) {
        if (content.mediaBase64.isBlank()) return
        // The status waits while the picture is being looked at.
        pauseAutoAdvance()
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    val bytes = Base64.decode(content.mediaBase64, Base64.DEFAULT)
                    if (bytes.isEmpty()) {
                        null
                    } else {
                        val out = File(cacheDir, "status_zoom_${content.mediaBase64.length}.jpg")
                        out.writeBytes(bytes)
                        out
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                Toast.makeText(this@StatusViewerActivity, "تعذر فتح الصورة", Toast.LENGTH_SHORT).show()
                resumeAutoAdvance()
                return@launch
            }
            val meta = content.text.takeIf { it.isNotBlank() } ?: "حالة"
            startActivity(
                Intent(this@StatusViewerActivity, ImageViewerActivity::class.java)
                    .putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                    .putExtra(ImageViewerActivity.EXTRA_META, meta)
            )
        }
    }

    private fun recordView(bundle: StatusBundle) {
        val current = owner ?: return
        if (current.mine || !store.isPhoneRegistered()) return
        if (!viewedIds.add(bundle.post.id)) return
        lifecycleScope.launch {
            val res = SupabaseApi.statusEvent(store.getMyPhoneHash(), store.getAuthTokenHash(), bundle.post.id, "view")
            if (res is ApiResult.Success) {
                val prev = socialById[bundle.post.id]
                socialById[bundle.post.id] = (prev ?: res.data).copy(views = res.data.views, likes = res.data.likes)
            }
        }
    }

    private fun toggleLike() {
        val current = owner ?: return
        val bundle = current.items.getOrNull(index) ?: return
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم هاتفك الأول", Toast.LENGTH_SHORT).show()
            return
        }
        // Your own status is not one of your fans: the server refuses
        // it too (`own_status`), and here the heart simply never pops.
        if (current.mine) {
            Toast.makeText(this, "لا يمكنك الإعجاب بحالتك أنت", Toast.LENGTH_SHORT).show()
            return
        }
        // optimistic heart pop + floating hearts (the pamper moment)
        UiKit.pop(b.btnStatusLike)
        spawnFloatingHearts()
        lifecycleScope.launch {
            val res = SupabaseApi.statusEvent(store.getMyPhoneHash(), store.getAuthTokenHash(), bundle.post.id, "like")
            if (res is ApiResult.Success) {
                val prev = socialById[bundle.post.id]
                socialById[bundle.post.id] = (prev ?: res.data).copy(
                    likedByMe = res.data.likedByMe, likes = res.data.likes, views = res.data.views
                )
                applySocial(bundle)
            } else if (res is ApiResult.Error && res.code == "own_status") {
                Toast.makeText(this@StatusViewerActivity, "لا يمكنك الإعجاب بحالتك أنت", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun spawnFloatingHearts() {
        if (!UiKit.animationsEnabled(this)) return
        val density = resources.displayMetrics.density
        repeat(5) { i ->
            val heart = android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_heart)
                setColorFilter(if (i % 2 == 0) 0xFFE85D75.toInt() else 0xFF9B5DE5.toInt())
                alpha = 0.95f
            }
            val iconSize = ((20 + i * 3) * density).toInt()
            val lp = android.widget.FrameLayout.LayoutParams(
                iconSize,
                iconSize
            ).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = (86 * density).toInt()
                marginStart = ((i - 2) * 26 * density).toInt()
            }
            b.statusRoot.addView(heart, lp)
            heart.animate()
                .translationY(-(150 + i * 34) * density)
                .translationX(((i % 3) - 1) * 18 * density)
                .alpha(0f)
                .setDuration(850L + i * 130L)
                .setStartDelay(i * 70L)
                .withEndAction { b.statusRoot.removeView(heart) }
                .start()
        }
    }

    /** Reply: opens the DM with the owner, prefilled as a status reply (or explains for my own). */
    private fun replyToStatus() {
        val current = owner ?: return
        if (current.mine) {
            showViewers()
            return
        }
        val bundle = current.items.getOrNull(index)
        val snippet = bundle?.content?.text?.take(60).orEmpty()
        val draft = if (snippet.isNotBlank()) "ردًا على حالتك: «$snippet»\n" else "ردًا على حالتك: "
        val target = PhoneUser(
            phoneHash = current.ownerHash,
            phoneDisplay = "",
            displayName = current.ownerName,
            identityPubSpki = bundle?.post?.ownerPubSpki.orEmpty()
        )
        lifecycleScope.launch {
            val roomHash = DmLauncher.ensureDmRoom(store, target, current.ownerName)
            if (roomHash != null) {
                DmLauncher.openChat(this@StatusViewerActivity, roomHash, draft)
                finish()
            } else {
                Toast.makeText(this@StatusViewerActivity, "تعذر فتح المحادثة — اتأكد من الإنترنت", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Hands the status (with its song) over to a person: it lands in
     * the chat as the message it really is.
     */
    private fun shareStatusToPerson() {
        val current = owner ?: return
        val bundle = current.items.getOrNull(index) ?: return
        val content = bundle.content
        StatusShare.pickPerson(this) { user ->
            lifecycleScope.launch {
                val file = StatusShare.writePayload(this@StatusViewerActivity, content)
                if (file == null) {
                    Toast.makeText(
                        this@StatusViewerActivity,
                        "تعذر تجهيز الحالة للإرسال",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                val roomHash = DmLauncher.ensureDmRoom(store, user, user.displayName)
                if (roomHash == null) {
                    Toast.makeText(
                        this@StatusViewerActivity,
                        "تعذر فتح المحادثة — اتأكد من الإنترنت",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                startActivity(
                    Intent(this@StatusViewerActivity, ChatActivity::class.java)
                        .putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
                        .putExtra(ChatActivity.EXTRA_SHARE_STATUS_PATH, file.absolutePath)
                )
            }
        }
    }

    private fun showViewers() {
        val current = owner ?: return
        val bundle = current.items.getOrNull(index) ?: return
        val social = socialById[bundle.post.id]
        val viewers = social?.viewers.orEmpty()
        val likers = social?.likers.orEmpty()
        // WhatsApp-style sheet: avatar rows for who viewed and who liked.
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(6))
        }
        fun sectionTitle(text: String) {
            column.addView(TextView(this).apply {
                this.text = text
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@StatusViewerActivity, R.color.brand_primary))
                setPadding(0, dp(10), 0, dp(4))
            })
        }
        fun personRow(info: StatusViewerInfo) {
            val row = LinearLayout(this@StatusViewerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            val name = info.displayName.ifBlank { "صديق" }
            val avatar = TextView(this@StatusViewerActivity).apply {
                text = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(android.graphics.Color.WHITE)
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            }
            UiKit.avatarGradient(avatar, info.phoneHash)
            store.avatarBitmap(info.phoneHash)?.let { bmp ->
                avatar.text = ""
                avatar.background = android.graphics.drawable.BitmapDrawable(resources, bmp)
            }
            row.addView(avatar)
            val texts = LinearLayout(this@StatusViewerActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
            }
            texts.addView(TextView(this@StatusViewerActivity).apply {
                text = name
                textSize = 14.5f
                setTextColor(ContextCompat.getColor(this@StatusViewerActivity, R.color.text_primary))
            })
            if (info.atMs > 0) {
                texts.addView(TextView(this@StatusViewerActivity).apply {
                    text = TimeFormatter.formatRoomListTime(info.atMs)
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(this@StatusViewerActivity, R.color.text_secondary))
                })
            }
            row.addView(texts)
            column.addView(row)
        }
        sectionTitle("المشاهدات · ${social?.views ?: 0}")
        if (viewers.isEmpty()) {
            column.addView(TextView(this).apply { text = "لسه محدش شاف الحالة دي"; textSize = 13f })
        } else viewers.forEach { personRow(it) }
        sectionTitle("الإعجابات · ${social?.likes ?: 0}")
        if (likers.isEmpty()) {
            column.addView(TextView(this).apply { text = "لسه مفيش لايكات"; textSize = 13f })
        } else likers.forEach { personRow(it) }
        val scroll = android.widget.ScrollView(this).apply { addView(column) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("إحصائيات الحالة")
            .setView(scroll)
            .setPositiveButton("تمام", null)
            .show()
        // fill any missing avatars for next open + refresh counts
        val missing = (viewers + likers).map { it.phoneHash }.distinct()
            .filter { store.getAvatarEntry(it) == null }
        if (missing.isNotEmpty()) {
            lifecycleScope.launch {
                val av = SupabaseApi.getAvatars(store.getMyPhoneHash(), store.getAuthTokenHash(), missing)
                if (av is ApiResult.Success) {
                    for (info in av.data) {
                        store.putAvatarEntry(info.phoneHash, info.avatarVer, info.avatarB64)
                    }
                }
            }
        }
        loadSocial(current)
    }

    private fun showStatusMenu() {
        val current = owner ?: return
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(18))
            setBackgroundColor(ContextCompat.getColor(this@StatusViewerActivity, R.color.bg_surface))
        }
        val actions = if (current.mine) listOf(
            Triple(R.drawable.ic_visibility, "المشاهدات والإعجابات") { showViewers() },
            Triple(R.drawable.ic_share, "مشاركة الحالة") { shareStatusToPerson() },
            Triple(R.drawable.ic_delete, "حذف الحالة") { deleteCurrent() }
        ) else listOf(
            Triple(R.drawable.ic_heart, "إعجاب") { toggleLike() },
            Triple(R.drawable.ic_reply, "الرد على الحالة") { replyToStatus() },
            Triple(R.drawable.ic_share, "مشاركة الحالة") { shareStatusToPerson() }
        )
        actions.forEachIndexed { index, action ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(50)
                setPadding(dp(8), 0, dp(8), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    action.third()
                }
            }
            val icon = android.widget.ImageView(this).apply {
                setImageResource(action.first)
                setColorFilter(if (current.mine && index == actions.lastIndex) 0xFFE04F5F.toInt() else 0xFF8B5CF6.toInt())
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            row.addView(icon)
            row.addView(TextView(this).apply {
                text = action.second
                textSize = 15f
                setTextColor(if (current.mine && index == actions.lastIndex) 0xFFE04F5F.toInt() else ContextCompat.getColor(this@StatusViewerActivity, R.color.text_primary))
                setPadding(dp(14), 0, 0, 0)
            })
            content.addView(row)
            if (current.mine && index == 1) {
                content.addView(View(this).apply {
                    setBackgroundColor(0x22333333)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                })
            }
        }
        dialog.setContentView(content)
        dialog.show()
    }

    private fun deleteCurrent() {
        val current = owner ?: return
        val bundle = current.items.getOrNull(index) ?: return
        lifecycleScope.launch {
            val res = SupabaseApi.deleteStatus(store.getMyPhoneHash(), store.getAuthTokenHash(), bundle.post.id)
            if (res is ApiResult.Success) {
                Toast.makeText(this@StatusViewerActivity, "تم حذف الحالة", Toast.LENGTH_SHORT).show()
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

    override fun onResume() {
        super.onResume()
        // Coming back from the zoom viewer: the status carries on from
        // where it stopped. The player being open is the one reason to
        // stay paused.
        if (::musicPanel.isInitialized && musicPanel.expanded) return
        if (statusVideoPlayer?.playbackState == Player.STATE_READY) statusVideoPlayer?.play()
        resumeAutoAdvance()
    }

    override fun onPause() {
        handler.removeCallbacks(advanceRunnable)
        handler.removeCallbacks(syncStatusMusic)
        progressAnimator?.pause()
        statusVideoPlayer?.pause()
        // Leaving the status puts the player away and stops the song.
        if (::musicPanel.isInitialized) musicPanel.collapse()
        super.onPause()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(advanceRunnable)
        handler.removeCallbacks(syncStatusMusic)
        progressAnimator?.cancel()
        if (::musicPanel.isInitialized) musicPanel.collapse()
        if (AudioPlayerEngine.listener === playbackListener) AudioPlayerEngine.listener = null
        playbackListener = null
        b.vvStatus.player = null
        statusVideoPlayer?.release()
        statusVideoPlayer = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OWNER_HASH = "extra_status_owner_hash"
    }
}
