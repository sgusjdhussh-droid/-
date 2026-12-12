package app.ishara

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.InputStream

/**
 * Swipe through pictures without touching the phone: paste the links of the pictures, then
 * open palm / fist on the left or right side of the camera to go back and forward.
 * The list is kept in memory only and nothing is uploaded.
 */
class PhotoStripActivity : Activity() {
    private var links = mutableListOf<String>()
    private var index = 0
    private lateinit var picture: ImageView
    private lateinit var caption: TextView
    private lateinit var bar: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(android.graphics.Color.rgb(247, 246, 253))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(TextView(this).apply {
            text = "صور بالحركة"; textSize = 20f; gravity = Gravity.CENTER
        })
        picture = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(picture, LinearLayout.LayoutParams(-1, 0, 1f))
        caption = TextView(this).apply { textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)) }
        root.addView(caption)
        bar = TextView(this).apply { textSize = 12f; gravity = Gravity.CENTER }
        root.addView(bar)
        root.addView(Button(this).apply {
            text = "اختار صور من الموبايل"
            setOnClickListener { pick() }
        }, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(Button(this).apply {
            text = "التعليمات"
            setOnClickListener {
                Toast.makeText(this@PhotoStripActivity,
                    "افتح إيدك أو اعمل قبضة على يمين الكادر = الصورة اللي بعدها، وعلى شماله = اللي قبلها. شغّل الكاميرا من إشارة الأول.",
                    Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(-1, dp(44)))
        setContentView(root)
        MediaTrackingService.strip = this
        MediaTrackingService.current?.setStrip(true)
        render()
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try { startActivityForResult(intent, 41) } catch (_: RuntimeException) {
            Toast.makeText(this, "مش لاقي تطبيق صور.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Old activity result API kept for wide device support")
    override fun onActivityResult(requestCode: Int, result: Int, data: Intent?) {
        super.onActivityResult(requestCode, result, data)
        if (requestCode != 41 || result != RESULT_OK || data == null) return
        val picked = mutableListOf<String>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i)?.let { picked.add(it.uri.toString()) }
        }
        if (picked.isEmpty()) data.data?.let { picked.add(it.toString()) }
        if (picked.isEmpty()) return
        links = picked.toMutableList()
        index = 0
        render()
    }

    internal fun step(forward: Boolean) {
        if (links.isEmpty()) { Toast.makeText(this, "اختار صور الأول.", Toast.LENGTH_SHORT).show(); return }
        index = (index + if (forward) 1 else -1).coerceIn(0, links.size - 1)
        render()
    }

    private fun render() {
        bar.text = if (links.isEmpty()) "مفيش صور" else "${index + 1} / ${links.size}"
        if (links.isEmpty()) { picture.setImageDrawable(null); caption.text = ""; return }
        caption.text = links.getOrNull(index)
        val bitmap = load(links[index])
        if (bitmap != null) picture.setImageBitmap(bitmap)
        else {
            picture.setImageDrawable(null)
            caption.text = "مش قادر أفتح الصورة دي."
        }
    }

    private fun load(link: String): Bitmap? = try {
        val stream: InputStream? = if (link.startsWith("content:") || link.startsWith("file:"))
            contentResolver.openInputStream(Uri.parse(link))
        else null
        stream?.use { BitmapFactory.decodeStream(it) }
    } catch (_: RuntimeException) {
        null
    }

    override fun onDestroy() {
        if (MediaTrackingService.strip === this) MediaTrackingService.strip = null
        MediaTrackingService.current?.setStrip(false)
        super.onDestroy()
    }

    companion object {
        /** Used by the service when a hand gesture asks for the next/previous picture. */
        fun open(activity: Activity) {
            activity.startActivity(Intent(activity, PhotoStripActivity::class.java))
        }

        fun galleryIntent(): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
    }
}
