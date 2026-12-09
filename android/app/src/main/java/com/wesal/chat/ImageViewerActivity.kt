package com.wesal.chat

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityImageViewerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ImageViewerActivity : AppCompatActivity() {

    private lateinit var b: ActivityImageViewerBinding
    private var imageFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityImageViewerBinding.inflate(layoutInflater)
        // The picture stays edge to edge; only the bar on top of it
        // moves away from the clock and the notch.
        MediaInsets.edgeToEdge(this, canvas = Color.BLACK)
        setContentView(b.root)
        Motion.pressAll(b.root)

        // The padding of the bar is remembered once, so the insets
        // that arrive again later do not pile up on top of it.
        val barPadStart = b.topOverlay.paddingLeft
        val barPadEnd = b.topOverlay.paddingRight
        val barPadTop = b.topOverlay.paddingTop
        val barPadBottom = b.topOverlay.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(b.topOverlay) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val top = MediaInsets.topOffset(bars.top, cutout.top)
            // In landscape the notch sits on a side: the bar steps
            // aside from it as well.
            val side = MediaInsets.sideOffset(cutout.left, cutout.right)
            v.setPadding(
                barPadStart + side,
                barPadTop + top,
                barPadEnd + side,
                barPadBottom
            )
            insets
        }

        val path = intent.getStringExtra(EXTRA_IMAGE_PATH)
        val caption = intent.getStringExtra(EXTRA_META).orEmpty()
        if (caption.isNotBlank()) b.tvImageMeta.text = caption

        val f = path?.let { File(it) }
        if (f == null || !f.exists()) {
            finish()
            return
        }
        imageFile = f

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    var sample = 1
                    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
                    BitmapFactory.decodeFile(
                        f.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                } catch (_: Exception) { null }
            }
            if (bmp != null) {
                b.zoomImageView.setImageBitmap(bmp)
                Motion.heroIn(b.zoomImageView)
                b.zoomImageView.post { b.zoomImageView.fitToScreen() }
            } else {
                Toast.makeText(this@ImageViewerActivity, "تعذر فتح الصورة", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

        b.zoomImageView.onSingleTap = {
            b.topOverlay.visibility =
                if (b.topOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        b.btnClose.setOnClickListener { finish() }
        b.btnSave.setOnClickListener { saveCurrentImage() }
        // A preview (the picture of a status before it is published) is
        // not something to put in the gallery.
        if (intent.getBooleanExtra(EXTRA_HIDE_SAVE, false)) {
            b.btnSave.visibility = View.GONE
        }
    }

    private fun saveCurrentImage() {
        val f = imageFile ?: return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val b64 = CryptoManager.encodeBase64(f.readBytes())
                    MediaHelper.saveImageToGallery(this@ImageViewerActivity, b64)
                } catch (_: Throwable) {
                    false
                }
            }
            val msg = if (ok) "تم حفظ الصورة في المعرض ✓" else "تعذر حفظ الصورة"
            Toast.makeText(this@ImageViewerActivity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_IMAGE_PATH = "extra_image_path"
        const val EXTRA_META = "extra_meta"
        /** Hides the "save to gallery" button (a preview is not a photo
         *  the user wants to keep). */
        const val EXTRA_HIDE_SAVE = "extra_hide_save"
    }
}
