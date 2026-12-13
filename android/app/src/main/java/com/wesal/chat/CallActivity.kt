package com.wesal.chat

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.wesal.chat.databinding.ActivityCallBinding

/**
 * The call screen (incoming / dialing / active in one surface).
 * M1: signalling + state machine only — buttons drive CallManager,
 * media arrives in M2 behind CallManager.engine.
 */
class CallActivity : AppCompatActivity(), CallManager.Listener {

    private lateinit var b: ActivityCallBinding
    private val handler = Handler(Looper.getMainLooper())
    private var timerTick: Runnable? = null
    private var muted = false
    private var speaker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Show over the lock screen and wake it — a call is a call.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        b = ActivityCallBinding.inflate(layoutInflater)
        // The call surface fills the whole screen; only the name at
        // the top and the buttons at the bottom move.
        MediaInsets.edgeToEdge(this, canvas = 0xFF171126.toInt())
        setContentView(b.root)
        applyControlInsets()
        Motion.pressAll(b.root)

        b.tvCallName.text = CallManager.peerName.ifBlank { "مكالمة" }
        b.tvCallAvatar.text = CallManager.peerName.trim().firstOrNull()?.toString() ?: "؟"
        UiKit.avatarGradient(b.tvCallAvatar, CallManager.roomHash)

        b.btnCallAccept.setOnClickListener { CallManager.accept() }
        b.btnCallDecline.setOnClickListener {
            when (CallManager.state) {
                CallManager.State.INCOMING -> CallManager.decline()
                CallManager.State.IDLE -> finish()
                else -> CallManager.endByUser()
            }
        }
        b.btnCallMute.setOnClickListener {
            muted = !muted
            b.btnCallMute.text = if (muted) "🔇" else "🎙️"
            b.btnCallMute.alpha = if (muted) 0.55f else 1f
            CallManager.setMuted(muted)
        }
        b.btnCallSpeaker.setOnClickListener {
            speaker = !speaker
            b.btnCallSpeaker.text = if (speaker) "🔊" else "🔈"
            b.btnCallSpeaker.alpha = if (speaker) 1f else 0.75f
            CallManager.setSpeaker(speaker)
        }

