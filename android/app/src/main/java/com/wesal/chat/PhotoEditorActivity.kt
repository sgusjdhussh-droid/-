package com.wesal.chat

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.wesal.chat.databinding.ActivityPhotoEditorBinding
import java.io.File
import java.io.FileOutputStream

/**
 * Standalone full-screen photo editor (draw + text). Two entry points:
 * (a) before sending a gallery image in chat — returns a JPEG file via
 * [EXTRA_RESULT_PATH]; (b) standalone from the home screen — saves the
 * edited copy into Pictures/Wesal in the device gallery.
 */
class PhotoEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "editor_uri"
        const val EXTRA_STANDALONE = "editor_standalone"
        const val EXTRA_RESULT_PATH = "editor_result_path"
    }

    private lateinit var b: ActivityPhotoEditorBinding
    private var standalone = false

    private val palette = listOf(
        Color.WHITE, Color.BLACK, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(),
        0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(),
        0xFF8E24AA.toInt(), 0xFFEC407A.toInt()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPhotoEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        standalone = intent.getBooleanExtra(EXTRA_STANDALONE, false)

        val uriStr = intent.getStringExtra(EXTRA_URI).orEmpty()
        if (uriStr.isBlank()) {
            finish()
            return
        }
        val bmp = decodeDownsampled(Uri.parse(uriStr))
        if (bmp == null) {
            Toast.makeText(this, "تعذر قراءة الصورة", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        b.canvas.setBitmap(bmp)

        buildColorRow()
        // The editor opens in the move mode: the picture can be dragged
        // and pinched right away, like every photo app.
        selectMode(EditorCanvasView.Mode.MOVE)

        b.btnCancel.setOnClickListener { finish() }
        b.btnSave.setOnClickListener { save() }
        b.btnModeMove.setOnClickListener { selectMode(EditorCanvasView.Mode.MOVE) }
        b.btnModeDraw.setOnClickListener { selectMode(EditorCanvasView.Mode.DRAW) }
        b.btnModeText.setOnClickListener { selectMode(EditorCanvasView.Mode.TEXT) }
        b.btnUndo.setOnClickListener { b.canvas.undo() }
        b.btnClear.setOnClickListener { b.canvas.clearAll() }
        b.btnSizeS.setOnClickListener { b.canvas.brushSizeFrac = 0.006f; markSizes(b.btnSizeS) }
        b.btnSizeM.setOnClickListener { b.canvas.brushSizeFrac = 0.011f; markSizes(b.btnSizeM) }
        b.btnSizeL.setOnClickListener { b.canvas.brushSizeFrac = 0.022f; markSizes(b.btnSizeL) }
        b.btnPlaceText.setOnClickListener {
            val t = b.etEditorText.text?.toString()?.trim().orEmpty()
            if (t.isBlank()) {
                Toast.makeText(this, "اكتب النص الأول", Toast.LENGTH_SHORT).show()
            } else {
                b.canvas.pendingText = t
                Toast.makeText(this, "دوس على الصورة في المكان اللي عايز النص فيه", Toast.LENGTH_SHORT).show()
            }
        }
        b.canvas.onTextPlaced = {
            b.etEditorText.setText("")
            Toast.makeText(this, "اتحط ✓ — اسحبه لو عايز تحركه", Toast.LENGTH_SHORT).show()
        }
    }

    private fun markSizes(active: View) {
        listOf(b.btnSizeS, b.btnSizeM, b.btnSizeL).forEach {
            it.alpha = if (it == active) 1f else 0.45f
        }
    }

    private fun buildColorRow() {
        palette.forEach { color ->
            val dot = android.widget.TextView(this).apply {
                text = "⬤"
                textSize = 26f
                minWidth = (48 * resources.displayMetrics.density).toInt()
                minHeight = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER
                setTextColor(color)
                setPadding(14, 4, 14, 4)
                Motion.pressable(this)
                setOnClickListener {
                    b.canvas.brushColor = color
                    b.canvas.textColor = color
                    Toast.makeText(this@PhotoEditorActivity, "اتغيّر اللون", Toast.LENGTH_SHORT).show()
                }
            }
            b.colorsRow.addView(dot)
        }
    }

    private fun selectMode(mode: EditorCanvasView.Mode) {
        b.canvas.mode = mode
        val draw = mode == EditorCanvasView.Mode.DRAW
        val text = mode == EditorCanvasView.Mode.TEXT
        b.btnModeMove.alpha = if (mode == EditorCanvasView.Mode.MOVE) 1f else 0.55f
        b.btnModeDraw.alpha = if (draw) 1f else 0.55f
        b.btnModeText.alpha = if (text) 1f else 0.55f
        b.sizesRow.visibility = if (draw) View.VISIBLE else View.GONE
        b.textRow.visibility = if (text) View.VISIBLE else View.GONE
        b.colorsRow.visibility = if (mode == EditorCanvasView.Mode.MOVE) View.GONE else View.VISIBLE
        b.tvEditorHint.text = when (mode) {
            EditorCanvasView.Mode.MOVE -> "🖐️ اسحب الصورة • 🤏 قرّب بإصبعين"
            EditorCanvasView.Mode.DRAW -> "✏️ ارسم على الصورة"
            EditorCanvasView.Mode.TEXT -> "✍️ دوس على الصورة عشان تكتب عليها"
        }
    }

    private fun decodeDownsampled(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (_: Throwable) {
        null
    }

    private fun save() {
        val out = b.canvas.exportBitmap()
        if (out == null) {
            finish()
            return
        }
        try {
            if (standalone) {
                saveToGallery(out)
                Toast.makeText(this, "💾 اتحفظت النسخة المعدّلة في المعرض (Pictures/Wesal)", Toast.LENGTH_LONG).show()
                finish()
            } else {
                val f = File(cacheDir, "wesal_edit_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_PATH, f.absolutePath))
                finish()
            }
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر حفظ الصورة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveToGallery(bmp: Bitmap) {
        val name = "wesal_edit_${System.currentTimeMillis()}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Wesal")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("insert failed")
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_PICTURES
            )
            val folder = File(dir, "Wesal").apply { mkdirs() }
            FileOutputStream(File(folder, name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
    }
}
