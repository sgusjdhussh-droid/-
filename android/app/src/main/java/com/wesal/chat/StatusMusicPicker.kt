package com.wesal.chat

import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Wesal's own music search — the only place a status song comes from.
 *
 * The phone's music library is never read: tracks are searched online
 * (iTunes first, Deezer as the Arabic-rich fallback) and only the
 * rights-holder's own preview URL is kept.
 */
object StatusMusicPicker {

    /** Opens the picker; [onPicked] receives the chosen track. */
    fun show(activity: AppCompatActivity, onPicked: (MusicTrack) -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        val searchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(activity).apply {
            hint = "اسم الأغنية أو المطرب 🎵"
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        // There is no "search" button any more: the search starts the
        // moment the first letter is typed.
        val goBtn = MaterialButton(activity).apply {
            text = "🎧 بحث Wesal"
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            isEnabled = false
            alpha = 0.5f
        }
        searchRow.addView(input)
        searchRow.addView(goBtn)
        root.addView(searchRow)

        val hint = TextView(activity).apply {
            text = "🎧 دوّر على أغنية من بحث Wesal — مش من ملفات الجهاز"
            textSize = 12f
            setPadding(dp(4), dp(8), dp(4), dp(4))
            setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_secondary))
        }
        root.addView(hint)

        // The saved songs (favourites + recent) come first, so they are
        // always one tap away.
        val savedBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(savedBox)