        CallManager.listener = this
        onCallState(CallManager.state, "")
    }

    /**
     * A call is a dark surface, not a picture: the colour reaches
     * every edge of the screen, and only the text at the top and the
     * buttons at the bottom step aside for the system bars.
     */
    private fun applyControlInsets() {
        val padTop = b.root.paddingTop
        val padBottom = b.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val top = MediaInsets.topOffset(bars.top, cutout.top)
            val bottom = MediaInsets.bottomOffset(bars.bottom, cutout.bottom)
            // The column starts below the clock and the buttons end
            // above the gesture bar.
            b.root.setPadding(
                b.root.paddingLeft,
                padTop + top,
                b.root.paddingRight,
                padBottom + bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(b.root)
    }

    override fun onDestroy() {
        if (CallManager.listener === this) CallManager.listener = null
        timerTick?.let { handler.removeCallbacks(it) }
        CallSoundHelper.stopAll()
        super.onDestroy()
    }

    override fun onCallState(state: CallManager.State, reason: String) {
        runOnUiThread {
            when (state) {
                CallManager.State.INCOMING -> {
                    CallSoundHelper.startIncoming(this)
                    b.tvCallKind.text = "مكالمة صوتية واردة"
                    b.tvCallStatus.text = "عايز يكلمك… اقبل أو ارفض"
                    b.btnCallAccept.visibility = View.VISIBLE
                    b.rowActiveControls.visibility = View.GONE
                    // The accept button breathes quietly (2 s cycle).
                    if (UiKit.animationsEnabled(this)) {
                        b.btnCallAccept.animate().scaleX(1.08f).scaleY(1.08f)
                            .setDuration(1000L)
                            .withEndAction {
                                b.btnCallAccept.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(1000L).start()
                            }.start()
                    }
                    startRingCountdown()
                }
                CallManager.State.DIALING -> {
                    b.tvCallKind.text = "مكالمة صوتية صادرة"
                    b.tvCallStatus.text = "بيجهّز الاتصال…"
                    b.btnCallAccept.visibility = View.GONE
                }
                CallManager.State.RINGING -> {
                    CallSoundHelper.startRingback()
                    b.tvCallKind.text = "مكالمة صوتية صادرة"
                    b.tvCallStatus.text = "بيرن…"
                    b.btnCallAccept.visibility = View.GONE
                    startRingCountdown()
                }
                CallManager.State.ACCEPTING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيجهّز الصوت…"
                    b.btnCallAccept.visibility = View.GONE
                }
                CallManager.State.CONNECTING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيتصل…"
                    b.btnCallAccept.visibility = View.GONE
                    stopRingCountdown()
                }
                CallManager.State.ACTIVE -> {
                    CallSoundHelper.stopAll()
                    b.tvCallKind.text = "مكالمة صوتية"
                    b.btnCallAccept.visibility = View.GONE
                    b.rowActiveControls.visibility = View.VISIBLE
                    // No fake bars: quality is measured from real
                    // PeerConnection stats, which arrive in M2.
                    b.tvCallQuality.text = "جودة الشبكة: قيد القياس…"
                    startActiveTimer()
                }
                CallManager.State.ENDING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيقفل…"
                }
                CallManager.State.IDLE -> {
                    CallSoundHelper.stopAll()
                    stopRingCountdown()
                    val label = when (reason.substringBefore("|")) {
                        "declined" -> "رفض المكالمة"
                        "busy" -> "مشغول دلوقتي"
                        "missed" -> "مفيش رد"
                        "failed" -> "فشل الاتصال"
                        "lost" -> "انقطع الاتصال"
                        "media_unavailable" -> "المكالمات الصوتية غير متاحة في هذا الإصدار"
                        else -> "انتهت المكالمة"
                    }
                    b.tvCallStatus.text = label
                    handler.postDelayed({ if (!isFinishing) finish() }, 900L)
                }
            }
        }
    }

    private fun startRingCountdown() {
        stopRingCountdown()
        val deadline = System.currentTimeMillis() + CallManager.RING_TIMEOUT_MS
        val tick = object : Runnable {
            override fun run() {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return
                if (CallManager.state == CallManager.State.RINGING ||
                    CallManager.state == CallManager.State.INCOMING
                ) {
                    val base = if (CallManager.state == CallManager.State.INCOMING) {
                        "عايز يكلمك"
                    } else {
                        "بيرن"
                    }
                    b.tvCallStatus.text = "$base… ${left / 1000}"
                    handler.postDelayed(this, 500L)
                }
            }
        }
        timerTick = tick
        handler.post(tick)
    }

    private fun startActiveTimer() {
        stopRingCountdown()
        val tick = object : Runnable {
            override fun run() {
                if (CallManager.state != CallManager.State.ACTIVE) return
                val since = CallManager.activeSinceMs
                if (since > 0) {
                    val sec = ((System.currentTimeMillis() - since) / 1000).toInt()
                    b.tvCallStatus.text = "%d:%02d".format(sec / 60, sec % 60)
                }
                // Live quality from engine stats (M2a-live feeds this;
                // until then it stays honestly at "measuring").
                val stats = CallManager.latestStats
                if (stats != null) {
                    val (bars, label, color) = when (stats.quality()) {
                        CallStats.Quality.GOOD -> Triple("▂▄▆", "كويسة", 0xFF8FE388.toInt())
                        CallStats.Quality.FAIR -> Triple("▂▄▁", "متوسطة", 0xFFF2C14E.toInt())
                        CallStats.Quality.POOR -> Triple("▂▁▁", "ضعيفة", 0xFFF2784B.toInt())
                        CallStats.Quality.MEASURING -> Triple("", "قيد القياس…", 0xFFBDB2D9.toInt())
                    }
                    b.tvCallQuality.text = if (bars.isEmpty()) {
                        "جودة الشبكة: $label"
                    } else {
                        "$bars جودة الشبكة: $label"
                    }
                    b.tvCallQuality.setTextColor(color)
                }
                handler.postDelayed(this, 1000L)
            }
        }
        timerTick = tick
        handler.post(tick)
    }

    private fun stopRingCountdown() {
        timerTick?.let { handler.removeCallbacks(it) }
        timerTick = null
    }
}
