package com.wesal.chat

import android.graphics.BitmapFactory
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
        setContentView(b.root)
        Motion.pressAll(b.root)

        ViewCompat.setOnApplyWindowInsetsListener(b.topOverlay) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top + dp(10), v.paddingRight, dp(10))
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
                BitmapFactory.decodeFile(f.absolutePath)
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_IMAGE_PATH = "extra_image_path"
        const val EXTRA_META = "extra_meta"
    }
}
