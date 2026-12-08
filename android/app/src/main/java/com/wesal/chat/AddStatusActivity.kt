package com.wesal.chat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.wesal.chat.databinding.ActivityAddStatusBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The "add status" screen.
 *
 * The tools sit in one row at the top (text / song / collage / voice /
 * AI picture) and the phone's newest photos are underneath, so a photo
 * becomes a status in one tap.
 */
class AddStatusActivity : AppCompatActivity() {

    private lateinit var b: ActivityAddStatusBinding
    private lateinit var store: LocalStore
    private lateinit var adapter: MediaGridAdapter
    private var videos: Boolean = false

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            openEditor(Uri.fromFile(File(path)))
        }
    }

    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) openEditor(uri) }

    /** The system picker for videos (works without any permission). */
    private val videoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) openVideo(uri) }

    private val multiPicker = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris -> if (uris.isNotEmpty()) buildCollage(uris) }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadGallery() else showPermissionBox()
    }

    /** Videos have their own permission from Android 13 on. */
    private val videoPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadGallery() else showPermissionBox(video = true)
    }

    /** The "pick from the system" fallback follows the section. */
    private var pickInsteadIsVideo: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAddStatusBinding.inflate(layoutInflater)
        // The dark canvas reaches every edge of the screen, and the
        // content (the tool row and the photo grid) stays inside the
        // safe area.
        MediaInsets.edgeToEdge(this, canvas = 0xFF0B0814.toInt())
        setContentView(b.root)
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)

        adapter = MediaGridAdapter(
            activity = this,
            onCamera = {
                cameraLauncher.launch(Intent(this, CameraActivity::class.java))
            },
            onPick = { item ->
                if (item.isVideo) openVideo(MediaGallery.uriFor(this, item))
                else openEditor(MediaGallery.uriFor(this, item))
            }
        )
        b.rvAddMedia.layoutManager = GridLayoutManager(this, 3)
        b.rvAddMedia.adapter = adapter

        buildToolRow()
        b.btnAddClose.setOnClickListener { finish() }
        b.tvAddSection.setOnClickListener { showSectionMenu(it) }
        b.btnGrantPhotos.setOnClickListener {
            // The button asks for whatever the current section needs.
            if (pickInsteadIsVideo) {
                videoPermissionLauncher.launch(MediaGallery.requiredVideoPermission())
            } else {
                permissionLauncher.launch(MediaGallery.requiredPermission())
            }
        }
        b.btnPickInstead.setOnClickListener {
            if (pickInsteadIsVideo) {
                videoPicker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.VideoOnly
                    )
                )
            } else {
                photoPicker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            }
        }

        if (MediaGallery.hasPermission(this)) loadGallery() else showPermissionBox()
    }

    // ---------------- tools ----------------

    private data class Tool(val label: String, val icon: Int, val action: () -> Unit)

    private fun buildToolRow() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val tools = listOf(
            Tool("نص", R.drawable.ic_draw_white) { StatusTools.textStatus(this, store) },
            Tool("أغنية", R.drawable.ic_music_note) { StatusTools.musicStatus(this, store) },
            Tool("كولاج", R.drawable.ic_grid_white) { pickCollage() },
            Tool("صوت", R.drawable.ic_mic_white) { StatusTools.voiceStatus(this, store) },
            Tool("صورة AI", R.drawable.ic_ai_white) {
                StatusTools.aiImage(this, store) { file -> openEditor(Uri.fromFile(file)) }
            },
            Tool("GIF", R.drawable.ic_gif_white) {
                GifPicker.show(this) { bytes -> StatusTools.gifStatus(this, store, bytes) }
            }
        )
        b.toolRow.removeAllViews()
        for (tool in tools) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setPadding(dp(6), dp(6), dp(6), dp(6))
                Motion.pressable(this)
                setOnClickListener { tool.action() }
            }
            val circle = ImageView(this).apply {
                setImageResource(tool.icon)
                setColorFilter(0xFFFFFFFF.toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(0xFF241B3D.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
                setPadding(dp(13), dp(13), dp(13), dp(13))
            }
            cell.addView(circle)
            cell.addView(TextView(this).apply {
                text = tool.label
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(0xFFD9D2F2.toInt())
                setPadding(0, dp(5), 0, 0)
            })
            b.toolRow.addView(cell)
        }
    }

    private fun showSectionMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "🖼️ الأحدث")
        popup.menu.add(0, 2, 1, "🎬 الفيديوهات")
        popup.setOnMenuItemClickListener { item ->
            videos = item.itemId == 2
            b.tvAddSection.text = if (videos) "الفيديوهات" else "الأحدث"
            if (videos) {
                if (MediaGallery.hasVideoPermission(this)) loadGallery()
                else videoPermissionLauncher.launch(MediaGallery.requiredVideoPermission())
            } else {
                if (MediaGallery.hasPermission(this)) loadGallery() else showPermissionBox()
            }
            true
        }
        popup.show()
    }

    // ---------------- gallery ----------------

    private fun loadGallery() {
        b.permBox.visibility = View.GONE
        b.addProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                if (videos) MediaGallery.recentVideos(this@AddStatusActivity)
                else MediaGallery.recentPhotos(this@AddStatusActivity)
            }
            b.addProgress.visibility = View.GONE
            if (list.isEmpty()) {
                pickInsteadIsVideo = videos
                b.permBox.visibility = View.VISIBLE
                b.tvPermText.text = if (videos) {
                    "مفيش فيديوهات محفوظة على الجهاز — استخدم منتقي النظام."
                } else {
                    "مفيش صور محفوظة على الجهاز — استخدم منتقي الصور."
                }
                b.btnGrantPhotos.visibility = View.GONE
                b.btnPickInstead.visibility = View.VISIBLE
            } else {
                b.permBox.visibility = View.GONE
                adapter.submit(list, cameraTile = true)
            }
        }
    }

    private fun showPermissionBox(video: Boolean = false) {
        pickInsteadIsVideo = video
        b.permBox.visibility = View.VISIBLE
        b.addProgress.visibility = View.GONE
        b.tvPermText.text = if (video) {
            "اسمح بالوصول للفيديوهات عشان تشوف فيديوهاتك الأخيرة — أو استخدم منتقي النظام."
        } else {
            "من فضلك اسمح بالوصول للمعرض عشان تشوف صورك الأخيرة — أو استخدم منتقي الصور."
        }
        b.btnGrantPhotos.visibility = View.VISIBLE
        b.btnPickInstead.visibility = View.VISIBLE
        adapter.submit(emptyList(), cameraTile = true)
    }

    // ---------------- opening the editor ----------------

    private fun openEditor(uri: Uri) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                MediaHelper.copyUriToCacheFile(this@AddStatusActivity, uri, "wesal_status_src")
            }
            if (file == null) {
                Toast.makeText(this@AddStatusActivity, "تعذر تجهيز الصورة", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(this@AddStatusActivity, StatusEditorActivity::class.java)
                        .putExtra(
                            StatusEditorActivity.EXTRA_MEDIA_URI,
                            Uri.fromFile(file).toString()
                        )
                )
            }
        }
    }

    private fun openVideo(uri: Uri) {
        Toast.makeText(this, "جاري تجهيز الفيديو... 🎬", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val picked = withContext(Dispatchers.IO) {
                MediaHelper.readUriBytes(this@AddStatusActivity, uri, MediaHelper.MAX_STATUS_VIDEO_BYTES)
            }
            val mime = picked?.second.orEmpty()
            if (picked == null || !mime.startsWith("video/")) {
                Toast.makeText(this@AddStatusActivity, "اختار فيديو قصير وخفيف (لحد ~2.5MB)", Toast.LENGTH_LONG).show()
            } else {
                // The video travels as a FILE: a video is bigger than an
                // intent may ever be, and as a file it can be trimmed.
                val file = withContext(Dispatchers.IO) {
                    try {
                        val f = File(cacheDir, "wesal_status_video_${System.currentTimeMillis()}.mp4")
                        f.writeBytes(picked.first)
                        f
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (file == null) {
                    Toast.makeText(this@AddStatusActivity, "تعذر تجهيز الفيديو", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                startActivity(
                    Intent(this@AddStatusActivity, StatusEditorActivity::class.java)
                        .putExtra(StatusEditorActivity.EXTRA_MEDIA_KIND, "video")
                        .putExtra(StatusEditorActivity.EXTRA_MEDIA_FILE, file.absolutePath)
                        .putExtra(StatusEditorActivity.EXTRA_MEDIA_MIME, mime)
                )
            }
        }
    }

    /** The collage tool: 2..4 photos become one picture. */
    private fun pickCollage() {
        try {
            multiPicker.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر فتح منتقي الصور", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildCollage(uris: List<Uri>) {
        Toast.makeText(this, "جاري تجهيز الكولاج... 🎨", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                MediaHelper.buildCollageFile(this@AddStatusActivity, uris, "wesal_status_collage")
            }
            if (file == null) {
                Toast.makeText(this@AddStatusActivity, "اختار صورتين على الأقل", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(this@AddStatusActivity, StatusEditorActivity::class.java)
                        .putExtra(
                            StatusEditorActivity.EXTRA_MEDIA_URI,
                            Uri.fromFile(file).toString()
                        )
                )
            }
        }
    }
}
