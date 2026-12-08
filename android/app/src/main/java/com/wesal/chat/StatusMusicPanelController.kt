package com.wesal.chat

import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * The music player of a status.
 *
 * A ♪ badge sits on the photo/video. Tapping it slides a player down
 * from the TOP of the screen (title, artist, artwork, a dancing
 * equalizer and a play/pause button); tapping it again lifts the
 * player back up and stops the song.
 *
 * The song itself is streamed from Wesal's own music search — the
 * phone's music library is never involved.
 */
class StatusMusicPanelController(
    private val host: AppCompatActivity,
    private val panel: View,
    private val badge: View,
    private val badgeLabel: TextView,
    private val btnPlay: ImageButton,
    private val titleView: TextView,
    private val artistView: TextView,
    private val artworkView: ImageView,
    private val barsView: MusicBarsView,
    private val progressView: ProgressBar? = null
) {

    private val state = StatusMusicPanelState()
    private var track: MusicTrack? = null
    private var playbackKey: String = ""

    /** Told when the player opens or closes (the viewer pauses its timer). */
    var onPanelStateChanged: ((Boolean) -> Unit)? = null

    val expanded: Boolean get() = state.expanded

    /** Points the badge + panel at a status (or clears them). */
    fun bind(content: StatusContent, playbackKey: String) {
        // A new status always starts with a closed player.
        collapse()
        this.playbackKey = playbackKey
        val t = StatusMusic.trackOf(content)
        track = t
        if (t == null) {
            badge.visibility = View.GONE
            return
        }
        val info = StatusMusic.badgeFor(content)
        titleView.text = info.title
        artistView.text = info.artist
        badgeLabel.text = info.label()
        badge.visibility = View.VISIBLE
        badge.contentDescription = info.label()
        if (info.artworkUrl.isNotBlank()) {
            RemoteImageLoader.load(host.lifecycleScope, info.artworkUrl, artworkView)
        } else {
            artworkView.setImageResource(R.drawable.ic_music_note)
        }
        progressView?.progress = 0
        syncPlayback()
    }

    /** The badge was tapped: show the player or put it away again. */
    fun toggle() {
        if (state.toggle()) {
            showPanel()
            onPanelStateChanged?.invoke(true)
        } else {
            hidePanel()
            AudioPlayerEngine.stopAll()
            syncPlayback()
            onPanelStateChanged?.invoke(false)
        }
    }

    fun collapse() {
        state.close()
        panel.animate().cancel()
        panel.visibility = View.GONE
        panel.translationY = 0f
        AudioPlayerEngine.stopAll()
        syncPlayback()
    }

    /** Play / pause the song of this status. */
    fun togglePlayback() {
        val t = track ?: return
        val key = playbackKey
        if (key.isBlank()) return
        if (AudioPlayerEngine.isCurrent(key) && AudioPlayerEngine.playing) {
            AudioPlayerEngine.togglePause()
        } else {
            playTrack(t)
        }
    }

    private fun playTrack(t: MusicTrack) {
        val key = playbackKey
        if (t.source == "deezer" && t.trackId != 0L) {
            // Deezer preview links are signed and expire — refresh them
            // before playing instead of failing with a dead link.
            host.lifecycleScope.launch {
                val fresh = MusicApi.refreshPreview(t)
                AudioPlayerEngine.playUrl(key, fresh ?: t.previewUrl)
            }
        } else {
            AudioPlayerEngine.playUrl(key, t.previewUrl)
        }
    }

    /** Mirrors the engine state into the panel (icon, bars, progress). */
    fun syncPlayback() {
        val t = track
        val isCurrent = t != null && playbackKey.isNotBlank() && AudioPlayerEngine.isCurrent(playbackKey)
        val playing = isCurrent && AudioPlayerEngine.playing
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPlay.contentDescription = if (playing) "إيقاف الأغنية" else "تشغيل الأغنية"
        barsView.animating = playing
        progressView?.let { bar ->
            val dur = if (isCurrent) AudioPlayerEngine.durationMs() else 0
            val total = if (dur > 0) dur else (t?.durationMs?.toInt() ?: 0).coerceAtLeast(1)
            bar.max = total
            bar.progress = if (isCurrent) AudioPlayerEngine.positionMs() else 0
        }
    }

    private fun showPanel() {
        panel.visibility = View.VISIBLE
        if (!UiKit.animationsEnabled(host)) {
            panel.translationY = 0f
            return
        }
        panel.post {
            val h = if (panel.height > 0) panel.height else panel.measuredHeight
            panel.animate().cancel()
            panel.translationY = -h.toFloat()
            panel.animate()
                .translationY(0f)
                .setDuration(340L)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        }
    }

    private fun hidePanel() {
        if (!UiKit.animationsEnabled(host)) {
            panel.visibility = View.GONE
            return
        }
        panel.animate().cancel()
        panel.post {
            val h = if (panel.height > 0) panel.height else panel.measuredHeight
            panel.animate()
                .translationY(-h.toFloat())
                .setDuration(240L)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction { panel.visibility = View.GONE }
                .start()
        }
    }
}
