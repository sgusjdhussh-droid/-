package com.wesal.chat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityCropBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * The professional crop screen.
 *
 * It is used in two places: the status (a picture that becomes a
 * status) and an outgoing chat picture. The cropped picture comes
 * back through [EXTRA_RESULT_PATH].
 */
class CropActivity : AppCompatActivity() {

    companion object {
        /** The colour the corners of a circular crop get. */
        const val STATUS_CANVAS = 0xFF0B0814.toInt()

        /** The picture to crop: a readable file:// or content:// URI. */
        const val EXTRA_URI = "crop_uri"

        /** The cropped picture (a JPEG file in the cache). */
        const val EXTRA_RESULT_PATH = "crop_result_path"

        /** "png" keeps the transparent corners of a circular crop. */
        const val EXTRA_PNG = "crop_png"

        /** The corners of a circle stay clear instead of dark. */
        const val EXTRA_TRANSPARENT = "crop_transparent"

        /** The shape that is chosen when the screen opens (0 = free). */
        const val EXTRA_ASPECT = "crop_aspect"

        /** The screen opens in the circle. */
        const val EXTRA_CIRCULAR = "crop_circular"
    }

    private lateinit var b: ActivityCropBinding

    /** The picture as it was loaded, so a turn can be undone. */
    private var source: Bitmap? = null
    private var rotation = 0
    private var circular = false

    /** A circle with clear corners (used for the profile picture). */
    private var keepTransparent = false

    /** The shape the screen opens with. */
    private var startAspect: Float = 0f

    private data class Shape(val label: String, val ratio: Float, val circle: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCropBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)

        val uriStr = intent.getStringExtra(EXTRA_URI).orEmpty()
        if (uriStr.isBlank()) {
            finish()
            return
        }
        circular = intent.getBooleanExtra(EXTRA_CIRCULAR, false) ||
            intent.getBooleanExtra(EXTRA_PNG, false)
        keepTransparent = intent.getBooleanExtra(EXTRA_TRANSPARENT, false)
        startAspect = intent.getFloatExtra(EXTRA_ASPECT, 0f)

        b.cropProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decode(Uri.parse(uriStr)) }
            b.cropProgress.visibility = View.GONE
            if (bmp == null) {
                Toast.makeText(this@CropActivity, "تعذر قراءة الصورة", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            source = bmp
            b.cropView.bitmap = bmp
            b.cropView.circular = circular
            b.cropView.aspectRatio = if (circular) 1f else startAspect
        }

        buildShapes()

        b.btnCropBack.setOnClickListener { finish() }
        b.btnCropSave.setOnClickListener { save() }
        b.btnCropRotateLeft.setOnClickListener { rotate(-90f) }
        b.btnCropRotateRight.setOnClickListener { rotate(90f) }
        b.btnCropReset.setOnClickListener { reset() }
    }

    private fun buildShapes() {
        val shapes = listOf(
            Shape("حر", 0f, false),
            Shape("مربع ⬛", 1f, false),
            Shape("بورتريه", 4f / 5f, false),
            Shape("ستوري", 9f / 16f, false),
            Shape("عريض", 16f / 9f, false),
            Shape("دائرة ⚪", 1f, true)
        )
        b.ratioRow.removeAllViews()
        for (shape in shapes) {
            val btn = Button(this).apply {
                text = shape.label
                textSize = 12.5f
                minHeight = (48 * resources.displayMetrics.density).toInt()
                isAllCaps = false
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundResource(R.drawable.bg_card)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * resources.displayMetrics.density).toInt() }
                setOnClickListener {
                    circular = shape.circle
                    b.cropView.circular = shape.circle
                    b.cropView.aspectRatio = shape.ratio
                    b.tvCropHint.text = if (shape.circle) {
                        "⚪ القص هيدور في دائرة — الزوايا هتبقى شفافة"
                    } else {
                        "🤏 قرّب بإصبعين • ✋ اسحب الصورة • ✥ اسحب الإطار"
                    }
                }
            }
            b.ratioRow.addView(btn)
        }
    }

    private fun decode(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (_: Throwable) {
        null
    }

    private fun rotate(degrees: Float) {
        val bmp = source ?: return
        rotation += degrees.toInt()
        val matrix = Matrix().apply { postRotate(degrees) }
        val turned = try {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        } catch (_: Throwable) {
            return
        }
        source = turned
        b.cropView.bitmap = turned
        b.cropView.resetView()
    }

    private fun reset() {
        val bmp = source ?: return
        b.cropView.bitmap = bmp
        b.cropView.resetView()
    }

    private fun save() {
        // A circle keeps the corners in the colour of the app, so the
        // file stays small enough to travel with the status.
        val outside = if (circular && !keepTransparent) STATUS_CANVAS else null
        val out = b.cropView.exportBitmap(outside)
        if (out == null) {
            Toast.makeText(this, "تعذر قص الصورة", Toast.LENGTH_SHORT).show()
            return
        }
        b.btnCropSave.isEnabled = false
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    val name = "wesal_crop_${System.currentTimeMillis()}"
                    val transparent = circular && keepTransparent
                    val f = if (transparent) {
                        File(cacheDir, "$name.png")
                    } else {
                        File(cacheDir, "$name.jpg")
                    }
                    FileOutputStream(f).use { stream ->
                        if (transparent) {
                            out.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        } else {
                            out.compress(Bitmap.CompressFormat.JPEG, 92, stream)
                        }
                    }
                    f
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                b.btnCropSave.isEnabled = true
                Toast.makeText(this@CropActivity, "تعذر حفظ الصورة", Toast.LENGTH_SHORT).show()
                return@launch
            }
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_PATH, file.absolutePath))
            finish()
        }
    }
}
