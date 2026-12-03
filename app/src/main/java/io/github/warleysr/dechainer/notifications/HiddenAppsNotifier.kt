package io.github.warleysr.dechainer.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.DeviceAdmin
import io.github.warleysr.dechainer.data.HiddenAppsManager
import io.github.warleysr.dechainer.utils.LocaleUtils
import timber.log.Timber
import java.util.Locale

/**
 * Posts a persistent (ongoing) notification whenever Hide Apps has configured packages that are
 * currently visible. Tapping the notification immediately hides them via [HiddenAppsReceiver].
 */
object HiddenAppsNotifier {
    const val CHANNEL_ID = "hidden_apps_visible"
    const val NOTIFICATION_ID = 0x48494445

    private fun localized(context: Context): Context {
        val locale = Locale.forLanguageTag(LocaleUtils.getLocale(context))
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(config)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val localizedContext = localized(context)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    localizedContext.getString(R.string.hide_apps_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
    }

    fun sync(context: Context) {
        val selected = HiddenAppsManager.getSelectedPackages(context)
        val isActive = HiddenAppsManager.isHidingActive(context)
        val isAdminActive = runCatching {
            DeviceAdmin.policyManager.isAdminActive(DeviceAdmin.component)
        }.getOrDefault(false)

        if (!isAdminActive || selected.isEmpty() || isActive) {
            cancel(context)
            return
        }

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        ensureChannel(context)
        val localizedContext = localized(context)

        val hideIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, HiddenAppsReceiver::class.java).setAction(HiddenAppsReceiver.ACTION_HIDE_APPS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_hide_apps)
            .setContentTitle(localizedContext.getString(R.string.hide_apps_notif_title))
            .setContentText(localizedContext.getString(R.string.hide_apps_notif_text, selected.size))
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(hideIntent)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "Hide apps: could not post visible-apps notification")
        }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
