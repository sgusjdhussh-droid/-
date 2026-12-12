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
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.content.ComponentName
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
        /** The photo screen, while it is open, so hand gestures step through pictures. */
        internal var strip: PhotoStripActivity? = null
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
    private fun prefs() = getSharedPreferences("ishara_gestures", MODE_PRIVATE)
    /** Created in onCreate: reading preferences in a field initialiser runs before attachBaseContext. */
    private lateinit var gate: MediaGate
    private var recording: MotionRecorder? = null
    private val motion = MotionGate()
    /** Continuous mode where the volume and the timeline follow the hand. */
    private var mirror: MirrorGate? = null
    private var mirrorOn = false
    /** Air pointer over other apps (accessibility taps). */
    private val air = AirGate()
    private var airOn = false
    private var overlay: CursorOverlay? = null
    private var lastTapAt = 0L
    private var lastDragAt = 0L
    private var lastDragX = 0f
    private var lastDragY = 0f
    private val seek = SeekStep()
    private var seekController: MediaController? = null
    private var seekRetryAt = 0L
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

    override fun onCreate() {
        super.onCreate()
        gate = MediaGate(Sensitivity.level(this), CommandMapStore.load(this))
        motion.load(TemplateStore.load(this))
        motion.enable(false)
    }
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
        } catch (error: Throwable) {
            CrashLog.save(this, error)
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
    /** Called from the setup screen: start recording a movement for this command. */
    internal fun startRecording(command: MediaCommand): Boolean {
        val recorder = MotionRecorder(command, SystemClock.elapsedRealtime())
        recording = recorder
        return true
    }
    internal fun cancelRecording() { recording = null }
    private fun record(hand: Hand?, at: Long) {
        val recorder = recording ?: return
        if (recorder.offer(hand, at)) {
            recording = null
            val template = recorder.result()
            val error = recorder.error()
            when {
                template != null -> {
                    motion.load(TemplateStore.add(this, template))
                    feedback = "اتسجلت الحركة لـ ${Gesture.label(template.command)}"
                }
                error != null -> feedback = error
            }
            feedbackUntil = SystemClock.elapsedRealtime() + 2600
            ui?.refresh()
        }
    }
    internal fun deleteTemplate(command: MediaCommand) {
        TemplateStore.save(this, TemplateStore.load(this).filterNot { it.command == command })
        motion.load(TemplateStore.load(this))
        motion.enable(false)
        feedback = "اتمسحت حركة ${Gesture.label(command)}"
        feedbackUntil = SystemClock.elapsedRealtime() + 2200
        ui?.refresh()
    }
    internal fun learnedCommands(): Set<MediaCommand> = motion.templates.map { it.command }.toSet()
    internal fun setAir(value: Boolean) {
        airOn = value
        air.enable(value)
        if (value) {
            overlay = overlay ?: CursorOverlay(this).also { it.show(this) }
        } else {
            overlay?.hide(); overlay = null
            air.reset()
        }
        feedback = if (value) "المؤشر شغال: حرّك إيدك، واقرص السبابة والإبهام للنقر" else "المؤشر اتوقف"
        feedbackUntil = SystemClock.elapsedRealtime() + 2600
        ui?.refresh()
    }
    internal val airMode get() = airOn
    /** Runs one air-cursor frame: pointer position plus tap/long-press/drag. */
    private fun airFrame(hands: List<Hand>, w: Int, h: Int, at: Long, now: Long) {
        val out = air.update(hands.singleOrNull(), w, h, at, now) ?: return
        overlay?.move(out.x, out.y, out.event == AirEvent.DRAG || out.event == AirEvent.LONG_PRESS)
        val touch = TouchAccessibility.current
        val metrics = resources.displayMetrics
        val px = (out.x * metrics.widthPixels).toFloat()
        val py = (out.y * metrics.heightPixels).toFloat()
        when (out.event) {
            AirEvent.CLICK -> if (touch != null && now - lastTapAt > 350) {
                lastTapAt = now; touch.tap(px, py)
                feedback = "نقرة"; feedbackUntil = now + 800
            }
            AirEvent.LONG_PRESS -> if (touch != null) {
                touch.longPress(px, py)
                feedback = "ضغط طويل"; feedbackUntil = now + 1200
            }
            AirEvent.DRAG -> if (touch != null && now - lastDragAt > 120) {
                lastDragAt = now
                touch.drag(lastDragX, lastDragY, px, py, lift = false)
                feedback = "سحب"; feedbackUntil = now + 800
            }
            AirEvent.NONE -> Unit
        }
        lastDragX = px
        lastDragY = py
    }
    internal fun setMirror(value: Boolean) {
        mirrorOn = value
        mirror?.enable(false)
        mirror = null
        gate.enable(false)
        motion.enable(false)
        feedback = if (value) "وضع المتابعة: الصوت مع إيدك، والقبضة تمسك الشريط" else "وضع الأوامر العادي"
        feedbackUntil = SystemClock.elapsedRealtime() + 2400
        ui?.refresh()
    }
    internal fun setStrip(value: Boolean) {
        stripOn = value
        if (value) { gate.enable(false); motion.enable(false) } else gate.enable(true)
    }
    private var stripOn = false
    private var stripSide = 0
    private var stripAt = 0L
    internal val mirrorMode get() = mirrorOn
    /** Horizontal or vertical hand movement drives the timeline. */
    internal fun setSeekAxis(horizontal: Boolean) {
        prefs().edit().putInt("seek_axis", if (horizontal) 1 else 0).apply()
        mirror = null
        feedback = if (horizontal) "الشريط بالحركة الأفقية (يمين = قدّام)" else "الشريط بالحركة الرأسية (لأعلى = قدّام)"
        feedbackUntil = SystemClock.elapsedRealtime() + 2400
        ui?.refresh()
    }
    internal val seekHorizontal get() = prefs().getInt("seek_axis", 0) == 1
    /** Sets the media volume straight from the palm position instead of stepping it. */
    private fun follow(target: Double, now: Long) {
        if (!unlocked()) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val level = (target * max).toInt().coerceIn(0, max)
        if (level == audio.getStreamVolume(AudioManager.STREAM_MUSIC)) return
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
        feedback = "الصوت: ${level * 100 / max}%"
        feedbackUntil = now + 900
    }
    /** Jumps the player to the dragged position; silent when the player cannot seek. */
    private fun scrubTo(positionMs: Long, now: Long) {
        val controller = controller(now) ?: return
        val supported = controller.playbackState?.actions?.and(PlaybackState.ACTION_SEEK_TO) != 0L
        if (!supported) return
        controller.transportControls.seekTo(positionMs)
        feedback = "الشريط: " + ((positionMs / 1000).let { "${it / 60}:${"%02d".format(it % 60)}" })
        feedbackUntil = now + 900
    }
    /** Replace the saved gesture assignments while a session is running. */
    internal fun setMap(map: CommandMap) {
        CommandMapStore.save(this, map)
        gate.map(map)
        ui?.refresh()
    }
    /** Forget the cached player so the next command looks it up again (e.g. after granting access). */
    internal fun refreshTargets() { seekController = null; seekRetryAt = 0; seek.reset() }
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
        // Mirror mode runs the player directly, so the normal arming switch is not needed for it.
        if (mirrorOn && value) { ui?.refresh(); return }
        seek.reset()
        motion.enable(false)
        mirror?.enable(false)
        mirror = null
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
        if (stripOn) {
            val one = hands.singleOrNull()
            val armed = one?.let { (it.fingers and 30 == 30) || (it.fingers and 30 == 0) } == true
            if (armed && one != null) {
                val x = (one.points[0].x + one.points[9].x) / (2.0 * w)
                if (x > 0.62 || x < 0.38) {
                    val forward = x > 0.62
                    if (stripSide != (if (forward) 1 else -1) || now - stripAt > 350) {
                        stripSide = if (forward) 1 else -1
                        stripAt = now
                        main.post { strip?.step(forward) }
                    }
                }
            } else if (one == null) stripSide = 0
            ui?.render(hands, w, h, if (now < feedbackUntil) feedback else null)
            return
        }
        if (airOn) {
            airFrame(hands, w, h, at, now)
            ui?.render(hands, w, h, if (now < feedbackUntil) feedback else null)
            return
        }
        if (mirrorOn) {
            val gate = mirror ?: MirrorGate(Sensitivity.level(this), volumeHigh = 0.30, volumeLow = 0.72,
                axis = if (prefs().getInt("seek_axis", 0) == 1) SeekAxis.HORIZONTAL else SeekAxis.VERTICAL)
                .also { mirror = it; it.enable(true) }
            val controller = controller(now)
            val duration = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val out = gate.update(hands, w, h, at, now, duration)
            out.volume?.let { follow(it, now) }
            out.seekMs?.let { scrubTo(it, now) }
            if (out.playOnRelease) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            ui?.renderBar(out.bar)
            ui?.render(hands, w, h, if (now < feedbackUntil) feedback else null)
            return
        }
        record(hands.firstOrNull(), at)
        motion.enable(gate.enabled && recording == null && motion.templates.isNotEmpty())
        val learned = motion.read(hands.singleOrNull(), at, now)
        if (learned != null) {
            // A learned movement wins over the classic gestures and must not also trigger one.
            gate.enable(true)
            execute(learned, now)
            ui?.render(hands, w, h, if (now < feedbackUntil) feedback else null)
            return
        }
        val gesture = gate.read(hands, w, h, at, now)
        val command = gesture?.let { gate.commandsFor(it) }
        if (command == MediaCommand.STOP) return finish("اتوقفت الجلسة بحركة الإيقاف.")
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
                MediaCommand.PLAY -> playPause(play = true, now)
                MediaCommand.PAUSE -> playPause(play = false, now)
                MediaCommand.FAST_FORWARD -> seekBy(true, now)
                MediaCommand.REWIND -> seekBy(false, now)
                MediaCommand.STOP -> return
            }
            buzz(command)
            feedbackUntil = now + 1600
        } catch (_: RuntimeException) {
            gate.enable(false); feedback = "تعذّر إرسال الأمر. فعّل الأوامر من جديد لو حبيت."; feedbackUntil = now + 3000
            ui?.refresh()
        }
    }
    /** Which command a gesture currently runs, for the setup screen. */
    internal fun commandFor(gesture: Gesture): MediaCommand = gate.commandsFor(gesture)
    /** Who the commands currently reach, for the setup screen. */
    internal fun target(): String? {
        val pkg = controller(SystemClock.elapsedRealtime())?.packageName ?: return null
        seekRetryAt = 0
        return if (pkg == "com.google.android.youtube") "YouTube" else pkg
    }
    /**
     * Play/pause through the active session when it advertises the action; the media key
     * fallback can be taken by another player that registered itself as the media button receiver.
     */
    private fun playPause(play: Boolean, now: Long) {
        val controller = controller(now)
        val state = controller?.playbackState
        val needsPlay = state != null && state.state != PlaybackState.STATE_PLAYING
        val action = if (needsPlay || play) PlaybackState.ACTION_PLAY else PlaybackState.ACTION_PAUSE
        if (controller != null && state != null && state.actions and action != 0L) {
            if (needsPlay || play) { controller.transportControls.play(); feedback = "تشغيل" } else { controller.transportControls.pause(); feedback = "إيقاف مؤقت" }
            return
        }
        mediaKey(if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE)
        feedback = if (play) "أُرسل أمر التشغيل" else "أُرسل أمر الإيقاف المؤقت"
    }
    /**
     * Precise seek when the active player exposes a media session (seekTo works on YouTube),
     * otherwise fall back to a media key that the player may or may not honour.
     */
    private fun seekBy(forward: Boolean, now: Long) {
        val controller = controller(now)
        val state = controller?.playbackState
        val position = state?.position ?: -1L
        val supported = state != null && state.actions and PlaybackState.ACTION_SEEK_TO != 0L
        if (controller == null || !supported) {
            mediaKey(if (forward) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND)
            feedback = if (forward) "أُرسل أمر تقديم (لو المشغّل بيدعمه)" else "أُرسل أمر ترجيع (لو المشغّل بيدعمه)"
            return
        }
        val delta = seek.next(forward, now)
        val target = (position + delta).coerceAtLeast(0L)
        val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        controller.transportControls.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
        val seconds = kotlin.math.abs(delta) / 1000
        feedback = if (delta > 0) "تقديم $seconds ثانية" else "ترجيع $seconds ثانية"
    }
    /** The player that is currently playing (or paused but most recent), with a short retry window. */
    private fun controller(now: Long): MediaController? {
        seekController?.let { return it }
        if (now < seekRetryAt) return null
        seekRetryAt = now + 2000
        seekController = try {
            val component = if (SessionListener.enabled(this)) ComponentName(this, SessionListener::class.java) else null
            val sessions = getSystemService(MediaSessionManager::class.java).getActiveSessions(component)
                .filter { it.playbackState != null }
            sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        } catch (_: RuntimeException) {
            null
        }
        return seekController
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
        motion.enable(false)
        air.enable(false)
        overlay?.hide(); overlay = null
        recording = null
        if (registered) { unregisterReceiver(screenOff); registered = false }
        camera?.close(); camera = null
        if (current === this) current = null
        ready = false
        ui?.sessionEnded(error)
    }
    override fun onDestroy() { if (current === this || camera != null) release(); super.onDestroy() }
}
