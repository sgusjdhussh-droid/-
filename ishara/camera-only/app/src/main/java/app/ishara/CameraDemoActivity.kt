package app.ishara

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Setup screen for an explicit foreground camera session. No accessibility service. */
class CameraDemoActivity : Activity() {
    private var visible = false
    private var waitingForPermission = false
    private var startOnResume = false
    private var refreshing = false
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var youtube: Button
    private lateinit var commandSwitch: Switch
    private lateinit var speed: SeekBar
    private lateinit var speedLabel: TextView
    private lateinit var targetLine: TextView
    private lateinit var mediaAccess: Button
    private lateinit var crashLine: TextView
    private lateinit var customize: Button
    private lateinit var record: Button
    private lateinit var timeline: TimelineBar
    private lateinit var axisSwitch: Switch
    private lateinit var photos: Button
    private lateinit var mirrorSwitch: Switch
    private lateinit var airSwitch: Switch
    private lateinit var diagram: HandDiagram
    private val purple = Color.rgb(105, 70, 232)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        CrashLog.install(this)
        window.statusBarColor = Color.WHITE; window.navigationBarColor = Color.WHITE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        fun text(value: String, size: Float) = TextView(this).apply {
            text = value; textSize = size; setTextColor(Color.rgb(35, 33, 54)); gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(12), dp(20), dp(12)); setBackgroundColor(Color.rgb(247, 246, 253))
        }
        // Small phones: keep every control reachable instead of squeezing the preview to nothing.
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(247, 246, 253)); isFillViewport = true
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            scroll.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(dp(20)+safe.left, dp(12)+safe.top, dp(20)+safe.right, dp(12)+safe.bottom)
                WindowInsets.CONSUMED
            }
        }
        root.addView(text("إشارة • تحكم الميديا", 23f))
        root.addView(text("الإيد كاملة قدّام الكاميرا الأمامية", 15f).apply { setPadding(0,dp(4),0,dp(6)) })
        diagram = HandDiagram(this)
        root.addView(diagram, LinearLayout.LayoutParams(-1, dp(150)))
        status = text("الكاميرا متوقفة", 16f).apply { setPadding(0,dp(5),0,dp(5)) }
        root.addView(status)
        button = Button(this).apply {
            text = "تشغيل الكاميرا"; setTextColor(Color.WHITE); setBackgroundColor(purple)
            setOnClickListener {
                val running = MediaTrackingService.current
                if (running != null) running.finish(null) else requestSession()
            }
        }
        root.addView(button, LinearLayout.LayoutParams(-1, dp(50)))
        commandSwitch = Switch(this).apply {
            text = "تفعيل أوامر الصوت والفيديو"; textSize = 15f; setTextColor(Color.rgb(35, 33, 54))
            layoutDirection = View.LAYOUT_DIRECTION_RTL; isEnabled = false
            setOnCheckedChangeListener { _, checked ->
                if (!refreshing) MediaTrackingService.current?.setArmed(checked)
            }
        }
        root.addView(commandSwitch, LinearLayout.LayoutParams(-1, dp(45)))
        airSwitch = Switch(this).apply {
            visibility = if (AirFeature.AVAILABLE) View.VISIBLE else View.GONE
            text = "مؤشر في الهوا (نقر في أي تطبيق)"; textSize = 15f; setTextColor(Color.rgb(35, 33, 54))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setOnCheckedChangeListener { _, checked ->
                if (refreshing) return@setOnCheckedChangeListener
                if (checked && !canAir()) { airSwitch.isChecked = false; askAirPermissions() ; return@setOnCheckedChangeListener }
                MediaTrackingService.current?.setAir(checked)
            }
        }
        root.addView(airSwitch, LinearLayout.LayoutParams(-1, dp(45)))
        mirrorSwitch = Switch(this).apply {
            text = "وضع المتابعة (زي ما تمسك الشريط)"; textSize = 15f; setTextColor(Color.rgb(35, 33, 54))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setOnCheckedChangeListener { _, checked -> if (!refreshing) MediaTrackingService.current?.setMirror(checked) }
        }
        root.addView(mirrorSwitch, LinearLayout.LayoutParams(-1, dp(45)))
        timeline = TimelineBar(this)
        root.addView(timeline, LinearLayout.LayoutParams(-1, dp(22)))
        axisSwitch = Switch(this).apply {
            text = "الشريط بالحركة الأفقية (يمين = قدّام)"; textSize = 14f; setTextColor(Color.rgb(35, 33, 54))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setOnCheckedChangeListener { _, checked -> if (!refreshing) MediaTrackingService.current?.setSeekAxis(checked) }
        }
        root.addView(axisSwitch, LinearLayout.LayoutParams(-1, dp(44)))
        photos = Button(this).apply {
            text = "صور بالحركة (يمين/شمال)"; setOnClickListener { openPhotos() }
        }
        root.addView(photos, LinearLayout.LayoutParams(-1, dp(46)))
        record = Button(this).apply {
            text = "سجّل حركتك بنفسك"; setOnClickListener { recordMotion() }
        }
        root.addView(record, LinearLayout.LayoutParams(-1, dp(46)))
        customize = Button(this).apply {
            text = "تخصيص الحركات"; setOnClickListener { editGestures() }
        }
        root.addView(customize, LinearLayout.LayoutParams(-1, dp(46)))
        mediaAccess = Button(this).apply {
            visibility = if (SessionListener.AVAILABLE) View.VISIBLE else View.GONE
            text = "منح الوصول لأزرار الميديا (مهم للتقديم/الترجيع)"; setOnClickListener { openMediaAccess() }
        }
        root.addView(mediaAccess, LinearLayout.LayoutParams(-1, dp(46)))
        speedLabel = text("حساسية الحركة: ${Sensitivity.label(Sensitivity.level(this))}", 14f)
        root.addView(speedLabel)
        speed = SeekBar(this).apply {
            max = Tuning.MAX_LEVEL - Tuning.MIN_LEVEL
            progress = Sensitivity.level(this@CameraDemoActivity) - Tuning.MIN_LEVEL
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    val level = value + Tuning.MIN_LEVEL
                    speedLabel.text = "حساسية الحركة: ${Sensitivity.label(level)}"
                    val session = MediaTrackingService.current
                    if (fromUser) if (session != null) session.setSensitivity(level) else Sensitivity.save(this@CameraDemoActivity, level)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        root.addView(speed, LinearLayout.LayoutParams(-1, dp(38)))
        youtube = Button(this).apply {
            text = "افتح YouTube"; setOnClickListener { openYoutube() }
        }
        root.addView(youtube, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(text("وضع المتابعة: 🖐️ الكف بيحدد الصوت على طول مكانه (فوق = أعلى) • ✊ القبضة تمسك الشريط وتحركه مع إيدك • أول ما تسيب إيدك الفيديو يكمل", 12f).apply { setPadding(0,dp(4),0,0) })
        root.addView(text("🖐️ لفوق / لتحت: الصوت (وإنت رافع إيدك الصوت بيكمل)\n👉 يمين / شمال: تقديم / ترجيع 10 ثواني، وبيزيد 10 كل حركة متتابعة*\n🖐️ كف ثابت: تشغيل  •  ✊ قبضة: إيقاف مؤقت  •  👐 إيقاف الكاميرا\n*حسب دعم المشغّل. ابدأ الفيديو بلمسة أول مرة. الهزّة القصيرة تأكيد للأمر.", 13f).apply { setPadding(0,dp(6),0,0) })
        targetLine = text("", 13f).apply { setPadding(0,dp(4),0,0); setTextColor(purple) }
        root.addView(targetLine)
        crashLine = text("", 12f).apply { setPadding(0,dp(4),0,0); setTextColor(Color.rgb(160,40,40)); isClickable = true
            setOnClickListener { CrashLog.clear(this@CameraDemoActivity); refresh() } }
        root.addView(crashLine)
        root.addView(text("الكاميرا تفضل شغالة في الخلفية بإشعار، وتقف بقفل الشاشة أو زر إيقاف الإشعار. مفيش تحكم في الشاشة أو أي نقر.", 12f).apply { setPadding(0,dp(4),0,0) })
        setContentView(scroll)
        refresh()
    }
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    override fun onResume() {
        super.onResume(); visible = true; MediaTrackingService.ui = this
        MediaTrackingService.current?.refreshTargets()
        refresh()
        if (startOnResume) { startOnResume = false; beginSession() }
    }
    override fun onPause() {
        visible = false
        if (MediaTrackingService.ui === this) MediaTrackingService.ui = null
        if (!waitingForPermission) startOnResume = false
        super.onPause()
    }
    private fun requestSession() {
        if (!visible || MediaTrackingService.current != null || waitingForPermission) return
        val needs = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needs.add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needs.add(Manifest.permission.POST_NOTIFICATIONS)
        if (needs.isNotEmpty()) { waitingForPermission = true; requestPermissions(needs.toTypedArray(), 7) }
        else beginSession()
    }
    @Deprecated("Android runtime permission callback")
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grantResults)
        if (code != 7) return
        waitingForPermission = false
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED && MediaTrackingService.notificationsOn(this)) {
            if (visible) beginSession() else startOnResume = true
        } else status.text = "لازم تسمح بالكاميرا والإشعارات من إعدادات التطبيق."
    }
    private fun beginSession() {
        if (!visible || MediaTrackingService.current != null) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED || !MediaTrackingService.notificationsOn(this)) {
            status.text = "لازم تسمح بالكاميرا والإشعارات من إعدادات التطبيق."; return
        }
        try {
            status.text = "بنجهّز الكاميرا…"
            startForegroundService(Intent(this, MediaTrackingService::class.java).setAction(MediaTrackingService.START))
        } catch (_: RuntimeException) {
            status.text = "تعذّر تشغيل الكاميرا. افتح التطبيق وجرّب تاني."
        }
    }
    private fun recordMotion() {
        val session = MediaTrackingService.current
        if (session == null || !session.ready) {
            Toast.makeText(this, "شغّل الكاميرا الأول، وبعدين سجّل الحركة.", Toast.LENGTH_LONG).show(); return
        }
        if (!session.armed) {
            Toast.makeText(this, "فعّل أوامر الصوت والفيديو الأول عشان التسجيل يشتغل.", Toast.LENGTH_LONG).show(); return
        }
        RecordDialog.show(this, session)
    }
    private fun canAir() = TouchAccessibility.enabled(this) && Settings.canDrawOverlays(this)

    /** Both permissions are user granted settings screens; the switch turns on by itself after that. */
    private fun askAirPermissions() {
        if (!TouchAccessibility.enabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("صلاحية إمكانية الوصول")
                .setMessage("عشان المؤشر ينقر جوه التطبيقات، فعّل «إشارة — مؤشر في الهوا» من إعدادات إمكانية الوصول. الخدمة ما بتقراش الشاشة ولا بتحفظ حاجة.")
                .setPositiveButton("افتح الإعدادات") { _, _ ->
                    try { startActivity(TouchAccessibility.settings(this)) } catch (_: RuntimeException) {
                        Toast.makeText(this, "افتح إعدادات إمكانية الوصول يدويًا.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("الرسم فوق التطبيقات")
                .setMessage("عشان المؤشر يظهر وانت جوه YouTube أو أي تطبيق تاني، اسمح لإشارة بالرسم فوق التطبيقات.")
                .setPositiveButton("افتح الإعدادات") { _, _ ->
                    try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                    catch (_: RuntimeException) { Toast.makeText(this, "افتح إذن الرسم فوق التطبيقات يدويًا.", Toast.LENGTH_LONG).show() }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
    }
    private fun editGestures() {
        val session = MediaTrackingService.current
        val current = session?.let { Gesture.entries.fold(CommandMap.default()) { map, gesture -> map.assign(gesture, it.commandFor(gesture)) } }
            ?: CommandMapStore.load(this)
        GestureEditor.show(this, current) { map ->
            CommandMapStore.save(this, map)
            session?.setMap(map)
            Toast.makeText(this, "اتحفظت الحركات", Toast.LENGTH_SHORT).show()
        }
    }
    private fun openMediaAccess() {
        // Some ROMs hide the listener list and only deep-link to this app's own entry.
        val tries = listOf(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, SessionListener.component(this).flattenToString()),
            SessionListener.settings(this),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in tries) {
            try { startActivity(intent); return } catch (_: RuntimeException) {
            }
        }
        Toast.makeText(this,"مش لاقي شاشة إعدادات الوصول. افتحها من إعدادات النظام.",Toast.LENGTH_LONG).show()
    }
    private fun openYoutube() {
        val session = MediaTrackingService.current
        if (session == null || !session.ready || !session.armed) {
            Toast.makeText(this,"شغّل الكاميرا وفعّل الأوامر الأول.",Toast.LENGTH_SHORT).show(); return
        }
        val intent = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
        if (intent == null) { Toast.makeText(this,"تطبيق YouTube مش موجود على الجهاز.",Toast.LENGTH_LONG).show(); return }
        try { startActivity(intent) } catch (_: RuntimeException) { Toast.makeText(this,"تعذّر فتح YouTube.",Toast.LENGTH_LONG).show() }
    }
    internal fun refresh() {
        if (!::commandSwitch.isInitialized) return
        val session = MediaTrackingService.current
        refreshing = true
        commandSwitch.isEnabled = session?.ready == true
        commandSwitch.isChecked = session?.armed == true
        airSwitch.isEnabled = session?.ready == true
        airSwitch.isChecked = session?.airMode == true
        airSwitch.text = if (canAir()) "مؤشر في الهوا (نقر في أي تطبيق)" else "مؤشر في الهوا — محتاج صلاحيتين (اضغط)"
        mirrorSwitch.isEnabled = session?.ready == true
        mirrorSwitch.isChecked = session?.mirrorMode == true
        axisSwitch.isEnabled = session?.ready == true
        axisSwitch.isChecked = session?.seekHorizontal == true
        photos.isEnabled = session?.ready == true
        refreshing = false
        youtube.isEnabled = session?.ready == true && session.armed
        button.text = if (session == null) "تشغيل الكاميرا" else "إيقاف الكاميرا"
        if (session == null) diagram.update(emptyList(), 1, 1)
        crashLine.text = CrashLog.latest(this)?.let { "آخر خطأ (اضغط للمسح): " + it.replace("\n", " • ") } ?: ""
        mediaAccess.text = if (SessionListener.enabled(this)) "الوصول لأزرار الميديا: مفعّل ✓" else "منح الوصول لأزرار الميديا (مهم للتقديم/الترجيع)"
        targetLine.text = MediaTrackingService.current?.let { session ->
            if (!session.armed) "" else {
                val name = session.target()
                if (name == null) "الأوامر رايحة لأي مشغّل ميديا شغال دلوقتي*" else "الأوامر رايحة لـ: $name"
            }
        } ?: ""
        status.text = when {
            session == null -> "الكاميرا متوقفة"
            !session.ready -> "بنجهّز الكاميرا…"
            !session.armed -> "الكاميرا شغّالة. فعّل الأوامر لما تكون جاهز."
            else -> "الأوامر شغّالة. أي إيد قدام الكاميرا تقدر تنفّذها."
        }
    }
    /** The fist position while the timeline is grabbed, mirrored from the phone to the app. */
    internal fun renderBar(fraction: Double?) {
        if (!visible) return
        timeline.update(fraction)
    }
    private fun openPhotos() {
        val session = MediaTrackingService.current
        if (session == null || !session.ready) {
            Toast.makeText(this, "شغّل الكاميرا الأول.", Toast.LENGTH_LONG).show(); return
        }
        PhotoStripActivity.open(this)
    }
    internal fun render(hands: List<Hand>, w: Int, h: Int, feedback: String?) {
        if (!visible) return
        diagram.update(hands,w,h)
        status.text = feedback ?: if (hands.isEmpty()) "خلّي إيدك كاملة قدّام الكاميرا" else hands.joinToString("\n") { describe(it) }
    }
    internal fun sessionEnded(message: String?) { refresh(); if (visible && message != null) status.text = message }
    private fun describe(hand: Hand): String {
        val pose = when (hand.pose) {
            Pose.UP -> "الإبهام لفوق"; Pose.DOWN -> "الإبهام لتحت"; Pose.V -> "علامة النصر"
            Pose.FIST -> "قبضة"; Pose.PALM -> "كف مفتوح"; Pose.CALL -> "علامة الاتصال"
            Pose.POINT -> "السبابة مفرودة"; else -> "إيد ظاهرة"
        }
        val fingers = listOf("إبهام", "سبابة", "وسطى", "بنصر", "خنصر").filterIndexed { i, _ -> hand.fingers and (1 shl i) != 0 }
        return "$pose — ${if (fingers.isEmpty()) "مفيش صوابع مفرودة" else fingers.joinToString("، ")}"
    }
}

private class HandDiagram(context: Context) : View(context) {
    private var hands = emptyList<Hand>()
    private var frameW = 1; private var frameH = 1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edges = intArrayOf(0,1,1,2,2,3,3,4,0,5,5,6,6,7,7,8,5,9,9,10,10,11,11,12,9,13,13,14,14,15,15,16,13,17,17,18,18,19,19,20,17,0)
    fun update(value: List<Hand>, w: Int, h: Int) { hands = value; frameW = w.coerceAtLeast(1); frameH = h.coerceAtLeast(1); invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); canvas.drawColor(Color.rgb(25, 22, 48))
        val scale = minOf(width.toFloat()/frameW, height.toFloat()/frameH)
        val ox = (width - frameW*scale)/2; val oy = (height - frameH*scale)/2
        fun x(p: Point) = ox + p.x.toFloat()*scale
        fun y(p: Point) = oy + p.y.toFloat()*scale
        paint.color = Color.rgb(174,154,255); paint.strokeWidth = resources.displayMetrics.density * 3
        hands.forEach { hand ->
            for (i in edges.indices step 2) canvas.drawLine(x(hand.points[edges[i]]), y(hand.points[edges[i]]), x(hand.points[edges[i+1]]), y(hand.points[edges[i+1]]), paint)
            hand.points.forEach { canvas.drawCircle(x(it), y(it), resources.displayMetrics.density * 4, paint) }
        }
    }
}