        val results = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val scroller = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(results)
        }
        root.addView(scroller)

        sheet.setContentView(root)
        Motion.pressAll(root)

        // The saved list refreshes itself through this holder (a local
        // function cannot be called before it is declared).
        lateinit var refreshSaved: () -> Unit

        fun clearResults() {
            results.removeAllViews()
        }

        fun showMessage(text: String) {
            clearResults()
            results.addView(TextView(activity).apply {
                this.text = text
                textSize = 13.5f
                setPadding(dp(8), dp(10), dp(8), dp(10))
            })
        }

        fun trackRow(track: MusicTrack) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                contentDescription = "اختيار الأغنية ${track.title}${track.artist.takeIf { it.isNotBlank() }?.let { "، $it" }.orEmpty()}"
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            val art = ImageView(activity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_music_art_circle)
                contentDescription = "صورة الأغنية"
            }
            row.addView(art)
            if (track.artworkUrl.isNotBlank()) {
                RemoteImageLoader.load(activity.lifecycleScope, track.artworkUrl, art)
            } else {
                art.setImageResource(R.drawable.ic_music_note_brand)
            }

            val texts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = dp(10) }
            }
            texts.addView(TextView(activity).apply {
                text = track.title
                textSize = 14.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_primary))
            })
            val meta = buildString {
                if (track.artist.isNotBlank()) append(track.artist)
                if (track.durationMs > 0) {
                    if (isNotEmpty()) append("  •  ")
                    append(track.durationText())
                }
            }
            texts.addView(TextView(activity).apply {
                text = meta
                textSize = 12f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_secondary))
            })
            row.addView(texts)

            val previewKey = "status_pick_${track.trackId}_${track.previewUrl.hashCode()}"
            val previewBtn = ImageButton(activity).apply {
                setImageResource(R.drawable.ic_play)
                background = null
                setColorFilter(0xFF6D28D9.toInt())
                contentDescription = "تشغيل معاينة ${track.title}"
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            }
            previewBtn.setOnClickListener {
                if (AudioPlayerEngine.isCurrent(previewKey) && AudioPlayerEngine.playing) {
                    AudioPlayerEngine.togglePause()
                    previewBtn.setImageResource(R.drawable.ic_play)
                    previewBtn.contentDescription = "تشغيل معاينة ${track.title}"
                } else {
                    AudioPlayerEngine.playUrl(previewKey, track.previewUrl)
                    previewBtn.setImageResource(R.drawable.ic_pause)
                    previewBtn.contentDescription = "إيقاف معاينة ${track.title} مؤقتًا"
                }
            }
            row.addView(previewBtn)

            // The star: save the song in the favourites.
            val store = try { LocalStore(activity) } catch (_: Throwable) { null }
            val star = TextView(activity).apply {
                text = if (store?.getFavoriteTracks()?.any { it.trackId == track.trackId } == true) "⭐" else "☆"
                textSize = 19f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                isFocusable = true
                contentDescription = if (store?.getFavoriteTracks()?.any { it.trackId == track.trackId } == true) {
                    "إزالة ${track.title} من المفضلة"
                } else {
                    "إضافة ${track.title} إلى المفضلة"
                }
                setOnClickListener {
                    val now = !(store?.getFavoriteTracks()?.any { it.trackId == track.trackId } == true)
                    store?.setFavoriteTrack(track, now)
                    text = if (now) "⭐" else "☆"
                    contentDescription = if (now) "إزالة ${track.title} من المفضلة" else "إضافة ${track.title} إلى المفضلة"
                    refreshSaved()
                }
            }
            row.addView(star)

            Motion.ripple(row)
            row.setOnClickListener {
                AudioPlayerEngine.stopAll()
                sheet.dismiss()
                onPicked(track)
            }
            results.addView(row)
        }

        fun savedRow(track: MusicTrack, tag: String) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                isFocusable = true
                contentDescription = "اختيار الأغنية ${track.title}${track.artist.takeIf { it.isNotBlank() }?.let { "، $it" }.orEmpty()}"
                setPadding(dp(2), dp(4), dp(2), dp(4))
            }
            val art = ImageView(activity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_music_art_circle)
                contentDescription = "صورة الأغنية"
            }
            row.addView(art)
            if (track.artworkUrl.isNotBlank()) {
                RemoteImageLoader.load(activity.lifecycleScope, track.artworkUrl, art)
            } else {
                art.setImageResource(R.drawable.ic_music_note_brand)
            }
            val label = if (track.artist.isBlank()) track.title else "${track.title} — ${track.artist}"
            row.addView(TextView(activity).apply {
                text = label
                textSize = 13.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = dp(10) }
            })
            Motion.ripple(row)
            row.setOnClickListener {
                AudioPlayerEngine.stopAll()
                sheet.dismiss()
                onPicked(track)
            }
            savedBox.addView(row)
        }

        /** The songs the user already saved (favourites first). */
        fun showSaved() {
            savedBox.removeAllViews()
            val store = try { LocalStore(activity) } catch (_: Throwable) { null }
            val favorites = try { store?.getFavoriteTracks().orEmpty() } catch (_: Throwable) { emptyList() }
            val recent = try { store?.getRecentTracks().orEmpty() } catch (_: Throwable) { emptyList() }
            if (favorites.isEmpty() && recent.isEmpty()) return
            if (favorites.isNotEmpty()) {
                savedBox.addView(TextView(activity).apply {
                    text = "⭐ المفضلة"
                    textSize = 12.5f
                    setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.brand_primary))
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                })
                favorites.forEach { savedRow(it, "fav") }
            }
            if (recent.isNotEmpty()) {
                savedBox.addView(TextView(activity).apply {
                    text = "🕘 آخر الأغاني"
                    textSize = 12.5f
                    setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.brand_primary))
                    setPadding(dp(2), dp(8), dp(2), dp(2))
                })
                recent.forEach { savedRow(it, "recent") }
            }
        }

        refreshSaved = { showSaved() }

        // The search runs on every keystroke — but only the LAST one
        // counts: an older answer that arrives late is thrown away.
        var searchToken = 0
        var debounce: android.os.Handler? = null

        fun load() {
            val q = input.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) {
                showMessage("اكتب اسم الأغنية أو المطرب الأول")
                return
            }
            val token = ++searchToken
            showMessage("بيبحث... 🎧")
            activity.lifecycleScope.launch {
                val tracks = withContext(Dispatchers.IO) { MusicApi.search(q) }
                // A newer search has already started: this answer is old.
                if (token != searchToken) return@launch
                if (tracks.isEmpty()) {
                    showMessage("مفيش نتائج — جرّب كلمة تانية")
                } else {
                    clearResults()
                    tracks.forEach { trackRow(it) }
                }
            }
        }

        // Typing is enough: the search starts by itself, and it waits a
        // moment so a fast typist does not fire ten searches.
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val hasText = !s?.toString()?.trim().isNullOrEmpty()
                goBtn.isEnabled = hasText
                goBtn.alpha = if (hasText) 1f else 0.5f
                debounce?.removeCallbacksAndMessages(null)
                if (!hasText) {
                    searchToken++
                    showMessage("اكتب اسم الأغنية أو المطرب — والبحث هيلاقيها لوحده 🎧")
                    return
                }
                val handler = debounce ?: android.os.Handler(activity.mainLooper).also { debounce = it }
                handler.postDelayed({ load() }, 320L)
            }
        })

        // The button is only a second way in — the search does not wait
        // for it.
        goBtn.setOnClickListener { load() }
        input.setOnEditorActionListener { _, _, _ -> load(); true }
        sheet.setOnDismissListener { AudioPlayerEngine.stopAll() }
        sheet.show()
        // Half of the screen: the song list is big enough to browse.
        sheet.behavior?.apply {
            peekHeight = (activity.resources.displayMetrics.heightPixels * 0.62).toInt()
            isFitToContents = false
            state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        showSaved()
        showMessage("اكتب اسم الأغنية أو المطرب وبنجيبلك preview رسمي 🎧")
    }
}
