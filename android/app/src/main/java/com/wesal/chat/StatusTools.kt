package com.wesal.chat

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The five ways to make a status: text, song, collage, voice and an AI
 * picture. They live here so the home screen and the new "add status"
 * screen behave exactly the same.
 */
object StatusTools {

    /** Text status: write it and post it. */
    fun textStatus(activity: AppCompatActivity, store: LocalStore) {
        val input = EditText(activity).apply {
            hint = "اكتب حالتك... ✍️"
            minLines = 2
            maxLines = 5
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(input)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("حالة نصية ✍️")
            .setView(container)
            .setPositiveButton("التالي") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(activity, "اكتب حاجة الأول", Toast.LENGTH_SHORT).show()
                } else {
                    publish(activity, store, StatusContent(kind = "text", text = text))
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Music status: pick a song from Wesal's own search and post it. */
    fun musicStatus(activity: AppCompatActivity, store: LocalStore) {
        var chosen: MusicTrack? = null
        val captionInput = EditText(activity).apply {
            hint = "اكتب حاجة مع الأغنية (اختياري) 🎧"
            setSingleLine(false)
            maxLines = 2
        }
        val pickedLabel = TextView(activity).apply {
            text = "لسه مخترتش أغنية"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setPadding(0, dp(activity, 8), 0, 0)
        }
        val appSearchBtn = MaterialButton(activity).apply {
            text = "🎧 اختار أغنية من البحث"
            setOnClickListener {
                StatusMusicPicker.show(activity) { track ->
                    chosen = track
                    captionInput.setText("🎵 ${track.title} — ${track.artist}")
                    pickedLabel.text = "✅ ${track.title} — ${track.artist}"
                }
            }
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(appSearchBtn)
            addView(pickedLabel)
            addView(captionInput)
        }
        Motion.pressAll(container)
        MaterialAlertDialogBuilder(activity)
            .setTitle("حالة موسيقية 🎵")
            .setView(container)
            .setPositiveButton("التالي") { _, _ ->
                val track = chosen
                if (track == null || track.previewUrl.isBlank()) {
                    Toast.makeText(activity, "اختار أغنية من البحث الأول 🎧", Toast.LENGTH_SHORT).show()
                } else {
                    publish(
                        activity, store,
                        StatusContent(
                            kind = "music",
                            text = captionInput.text?.toString()?.trim().orEmpty(),
                            musicUrl = track.previewUrl,
                            music = track
                        )
                    )
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** A funny GIF status: pick the GIF, add a caption, post it. */
    fun gifStatus(activity: AppCompatActivity, store: LocalStore, bytes: ByteArray) {
        val input = EditText(activity).apply {
            hint = "اكتب كلام على الـ GIF (اختياري) ✍️"
            setSingleLine(false)
            maxLines = 2
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(input)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("🎞️ كلام على الـ GIF؟")
            .setView(container)
            .setPositiveButton("نشر") { _, _ ->
                publish(
                    activity, store,
                    StatusContent(
                        kind = "photo",
                        text = input.text?.toString()?.trim().orEmpty(),
                        mediaBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                        mediaMime = "image/gif"
                    )
                )
            }
            .setNegativeButton("من غير كلام") { _, _ ->
                publish(
                    activity, store,
                    StatusContent(
                        kind = "photo",
                        mediaBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                        mediaMime = "image/gif"
                    )
                )
            }
            .show()
    }

    /**
     * Voice status: the dedicated recording screen asks for the
     * microphone permission itself, records the clip and publishes it.
     */
    fun voiceStatus(activity: AppCompatActivity, store: LocalStore) {
        try {
            activity.startActivity(android.content.Intent(activity, VoiceStatusActivity::class.java))
        } catch (_: Throwable) {
            Toast.makeText(activity, "تعذر فتح شاشة التسجيل", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * An AI picture: describe it, the app paints it, and it opens in the
     * status editor so a song and a caption can be added.
     */
    fun aiImage(activity: AppCompatActivity, store: LocalStore, onReady: (File) -> Unit) {
        val input = EditText(activity).apply {
            hint = "اوصف الصورة اللي عايزها... 🎨"
            minLines = 2
            maxLines = 4
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(input)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("✨ صورة بالذكاء الاصطناعي")
            .setView(container)
            .setPositiveButton("ارسم") { _, _ ->
                val prompt = input.text?.toString()?.trim().orEmpty()
                if (prompt.isBlank()) {
                    Toast.makeText(activity, "اوصف الصورة الأول 🎨", Toast.LENGTH_SHORT).show()
                } else {
                    paint(activity, store, prompt, onReady)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun paint(activity: AppCompatActivity, store: LocalStore, prompt: String, onReady: (File) -> Unit) {
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("🎨 جاري الرسم…")
            .setMessage("الصورة بتتقسم على CrowdRun، ممكن تاخد دقيقة.\n${prompt.take(80)}")
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.show()
        activity.lifecycleScope.launch {
            val bytes = AiHelper.generateImage(store, prompt) { pct ->
                activity.runOnUiThread {
                    dialog.setMessage("🎨 بيرسم صورتك… $pct%\n${prompt.take(80)}")
                }
            }
            dialog.dismiss()
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(activity, "خدمة الرسم مشغولة — جرّب تاني 🖌️", Toast.LENGTH_LONG).show()
                return@launch
            }
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(activity.cacheDir, "wesal_ai_${System.currentTimeMillis()}.jpg")
                    f.writeBytes(bytes)
                    f
                }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(activity, "تعذر حفظ الصورة", Toast.LENGTH_SHORT).show()
            } else {
                onReady(file)
            }
        }
    }

    /** The shared publish path: audience → lifetime → encrypted upload. */
    fun publish(activity: AppCompatActivity, store: LocalStore, content: StatusContent) {
        StatusPublisher.askAudience(activity, store, content) { c ->
            StatusPublisher.askDuration(activity, c) { cc, hours ->
                StatusPublisher.publish(activity, store, cc, hours)
            }
        }
    }

    private fun dp(activity: AppCompatActivity, v: Int): Int =
        (v * activity.resources.displayMetrics.density).toInt()
}
