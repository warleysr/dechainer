package io.github.warleysr.dechainer.notifications

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import io.github.warleysr.dechainer.utils.ShizukuRunner
import timber.log.Timber

/**
 * Minimal [NotificationListenerService] used solely to authorize
 * [android.media.session.MediaSessionManager.getActiveSessions] so Dechainer can detect
 * active local media playback in the background. It never reads or stores notifications.
 */
class MediaSessionMonitorService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Timber.d("MediaSessionMonitorService connected")
        isConnected = true
        onConnectionChanged?.invoke(true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Timber.d("MediaSessionMonitorService disconnected")
        isConnected = false
        onConnectionChanged?.invoke(false)
    }

    companion object {
        private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        var onConnectionChanged: ((Boolean) -> Unit)? = null

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, MediaSessionMonitorService::class.java)

        fun isEnabled(context: Context): Boolean {
            val target = componentName(context)
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null) {
                val granted = runCatching { nm.isNotificationListenerAccessGranted(target) }.getOrNull()
                if (granted != null) return granted
            }
            if (isConnected) return true
            val flat = Settings.Secure.getString(
                context.contentResolver,
                ENABLED_NOTIFICATION_LISTENERS
            ) ?: return false
            return flat.split(':').any { ComponentName.unflattenFromString(it) == target }
        }

        /** Grants notification listener access via Shizuku if available. Blocking: call off the main thread. */
        fun grantViaShizuku(context: Context): Boolean {
            if (isEnabled(context)) return true
            val component = componentName(context).flattenToString()
            runCatching {
                ShizukuRunner.exec("cmd", "notification", "allow_listener", component)
            }.onFailure {
                Timber.w(it, "Failed to grant notification listener access via Shizuku")
            }
            return isEnabled(context)
        }

        fun openSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
