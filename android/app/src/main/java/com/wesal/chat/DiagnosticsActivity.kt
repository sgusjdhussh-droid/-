package com.wesal.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityDiagnosticsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * The device check: one screen that answers every question the
 * acceptance list asks — the version, the signature (so the update can
 * install over the old one), the launcher badge, the theme, the
 * network, the camera and the server.
 *
 * Everything here is read from the phone itself; nothing is sent.
 */
class DiagnosticsActivity : AppCompatActivity() {

    private lateinit var b: ActivityDiagnosticsBinding
    private val store by lazy { LocalStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        delegate.localNightMode =
            if (LocalStore(this).isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityDiagnosticsBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnRefresh.setOnClickListener { runChecks() }
        b.btnCopyReport.setOnClickListener {
            val text = reportText()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Wesal report", text))
            android.widget.Toast.makeText(this, "انتسخ التقرير — الصقه في البلاغ 📋", android.widget.Toast.LENGTH_SHORT).show()
        }
        runChecks()
    }

    /** One line of the report. */
    private class Line(
        val title: String,
        val value: String,
        val ok: Boolean,
        val warn: Boolean = false
    )

    /** The last report, so the user can copy it in one tap. */
    private var lastReport: List<Line> = emptyList()

    private fun runChecks() {
        b.llChecks.removeAllViews()
        add(Line("⏳ بنفحص…", "", true))
        lifecycleScope.launch {
            val lines = withContext(Dispatchers.IO) { collect() } + serverLine()
            lastReport = lines
            b.llChecks.removeAllViews()
            lines.forEach { add(it) }
            b.tvSummary.text = summaryOf(lines)
        }
    }

    /** The report as plain text — the user pastes it in the bug report. */
    private fun reportText(): String {
        val head = "══ فحص وصال ══\n"
        val body = lastReport.joinToString("\n") { line ->
            val mark = when {
                !line.ok -> "❌"
                line.warn -> "⚠️"
                else -> "✅"
            }
            "$mark ${line.title}: ${line.value}"
        }
        val crash = CrashGuard.lastCrashReport(this)
        val crashPart = if (crash.contains("مفيش")) "" else "\n\n══ آخر خطأ (التفاصيل) ══\n$crash\n"
        // The freeze, with the exact stack the main thread was stuck on.
        val anr = AnrWatchdog.lastReport(this)
        val anrPart = if (anr.isBlank()) "" else "\n\n══ آخر تجمّد (المكان بالظبط) ══\n$anr\n"
        // Android's own ANR trace, when the process ever died from one.
        val sysAnr = AnrWatchdog.historicalTrace(this)
        val sysPart = if (sysAnr.isBlank()) "" else "\n\n══ تجمّد مسجّل عند النظام ══\n${sysAnr.take(4000)}\n"
        return head + body + crashPart + anrPart + sysPart +
            "\n\n" + "التاريخ: " + TimeFormatter.formatDateHeader(System.currentTimeMillis())
    }

    private fun summaryOf(lines: List<Line>): String {
        val bad = lines.count { !it.ok && !it.warn }
        val warn = lines.count { it.warn }
        return when {
            bad == 0 && warn == 0 -> "✅ كل حاجة تمام ($lines.size فحص)"
            bad == 0 -> "⚠️ فيه $warn حاجة تستاهل انتباهك"
            else -> "❌ فيه $bad مشكلة — شوف الأسفل"
        }
    }

    private fun add(line: Line) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = ContextCompat.getDrawable(this@DiagnosticsActivity, R.drawable.bg_code_box)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val title = TextView(this).apply {
            text = line.title
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@DiagnosticsActivity, R.color.text_secondary))
        }
        val value = TextView(this).apply {
            text = line.value
            textSize = 14.5f
            setTextColor(
                ContextCompat.getColor(
                    this@DiagnosticsActivity,
                    when {
                        !line.ok -> R.color.status_danger
                        line.warn -> R.color.status_warn
                        else -> R.color.text_primary
                    }
                )
            )
        }
        view.addView(title)
        view.addView(value)
        b.llChecks.addView(view)
    }

    private fun collect(): List<Line> {
        val out = mutableListOf<Line>()

        // 1) the version
        val pkg = try {
            packageManager.getPackageInfo(packageName, 0)
        } catch (_: Throwable) {
            null
        }
        out += Line(
            "📦 الإصدار",
            if (pkg == null) "مش معروف" else "${pkg.versionName} (رقم ${pkg.versionCode})",
            pkg != null
        )

        // 1b) the last crash — the one line that says WHY the app died.
        val crash = CrashGuard.lastCrashLine(this)
        out += Line(
            "🧯 آخر خطأ",
            crash,
            crash.contains("مفيش"),
            warn = !crash.contains("مفيش")
        )

        // 1c) the last freeze: where the main thread was wedged (the
        //     watchdog's own stack), or the system's ANR record.
        val anrWatch = AnrWatchdog.lastLine(this)
        val anrSystem = AnrWatchdog.systemSummary(this)
        val anrValue = when {
            !anrWatch.contains("مفيش") ->
                anrWatch + if (anrSystem.isNotBlank()) " • $anrSystem" else ""
            anrSystem.isNotBlank() -> anrSystem
            else -> anrWatch
        }
        val anrOk = anrWatch.contains("مفيش") && anrSystem.isBlank()
        out += Line(
            "🧊 آخر تجمّد (ANR)",
            anrValue,
            anrOk,
            warn = !anrOk
        )

        // 2) the signature: the update can only install over the old
        //    build when this digest is the same one.
        val signer = signingDigest()
        out += Line(
            "🔐 بصمة التوقيع (لازم تكون زي ملف APK_SIGNER_SHA256.txt)",
            signer ?: "مش معروفة",
            signer != null,
            warn = signer == null
        )

        // 3) the launcher badge: which launcher is on this phone
        val badge = LauncherBadge.detectedProvider(this)
        out += Line(
            "🔴 شارة الأيقونة",
            badge,
            badge.contains("✅"),
            warn = !badge.contains("✅")
        )

        // 4) the theme
        val dark = store.isDarkMode()
        val applied = AppCompatDelegate.getDefaultNightMode() ==
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        out += Line(
            "🌗 الوضع الليلي",
            if (dark) "مفعّل" else "مطفأ",
            applied
        )

        // 5) the network
        val net = networkState()
        out += Line(
            "📴 الشبكة",
            net.second,
            net.first,
            warn = !net.first
        )

        // 6) the camera
        val camOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val hasCam = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        out += Line(
            "📷 الكاميرا",
            when {
                !hasCam -> "مفيش كاميرا على الجهاز"
                camOk -> "الإذن ممنوح ✓"
                else -> "الإذن لسه مش ممنوح"
            },
            hasCam && camOk,
            warn = hasCam && !camOk
        )

        // 7) the screen capture guard
        out += Line(
            "🛡️ منع لقطة الشاشة",
            if (store.isScreenCaptureBlocked()) "مفعّل" else "مطفأ",
            true
        )

        // 8) the local cache: the chats survive without a network
        val rooms = store.getRooms()
        out += Line(
            "💾 المحادثات المخزّنة على الجهاز",
            "${rooms.size} محادثة • ${store.getRooms().sumOf { it.unreadCount.coerceAtLeast(0) }} غير مقروء",
            true
        )

        // 9) the free space
        val free = try {
            val stat = android.os.StatFs(filesDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Throwable) {
            0L
        }
        out += Line("💽 المساحة الفاضية", "$free ميجا", free > 50L, warn = free <= 50L)

        return out
    }

    /** The server: how long it takes to answer, and does it answer. */
    private suspend fun serverLine(): Line {
        val started = System.currentTimeMillis()
        val res = SupabaseApi.ping(store.getOrCreateDeviceId())
        val ms = System.currentTimeMillis() - started
        return when (res) {
            is ApiResult.Success -> Line("🌐 السيرفر", "ردّ في $ms مللي ✅", true)
            is ApiResult.Error -> Line("🌐 السيرفر", "مش راد (${res.code})", false)
        }
    }

    /** The SHA-256 of the certificate that signed this build. */
    private fun signingDigest(): String? = try {
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = packageManager.getPackageInfo(
                packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            info.signatures?.firstOrNull()?.toByteArray()
        } ?: return null
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) {
        null
    }

    /** online? and what kind of connection is it. */
    private fun networkState(): Pair<Boolean, String> = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val online = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val kind = when {
            caps == null -> "مفيش اتصال"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "واي فاي"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "شبكة الجوال"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "سلك"
            else -> "اتصال تاني"
        }
        online to (if (online) kind else "مفيش اتصال — المحادثات المخزّنة موجودة")
    } catch (_: Throwable) {
        true to "مش معروف"
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
