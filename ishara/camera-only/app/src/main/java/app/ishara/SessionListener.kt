package app.ishara

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.TextUtils

/**
 * This service only exists so Android lets Ishara read the media sessions it already
 * controls; it does not read or store notifications, and all sound control stays
 * camera/volume/media-session based. The user grants it explicitly from the app.
 */
class SessionListener : NotificationListenerService() {
    companion object {
        /** False in the lite build, which ships without notification access. */
        const val AVAILABLE = true
        fun component(context: Context) = ComponentName(context, SessionListener::class.java)
        fun enabled(context: Context): Boolean = TextUtils.equals(
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners"),
            component(context).flattenToString()
        ) || Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { ComponentName.unflattenFromString(it) == component(context) } == true
        fun settings(context: Context) = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    override fun onListenerConnected() {}
    override fun onListenerDisconnected() {}
}
