package com.wesal.chat

import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityProfilePhotoBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * WhatsApp-style full-screen profile photo viewer — but stricter:
 *  - FLAG_SECURE: screenshots / screen recording are blocked by Android
 *    itself on this screen (and the app switcher shows a blank preview).
 *  - No save / share actions at all.
 *  - A faint watermark with the *viewer's* name is burned over the photo,
 *    so even a photo taken with a second phone is traceable.
 */
class ProfilePhotoActivity : AppCompatActivity() {

    private lateinit var b: ActivityProfilePhotoBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        // Block capture BEFORE any content is laid out.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityProfilePhotoBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)

        ViewCompat.setOnApplyWindowInsetsListener(b.profileTopOverlay) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top + dp(10), v.paddingRight, dp(10))
            insets
        }

        val path = intent.getStringExtra(EXTRA_PATH)
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val sub = intent.getStringExtra(EXTRA_SUB).orEmpty()
        val mine = intent.getBooleanExtra(EXTRA_MINE, false)

        b.tvProfileViewerName.text = name.ifBlank { "الصورة الشخصية" }
        b.tvProfileViewerSub.text = sub
        b.tvProfileSecureHint.text = if (mine) {
            "🔒 دي صورتك — الشاشة دي محمية: ممنوع لقطة الشاشة أو التسجيل هنا"
        } else {
            "🔒 صورة شخصية محمية — ممنوع لقطة الشاشة أو الحفظ أو المشاركة"
        }

        // Traceable watermark: who is looking at this photo, and when.
        val store = LocalStore(this)
        val viewer = store.getDisplayName().ifBlank { "مستخدم وصال" }
        val day = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date())
        b.tvWatermark.text = "وصال • $viewer • $day"

        val f = path?.let { File(it) }
        if (f == null || !f.exists()) {
            finish()
            return
        }
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.absolutePath) }
            if (bmp != null) {
                b.zoomProfilePhoto.setImageBitmap(bmp)
                Motion.heroIn(b.zoomProfilePhoto)
                b.zoomProfilePhoto.post { b.zoomProfilePhoto.fitToScreen() }
            } else {
                Toast.makeText(this@ProfilePhotoActivity, "تعذر فتح الصورة", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

        b.zoomProfilePhoto.onSingleTap = {
            val show = b.profileTopOverlay.visibility != View.VISIBLE
            b.profileTopOverlay.visibility = if (show) View.VISIBLE else View.GONE
            b.tvProfileSecureHint.visibility = if (show) View.VISIBLE else View.GONE
        }
        b.btnProfileBack.setOnClickListener { finish() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PATH = "extra_profile_photo_path"
        const val EXTRA_NAME = "extra_profile_photo_name"
        const val EXTRA_SUB = "extra_profile_photo_sub"
        const val EXTRA_MINE = "extra_profile_photo_mine"
    }
}
