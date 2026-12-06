package com.wesal.chat

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app updater.
 *
 * The APK is downloaded to a `.part` file first, then verified before it is
 * allowed anywhere near the installer:
 *  - complete download (size + optional GitHub SHA-256 digest),
 *  - real APK for this exact package,
 *  - version newer than the installed build,
 *  - signing certificate identical to the installed build.
 *
 * Installation uses Android's PackageInstaller sessions instead of opening
 * a cache file through an ACTION_VIEW intent. That is both more reliable on
 * Samsung/Android 15 installers and gives us an exact failure status instead
 * of the useless generic "App not installed" screen.
 */
object AppUpdater {

    enum class FailureKind {
        NETWORK,
        INVALID_APK,
        SIGNATURE_MISMATCH,
        VERSION_NOT_NEWER,
        INSTALLER
    }

    sealed class DownloadResult {
        data class Success(val file: File) : DownloadResult()
        data class Failure(val kind: FailureKind, val message: String) : DownloadResult()
    }

    sealed class InstallResult {
        data object Started : InstallResult()
        data class Failure(val message: String) : InstallResult()
    }

    fun updateFile(context: Context): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "wesal-update.apk")

    private fun partFile(context: Context): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "wesal-update.apk.part")

    /** Downloads and fully verifies the update before returning it. */
    suspend fun download(
        context: Context,
        info: UpdateChecker.UpdateInfo,
        onProgress: ((Int) -> Unit)? = null
    ): DownloadResult =
        withContext(Dispatchers.IO) {
            val part = partFile(context)
            val target = updateFile(context)
            try {
                part.delete()

                val conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "WesalApp")
                    setRequestProperty("Accept", "application/vnd.android.package-archive")
                }
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    conn.disconnect()
                    return@withContext DownloadResult.Failure(
                        FailureKind.NETWORK,
                        "سيرفر التحميل رد بكود ${conn.responseCode}. جرّب تاني بعد شوية."
                    )
                }

                val responseTotal = conn.contentLengthLong
                val expectedSize = when {
                    info.expectedSize > 0L -> info.expectedSize
                    responseTotal > 0L -> responseTotal
                    else -> -1L
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            if (onProgress != null && expectedSize > 0L) {
                                val pct = ((done * 100L) / expectedSize).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    withContext(Dispatchers.Main) { onProgress(pct) }
                                }
                            }
                        }
                        out.flush()
                    }
                }
                conn.disconnect()
                if (onProgress != null) withContext(Dispatchers.Main) { onProgress(100) }

                if (expectedSize > 0L && done != expectedSize) {
                    return@withContext DownloadResult.Failure(
                        FailureKind.NETWORK,
                        "التحميل وقف قبل ما يكمّل (${formatBytes(done)} من ${formatBytes(expectedSize)}). اتأكد من النت وحاول تاني."
                    )
                }
                if (part.length() < 1_000_000L) {
                    return@withContext DownloadResult.Failure(
                        FailureKind.INVALID_APK,
                        "الملف اللي نزل صغير جدًا ومش APK كامل. جرّب التحميل تاني."
                    )
                }

                val expectedSha = info.expectedSha256.lowercase().removePrefix("sha256:")
                    .takeUnless { it.isBlank() || it == "null" }.orEmpty()
                if (expectedSha.isNotBlank()) {
                    val actualSha = digest.digest().toHex()
                    if (actualSha != expectedSha) {
                        return@withContext DownloadResult.Failure(
                            FailureKind.INVALID_APK,
                            "بصمة ملف التحديث مش مطابقة للملف المنشور، فوقفنا التثبيت حمايةً ليك. نزّله تاني."
                        )
                    }
                }

                when (val validation = validateApk(context, part)) {
                    is DownloadResult.Failure -> return@withContext validation
                    is DownloadResult.Success -> Unit
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                DownloadResult.Success(target)
            } catch (e: Throwable) {
                part.delete()
                DownloadResult.Failure(
                    FailureKind.NETWORK,
                    "تعذر تحميل التحديث: ${e.message ?: "خطأ في الاتصال"}. اتأكد من الإنترنت وحاول تاني."
                )
            }
        }

    /** Verifies package identity, version and signer continuity. */
    fun validateApk(context: Context, apkFile: File): DownloadResult {
        if (!apkFile.isFile || apkFile.length() < 1_000_000L) {
            return DownloadResult.Failure(FailureKind.INVALID_APK, "ملف التحديث ناقص أو تالف.")
        }
        val header = try {
            apkFile.inputStream().use { input ->
                val bytes = ByteArray(2)
                if (input.read(bytes) != 2) return@use null
                bytes
            }
        } catch (_: Throwable) {
            null
        }
        if (header == null || header[0] != 'P'.code.toByte() || header[1] != 'K'.code.toByte()) {
            return DownloadResult.Failure(FailureKind.INVALID_APK, "الملف اللي نزل مش APK صالح.")
        }

        val archive = packageArchiveInfo(context, apkFile)
            ?: return DownloadResult.Failure(
                FailureKind.INVALID_APK,
                "أندرويد مش قادر يقرأ ملف التحديث كـ APK سليم، فوقفنا التثبيت قبل ما يفشل."
            )
        if (archive.packageName != context.packageName) {
            return DownloadResult.Failure(
                FailureKind.INVALID_APK,
                "ملف التحديث ده مش بتاع وصال (package مختلف)، فوقفنا التثبيت."
            )
        }

        val installed = installedPackageInfo(context)
        if (installed != null) {
            val archiveVersion = versionCodeOf(archive)
            val installedVersion = versionCodeOf(installed)
            if (archiveVersion <= installedVersion) {
                return DownloadResult.Failure(
                    FailureKind.VERSION_NOT_NEWER,
                    "النسخة اللي نزلت مش أحدث من اللي عندك، فمفيش تثبيت هيتم."
                )
            }

            val installedSigners = signerDigests(installed)
            val archiveSigners = signerDigests(archive)
            if (installedSigners.isNotEmpty() && archiveSigners.isNotEmpty() &&
                installedSigners.intersect(archiveSigners).isEmpty()
            ) {
                // This is the exact failure Samsung shows only as
                // "App not installed" (INSTALL_FAILED_UPDATE_INCOMPATIBLE).
                return DownloadResult.Failure(
                    FailureKind.SIGNATURE_MISMATCH,
                    "النسخة المثبتة عندك موقّعة بمفتاح توقيع مختلف عن التحديث ده. أندرويد بيرفض قانونًا التثبيت فوقها، فوقفنا قبل ما يطلع لك خطأ عام."
                )
            }
        }

        return DownloadResult.Success(apkFile)
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** One-time Android permission so the app may install its own update. */
    fun openInstallPermissionSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.packageName)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    /** Starts a real PackageInstaller session for the verified APK. */
    fun install(context: Context, file: File): InstallResult {
        return try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
                }
            }

            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                session.openWrite("wesal-update.apk", 0, file.length()).use { output ->
                    file.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
                    session.fsync(output)
                }

                val statusIntent = Intent(context, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_INSTALL_STATUS
                }
                var flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags = flags or android.app.PendingIntent.FLAG_MUTABLE
                }
                val sender = android.app.PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    statusIntent,
                    flags
                )
                session.commit(sender.intentSender)
                InstallResult.Started
            } catch (e: Throwable) {
                try { session.abandon() } catch (_: Throwable) {
                }
                throw e
            } finally {
                session.close()
            }
        } catch (e: Throwable) {
            // Last-resort legacy path: some OEM installers reject session
            // creation itself. Validation has already happened, so opening
            // the verified file is still safer than the old blind flow.
            try {
                installViaIntent(context, file)
                InstallResult.Started
            } catch (_: Throwable) {
                InstallResult.Failure(
                    "تعذر بدء مثبّت أندرويد: ${e.message ?: "خطأ غير معروف"}. جرّب من صفحة التحميل يدويًا."
                )
            }
        }
    }

    private fun installViaIntent(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun packageArchiveInfo(context: Context, apkFile: File): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManagerFlagsSigning()
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                android.content.pm.PackageManager.GET_SIGNATURES
            )
        }
    } catch (_: Throwable) {
        null
    }

    private fun installedPackageInfo(context: Context): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(context.packageName, PackageManagerFlagsSigning())
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(
                context.packageName,
                android.content.pm.PackageManager.GET_SIGNATURES
            )
        }
    } catch (_: Throwable) {
        null
    }

    @android.annotation.SuppressLint("NewApi")
    private fun PackageManagerFlagsSigning(): Int =
        android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signatures: List<Signature> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return emptySet()
                when {
                    signingInfo.hasMultipleSigners() ->
                        signingInfo.apkContentsSigners?.toList().orEmpty()
                    signingInfo.signingCertificateHistory != null ->
                        signingInfo.signingCertificateHistory?.toList().orEmpty()
                    else -> signingInfo.apkContentsSigners?.toList().orEmpty()
                }
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.toList().orEmpty()
            }
        } catch (_: Throwable) {
            emptyList()
        }
        return signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toHex()
        }.toSet()
    }

    private fun ByteArray.toHex(): String {
        val chars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val value = this[i].toInt() and 0xFF
            out[i * 2] = chars[value ushr 4]
            out[i * 2 + 1] = chars[value and 0x0F]
        }
        return String(out)
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
