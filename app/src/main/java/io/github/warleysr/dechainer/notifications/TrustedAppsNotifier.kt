package io.github.warleysr.dechainer.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import androidx.core.app.NotificationCompat
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.TrustedAppsPause
import io.github.warleysr.dechainer.utils.LocaleUtils
import io.github.warleysr.dechainer.utils.labelOrPackage
import java.util.Locale

/** The ongoing notification of a trusted-apps pause: countdown, trips left and a "resume now" action. */
object TrustedAppsNotifier {
    const val CHANNEL_ID = "trusted_apps"
    const val NOTIFICATION_ID = 0x54525354

    private fun localized(context: Context): Context {
        val locale = Locale.forLanguageTag(LocaleUtils.getLocale(context))
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(config)
    }

    private fun ensureChannel(context: Context, localizedContext: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    localizedContext.getString(R.string.trusted_apps),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    fun build(context: Context): Notification {
        val localizedContext = localized(context)
        ensureChannel(context, localizedContext)
        val appName = TrustedAppsPause.getPausedPackage(context)?.let(context.packageManager::labelOrPackage).orEmpty()
        val endsAt = System.currentTimeMillis() + TrustedAppsPause.remainingMillis(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_trusted_apps)
            .setContentTitle(localizedContext.getString(R.string.trusted_apps_notification_title))
            .setContentText(
                localizedContext.getString(
                    R.string.trusted_apps_notification_text, appName, TrustedAppsPause.tripsLeft(context)
                )
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(endsAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .addAction(
                0, localizedContext.getString(R.string.trusted_apps_resume_now), TrustedAppsPause.resumeIntent(context)
            )
            .build()
    }

    fun update(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(context))
    }
}
