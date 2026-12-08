package com.wesal.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.wesal.chat.databinding.ActivityVoiceStatusBinding

/**
 * The voice-status screen: record a short clip and publish it as a
 * status.
 *
 * The microphone permission is asked here — the first time the screen
 * is opened — and the clip travels inside the encrypted status payload
 * like every other status.
 */
class VoiceStatusActivity : AppCompatActivity() {

    private lateinit var b: ActivityVoiceStatusBinding
    private lateinit var store: LocalStore

    private var recorder: MediaHelper.VoiceRecorder? = null
    private var ticker: android.os.Handler? = null
    private var recording = false

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            b.voicePermissionBox.visibility = View.GONE
            b.voiceRecord.isEnabled = true
            toast("🎤 جاهز — اضغط «ابدأ التسجيل»")
        } else {
            b.voicePermissionBox.visibility = View.VISIBLE
            b.voiceRecord.isEnabled = false
            toast("محتاج إذن الميكروفون عشان أسجّل 🎤")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityVoiceStatusBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)

        b.btnVoiceClose.setOnClickListener { finish() }
        b.btnVoiceGrant.setOnClickListener { askMic() }
        b.voiceRecord.setOnClickListener { toggleRecording() }

        if (hasMic()) {
            b.voicePermissionBox.visibility = View.GONE
            b.voiceRecord.isEnabled = true
        } else {
            b.voicePermissionBox.visibility = View.VISIBLE
            b.voiceRecord.isEnabled = false
            askMic()
        }
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun askMic() {
        micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    // ---------------- recording ----------------

    private fun toggleRecording() {
        val current = recorder
        if (current == null) {
            val r = MediaHelper.VoiceRecorder(this)
            if (!r.start()) {
                toast("تعذر تشغيل الميكروفون")
                return
            }
            recorder = r
            recording = true
            b.voiceRecord.text = "⏹️ أوقف وابعت"
            b.voiceTimer.text = "0:00"
            startTicker(r)
        } else {
            finishRecording()
        }
    }

    private fun startTicker(r: MediaHelper.VoiceRecorder) {
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        ticker = h
        val runnable = object : Runnable {
            override fun run() {
                if (!recording) return
                val seconds = r.elapsedSeconds()
                b.voiceTimer.text = "0:%02d".format(seconds)
                if (seconds >= AppConfig.MAX_VOICE_SECONDS) {
                    finishRecording()
                } else {
                    h.postDelayed(this, 250L)
                }
            }
        }
        h.post(runnable)
    }

    private fun stopTicker() {
        ticker?.removeCallbacksAndMessages(null)
        ticker = null
    }

    private fun finishRecording() {
        val r = recorder ?: return
        recorder = null
        recording = false
        stopTicker()
        val clip = r.stopAndRead()
        b.voiceRecord.text = "🎙️ ابدأ التسجيل"
        b.voiceTimer.text = "0:00"
        if (clip == null || clip.first.isEmpty()) {
            toast("مفيش تسجيل اتسجل")
            return
        }
        val bytes = clip.first
        val seconds = clip.second.coerceAtLeast(1)
        val content = StatusContent(
            kind = "voice",
            mediaBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            mediaMime = "audio/mp4",
            durationSec = seconds
        )
        StatusPublisher.askAudience(this, store, content) { c ->
            StatusPublisher.askDuration(this, c) { cc, hours ->
                StatusPublisher.publish(this, store, cc, hours) { ok ->
                    if (ok) finish()
                }
            }
        }
    }

    override fun onStop() {
        // Leaving the screen must not keep the microphone open.
        if (recording) {
            recorder?.cancel()
            recorder = null
            recording = false
            stopTicker()
            b.voiceRecord.text = "🎙️ ابدأ التسجيل"
            b.voiceTimer.text = "0:00"
        }
        super.onStop()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
