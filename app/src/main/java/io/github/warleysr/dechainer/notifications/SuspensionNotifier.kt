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
import io.github.warleysr.dechainer.activities.MainActivity
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.utils.DexInspector
import io.github.warleysr.dechainer.utils.LocaleUtils
import timber.log.Timber
import java.util.Locale

/**
 * Posts a user-facing notification whenever an app is suspended silently (i.e. without showing a
 * dedicated blocking Activity), explaining which app was suspended and why.
 */
object SuspensionNotifier {
    const val CHANNEL_ID = "app_suspension"
    internal const val NOTIFICATION_TAG = "app_suspension"

    private fun localized(context: Context): Context {
        val locale = Locale.forLanguageTag(LocaleUtils.getLocale(context))
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(config)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val localizedContext = localized(context)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                localizedContext.getString(R.string.suspension_notif_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = localizedContext.getString(R.string.suspension_notif_channel_desc)
            }
        )
    }

    private fun resolveAppName(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
        } catch (_: Exception) {
            packageName
        }
    }

    internal fun extractPatchName(details: String?): String? {
        val trimmed = details?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        for (status in DexInspector.ApkVerificationStatus.entries) {
            val suffix = " (${status.name})"
            if (trimmed.endsWith(suffix)) {
                return trimmed.removeSuffix(suffix).trim().ifEmpty { null }
            }
        }
        return trimmed
    }

    internal fun buildMessage(
        localizedContext: Context,
        appName: String,
        reason: SuspensionReason,
        details: String? = null
    ): String? = when (reason) {
        SuspensionReason.UNSUPPORTED_BROWSER ->
            localizedContext.getString(R.string.suspension_notif_unsupported_browser, appName)
        SuspensionReason.TORRENT_APP ->
            localizedContext.getString(R.string.suspension_notif_torrent, appName)
        SuspensionReason.RATED_18_PLUS ->
            localizedContext.getString(R.string.suspension_notif_18_plus, appName)
        SuspensionReason.CURATED_BLOCKLIST ->
            localizedContext.getString(R.string.suspension_notif_curated_blocklist, appName)
        SuspensionReason.MISSING_REQUIRED_PATCH -> {
            val patchName = extractPatchName(details)
            if (patchName != null) {
                localizedContext.getString(R.string.suspension_notif_missing_patch, appName, patchName)
            } else {
                localizedContext.getString(R.string.suspension_notif_missing_patch_generic, appName)
            }
        }
        else -> null
    }

    fun notify(
        context: Context,
        packageName: String,
        reason: SuspensionReason,
        details: String? = null
    ) {
        if (!reason.shouldNotifyUser) return

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        ensureChannel(context)
        val localizedContext = localized(context)
        val appName = resolveAppName(context, packageName)
        val message = buildMessage(localizedContext, appName, reason, details) ?: return
        val title = localizedContext.getString(R.string.suspension_notif_title)

        val contentIntent = PendingIntent.getActivity(
            context,
            packageName.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_INITIAL_SCREEN, "suspension_logs")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_app_suspended)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentIntent)
            .build()

        try {
            manager.notify(NOTIFICATION_TAG, packageName.hashCode(), notification)
        } catch (e: SecurityException) {
            Timber.w(e, "SuspensionNotifier: could not post suspension notification for $packageName")
        }
    }
}
