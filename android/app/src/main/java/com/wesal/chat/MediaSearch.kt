package com.wesal.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Tiny network-image loader (thumbnails) with an in-memory cache. */
object RemoteImageLoader {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(scope: CoroutineScope, url: String, into: ImageView) {
        cache.get(url)?.let { into.setImageBitmap(it); return }
        into.tag = url
        into.setImageDrawable(null)
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } catch (_: Throwable) {
                    null
                }
            }
            if (bmp != null) {
                cache.put(url, bmp)
                if (into.tag == url) into.setImageBitmap(bmp)
            }
        }
    }

    fun downloadBytes(url: String, maxBytes: Int): ByteArray? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxBytes) return null
            }
            out.toByteArray()
        }
    } catch (_: Throwable) {
        null
    }
}

/** Funny-GIF search & pick (Giphy public API), for chats and statuses. */
object GifPicker {

    // Giphy's long-standing public beta key (rate-limited; failures are handled gracefully)
    private const val API_KEY = "dc6zaTOxFJmzC"

    data class GifItem(val title: String, val thumbUrl: String, val gifUrl: String, val smallGifUrl: String)

    fun show(activity: AppCompatActivity, onPicked: (ByteArray) -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        val searchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(activity).apply {
            hint = "دور على GIF مضحك 😂"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val goBtn = MaterialButton(activity).apply {
            text = "بحث"
            minHeight = dp(48)
        }
        searchRow.addView(input)
        searchRow.addView(goBtn)
        root.addView(searchRow)
        val recycler = RecyclerView(activity).apply {
            layoutManager = GridLayoutManager(activity, 3)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(380)
            ).apply { topMargin = dp(10) }
        }
        root.addView(recycler)
        sheet.setContentView(root)
        Motion.pressAll(root)

        val adapter = GifAdapter(activity) { item ->
            sheet.dismiss()
            Toast.makeText(activity, "جاري تحميل الـ GIF...", Toast.LENGTH_SHORT).show()
            activity.lifecycleScope.launch {
                var bytes = withContext(Dispatchers.IO) { RemoteImageLoader.downloadBytes(item.gifUrl, 480_000) }
                if (bytes == null && item.smallGifUrl.isNotBlank()) {
                    bytes = withContext(Dispatchers.IO) { RemoteImageLoader.downloadBytes(item.smallGifUrl, 480_000) }
                }
                if (bytes != null) onPicked(bytes) else Toast.makeText(
                    activity, "الـ GIF ده كبير على الإرسال — جرّب واحد تاني", Toast.LENGTH_LONG
                ).show()
            }
        }
        recycler.adapter = adapter

        fun load(query: String?) {
            activity.lifecycleScope.launch {
                val items = withContext(Dispatchers.IO) { fetch(query) }
                if (items.isEmpty()) {
                    Toast.makeText(activity, "مفيش نتائج — جرّب كلمة تانية", Toast.LENGTH_SHORT).show()
                }
                adapter.submit(items)
            }
        }
        goBtn.setOnClickListener { load(input.text?.toString()?.trim()?.ifBlank { null }) }
        load(null)
        sheet.show()
    }

    private fun fetch(query: String?): List<GifItem> = try {
        val url = if (query.isNullOrBlank()) {
            "https://api.giphy.com/v1/gifs/trending?api_key=$API_KEY&limit=24&rating=pg-13"
        } else {
            "https://api.giphy.com/v1/gifs/search?api_key=$API_KEY&limit=24&rating=pg-13&q=" +
                URLEncoder.encode(query, "UTF-8")
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 9000
        conn.readTimeout = 9000
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val data = JSONObject(text).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<GifItem>()
        for (i in 0 until data.length()) {
            val g = data.optJSONObject(i) ?: continue
            val images = g.optJSONObject("images") ?: continue
            val thumb = images.optJSONObject("fixed_width_still")?.optString("url").orEmpty()
            val gif = images.optJSONObject("fixed_width")?.optString("url").orEmpty()
            val small = images.optJSONObject("fixed_width_small")?.optString("url").orEmpty()
            if (thumb.isNotBlank() && gif.isNotBlank()) {
                out.add(GifItem(g.optString("title", "GIF"), thumb, gif, small))
            }
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }

    private class GifAdapter(
        private val activity: AppCompatActivity,
        private val onClick: (GifItem) -> Unit
    ) : RecyclerView.Adapter<GifAdapter.VH>() {
        private var items: List<GifItem> = emptyList()

        fun submit(list: List<GifItem>) {
            items = list
            notifyDataSetChanged()
        }

        inner class VH(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val size = (parent.resources.displayMetrics.widthPixels - 64) / 3
            val img = ImageView(activity).apply {
                layoutParams = recyclerParams(size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setPadding(3, 3, 3, 3)
            }
            return VH(img)
        }

        private fun recyclerParams(size: Int): RecyclerView.LayoutParams =
            RecyclerView.LayoutParams(size, size)

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            RemoteImageLoader.load(activity.lifecycleScope, item.thumbUrl, holder.img)
            Motion.pressable(holder.img)
            holder.img.setOnClickListener { onClick(item) }
        }
    }
}

/** Song search (iTunes Search API — keyless) for music statuses. */
object MusicPicker {

    data class Track(val name: String, val artist: String, val previewUrl: String)

    fun show(activity: AppCompatActivity, onPicked: (Track) -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        val searchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(activity).apply {
            hint = "اسم أغنية أو مطرب 🎵"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val goBtn = MaterialButton(activity).apply {
            text = "بحث"
            minHeight = dp(48)
        }
        searchRow.addView(input)
        searchRow.addView(goBtn)
        root.addView(searchRow)
        val results = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        root.addView(results)
        sheet.setContentView(root)
        Motion.pressAll(root)

        fun load() {
            val q = input.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) return
            results.removeAllViews()
            results.addView(TextView(activity).apply { text = "بيبحث... 🎧" })
            activity.lifecycleScope.launch {
                val tracks = withContext(Dispatchers.IO) { fetch(q) }
                results.removeAllViews()
                if (tracks.isEmpty()) {
                    results.addView(TextView(activity).apply { text = "مفيش نتائج — جرّب اسم تاني" })
                }
                for (track in tracks) {
                    results.addView(TextView(activity).apply {
                        text = "🎵 ${track.name}\n${track.artist}"
                        textSize = 14f
                        minHeight = dp(48)
                        setPadding(dp(8), dp(10), dp(8), dp(10))
                        Motion.ripple(this)
                        setOnClickListener {
                            sheet.dismiss()
                            onPicked(track)
                        }
                    })
                }
            }
        }
        goBtn.setOnClickListener { load() }
        sheet.show()
    }

    private fun fetch(query: String): List<Track> = try {
        val url = "https://itunes.apple.com/search?media=music&entity=song&limit=20&term=" +
            URLEncoder.encode(query, "UTF-8")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 9000
        conn.readTimeout = 9000
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val arr = JSONObject(text).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val preview = r.optString("previewUrl", "")
            if (preview.isBlank()) continue
            out.add(
                Track(
                    r.optString("trackName", "أغنية"),
                    r.optString("artistName", ""),
                    preview
                )
            )
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }
}
