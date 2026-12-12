package app.ishara

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent

/** Explicit session only: camera foreground service, notification stop, no accessibility. */
class MediaTrackingService : Service() {
    companion object {
        const val START = "app.ishara.demo.START"
        const val STOP = "app.ishara.demo.STOP"
        const val CHANNEL = "ishara_camera_session"
        private const val NOTICE = 73
        internal var current: MediaTrackingService? = null
            private set
        internal var ui: CameraDemoActivity? = null
        fun notificationsOn(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private var gate = MediaGate(Sensitivity.level(this))
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val vibrator by lazy { getSystemService(Vibrator::class.java) }
    private var camera: FrontCamera? = null
    private var registered = false
    private var lastCheck = 0L
    private var error: String? = null
    private var feedback: String? = null
    private var feedbackUntil = 0L
    var ready = false
        private set
    val armed get() = gate.enabled
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish("اتوقفت الجلسة لما الشاشة اتقفلت.")
    }
    private val timeout = Runnable { finish("الكاميرا ما استجابتش. جرّب تشغيلها تاني.") }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { finish(null); return START_NOT_STICKY }
            START -> if (current == null) startSession() // duplicate starts don't reset an active session
            else -> { stopSelf(startId); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }
    private fun unlocked() = power.isInteractive && !keyguard.isKeyguardLocked
    private fun startSession() {
        if (!unlocked() || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED || !notificationsOn(this)) {
            finish("لازم الشاشة تكون مفتوحة وأذونات الكاميرا والإشعارات مفعّلة."); return
        }
        try {
            val notice = notification()
            if (Build.VERSION.SDK_INT >= 30) startForeground(NOTICE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            else startForeground(NOTICE, notice)
            current = this
            gate.enable(false)
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenOff, filter)
            registered = true
            camera = FrontCamera(this, { hands, w, h, time ->
                main.post { frame(hands, w, h, time) }
            }, { message -> main.post { if (current === this) finish(message) } }, activeIntervalMs = 40L, idleIntervalMs = 90L, targetFps = 30)
            camera?.start()
            main.postDelayed(timeout, 12000)
            ui?.refresh()
        } catch (_: RuntimeException) {
            finish("أندرويد منع تشغيل الكاميرا. افتح إشارة وابدأ من جديد.")
        }
    }
    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "جلسة كاميرا إشارة", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, CameraDemoActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, MediaTrackingService::class.java).setAction(STOP), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("إشارة • الكاميرا شغالة")
            .setContentText("الأوامر لمشغّل الميديا النشط؛ أوقفها من زر الإيقاف.")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "إيقاف الكاميرا", stop).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }
    internal fun setSensitivity(level: Int) {
        Sensitivity.save(this, level)
        val wasArmed = gate.enabled
        gate = MediaGate(level)
        gate.enable(wasArmed && current === this && ready && unlocked())
        feedback = "حساسية الحركة: ${Sensitivity.label(level)}"
        feedbackUntil = SystemClock.elapsedRealtime() + 1600
        ui?.refresh()
    }
    internal fun setArmed(value: Boolean) {
        gate.enable(value && current === this && ready && unlocked())
        feedback = null; feedbackUntil = 0
        ui?.refresh()
    }
    private fun frame(hands: List<Hand>, w: Int, h: Int, at: Long) {
        if (current !== this) return
        val now = SystemClock.elapsedRealtime()
        if (!unlocked()) return finish("اتوقفت الجلسة لما الشاشة اتقفلت.")
        if (now - lastCheck >= 2500) {
            lastCheck = now
            if (!notificationsOn(this) || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return finish("الكاميرا أو الإشعارات مش مفعّلة.")
        }
        if (!ready) { ready = true; ui?.refresh() }
        main.removeCallbacks(timeout); main.postDelayed(timeout, 6000)
        val command = gate.read(hands, w, h, at, now)
        if (command == MediaCommand.STOP) return finish("اتوقفت الجلسة بالكفّين.")
        if (command != null) execute(command, now)
        ui?.render(hands, w, h, if (now < feedbackUntil) feedback else null)
    }
    private fun execute(command: MediaCommand, now: Long) {
        if (current !== this || !gate.enabled || !unlocked()) return
        try {
            when (command) {
                MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> {
                    if (audio.isVolumeFixed) { feedback = "الجهاز بيستخدم مستوى صوت ثابت" }
                    else {
                        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (command == MediaCommand.VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        feedback = "صوت الميديا: ${level * 100 / max}%"
                    }
                }
                MediaCommand.PLAY -> { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); feedback = "أُرسل أمر التشغيل" }
                MediaCommand.PAUSE -> { mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); feedback = "أُرسل أمر الإيقاف المؤقت" }
                MediaCommand.FAST_FORWARD -> { mediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); feedback = "أُرسل أمر تقديم (لو المشغّل بيدعمه)" }
                MediaCommand.REWIND -> { mediaKey(KeyEvent.KEYCODE_MEDIA_REWIND); feedback = "أُرسل أمر ترجيع (لو المشغّل بيدعمه)" }
                MediaCommand.STOP -> return
            }
            buzz(command)
            feedbackUntil = now + 1600
        } catch (_: RuntimeException) {
            gate.enable(false); feedback = "تعذّر إرسال الأمر. فعّل الأوامر من جديد لو حبيت."; feedbackUntil = now + 3000
            ui?.refresh()
        }
    }
    /** Short tap so the command is felt while YouTube is fullscreen; silent failures are ignored. */
    private fun buzz(command: MediaCommand) {
        val ms = when (command) {
            MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> 25L
            MediaCommand.PLAY -> 45L
            MediaCommand.PAUSE -> 70L
            MediaCommand.FAST_FORWARD, MediaCommand.REWIND -> 35L
            MediaCommand.STOP -> return
        }
        try {
            if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: RuntimeException) {
        }
    }
    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
    internal fun finish(message: String?) {
        error = message
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    private fun release() {
        main.removeCallbacksAndMessages(null)
        gate.enable(false)
        if (registered) { unregisterReceiver(screenOff); registered = false }
        camera?.close(); camera = null
        if (current === this) current = null
        ready = false
        ui?.sessionEnded(error)
    }
    override fun onDestroy() { if (current === this || camera != null) release(); super.onDestroy() }
}
