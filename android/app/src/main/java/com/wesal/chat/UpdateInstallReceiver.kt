package com.wesal.chat

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Receives the real PackageInstaller result for an in-app update. */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return

        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmation != null) {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirmation)
                    } catch (_: Throwable) {
                        notifyFailure(context, "تعذر فتح شاشة تأكيد تثبيت التحديث.")
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "تم تحديث وصال بنجاح ✓", Toast.LENGTH_LONG).show()
            }

            else -> {
                val raw = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val explanation = explainFailure(status, raw)
                notifyFailure(context, explanation)
            }
        }
    }

    private fun explainFailure(status: Int, raw: String): String {
        val known = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                "تم إلغاء تثبيت التحديث قبل ما يكمّل."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                "أندرويد أو الشركة المصنّعة للجهاز منعوا تثبيت التحديث."
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "في تعارض مع النسخة المثبتة الحالية، فأندرويد رفض الاستبدال."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "التحديث مش متوافق مع النسخة المثبتة الحالية (غالبًا اختلاف توقيع أو توافق الجهاز)."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "ملف التحديث غير صالح للتثبيت على الجهاز ده."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "مفيش مساحة تخزين كافية لإكمال تثبيت التحديث."
            else -> "فشل تثبيت التحديث."
        }
        return if (raw.isNotBlank()) "$known\n$raw" else known
    }

    private fun notifyFailure(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        try {
            NotificationHelper.ensureChannels(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                991002,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.brand_primary))
                .setContentTitle("تعذر تثبيت تحديث وصال")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            NotificationManagerCompat.from(context).notify(991002, notification)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.wesal.chat.UPDATE_INSTALL_STATUS"
    }
}
