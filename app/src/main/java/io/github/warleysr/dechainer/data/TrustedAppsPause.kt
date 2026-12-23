package io.github.warleysr.dechainer.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerDeviceAdminReceiver
import io.github.warleysr.dechainer.notifications.TrustedAppsPauseReceiver
import io.github.warleysr.dechainer.notifications.TrustedAppsPauseService
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.utils.ShizukuRunner
import io.github.warleysr.dechainer.utils.UsageAccess
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Pauses the Accessibility Service while a [TrustedApps] app is in use, through the same path as a
 * legitimate disable (nothing is suspended, installs stay allowed), and turns it back on once the user
 * has been away from the trusted apps (another app, another profile or a locked screen) for the return
 * window, has used up their trips away, or the maximum pause elapses. A reboot also ends it.
 *
 * Device Owner restrictions (private DNS, VPN lock, browser policies, suspensions) stay in force
 * throughout; only the screen-content features pause. Everything here fails closed: if the pause can't
 * be watched, protection comes back.
 */
object TrustedAppsPause {

    enum class Result { STARTED, COOLDOWN, NOT_ALLOWED }

    /** Time a trusted app gets to come to the foreground before leaving it counts. */
    const val LAUNCH_GRACE_MS = 5_000L

    private const val UNBIND_WAIT_MS = 3_000L
    private const val UNBIND_POLL_MS = 50L

    private const val PREFS_NAME = "trusted_apps_pause"
    private const val KEY_PAUSED_PACKAGE = "paused_package"
    private const val KEY_STARTED_ELAPSED = "started_elapsed"
    private const val KEY_BOOT_COUNT = "boot_count"
    private const val KEY_TRIPS_TAKEN = "trips_taken"
    private const val KEY_ENDED_ELAPSED = "ended_elapsed"
    private const val KEY_ENDED_BOOT_COUNT = "ended_boot_count"
    private const val KEY_VISIBLE_AT_START = "visible_at_start"
    private const val KEY_SERVICE_DISABLED = "service_disabled"
    private const val KEY_SUSPENDED_PACKAGES = "suspended_packages"

    private val pauseLock = Any()
    private val resumeLock = Any()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPaused(context: Context): Boolean = prefs(context).contains(KEY_STARTED_ELAPSED)

    fun getSuspendedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_SUSPENDED_PACKAGES, emptySet()).orEmpty().toSet()

    fun isHolding(context: Context, packageName: String): Boolean =
        isPaused(context) && packageName in getSuspendedPackages(context)

    fun getPausedPackage(context: Context): String? = prefs(context).getString(KEY_PAUSED_PACKAGE, null)

    fun elapsedSincePause(context: Context): Long =
        (SystemClock.elapsedRealtime() - prefs(context).getLong(KEY_STARTED_ELAPSED, 0L)).coerceAtLeast(0L)

    /**
     * Milliseconds left before protection comes back on its own; 0 once expired or if the device rebooted
     * since the pause began (elapsed time restarts at boot, so it can't be compared).
     */
    fun remainingMillis(context: Context): Long {
        if (!isPaused(context) || prefs(context).getInt(KEY_BOOT_COUNT, -1) != bootCount(context)) return 0L
        return (TrustedApps.get(context, TrustedApps.Limit.MAX_PAUSE_MINUTES) * 60_000L - elapsedSincePause(context)).coerceAtLeast(0L)
    }

    /** Milliseconds before a new pause may start after the last one ended; 0 after a reboot. */
    fun cooldownRemainingMillis(context: Context): Long {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_ENDED_ELAPSED) || prefs.getInt(KEY_ENDED_BOOT_COUNT, -1) != bootCount(context)) return 0L
        val sinceEnd = SystemClock.elapsedRealtime() - prefs.getLong(KEY_ENDED_ELAPSED, 0L)
        return (TrustedApps.get(context, TrustedApps.Limit.COOLDOWN_MINUTES) * 60_000L - sinceEnd).coerceAtLeast(0L)
    }

    fun tripsLeft(context: Context): Int =
        (TrustedApps.get(context, TrustedApps.Limit.TRIPS_PER_PAUSE) - prefs(context).getInt(KEY_TRIPS_TAKEN, 0)).coerceAtLeast(0)

    /**
     * Records the user leaving the trusted apps. Returns false when this trip goes past the limit, meaning
     * protection should resume now instead of waiting for the return window.
     */
    fun startTrip(context: Context): Boolean {
        val taken = prefs(context).getInt(KEY_TRIPS_TAKEN, 0) + 1
        prefs(context).edit(commit = true) { putInt(KEY_TRIPS_TAKEN, taken) }
        return taken <= TrustedApps.get(context, TrustedApps.Limit.TRIPS_PER_PAUSE)
    }

    /**
     * True when [visible] (the packages on screen in this profile) means the user has left the trusted
     * apps: nothing is on screen (another profile or the lock screen took over), or something other than a
     * trusted app, Déchaîner itself or a system prompt is, such as the other half of a split screen. Null
     * means nothing is known yet. Before [LAUNCH_GRACE_MS] nothing counts, since the launcher can still be
     * in front while the app opens.
     */
    fun hasLeftTrustedApps(context: Context, visible: Set<String>?, elapsedMs: Long): Boolean {
        if (visible == null || elapsedMs < LAUNCH_GRACE_MS) return false
        if (visible.isEmpty()) return true
        val trusted = TrustedApps.getPackages(context)
        return visible.any { it != context.packageName && it !in trusted && !isSystemPrompt(context, it) }
    }

    /**
     * True when any package currently on screen has active restrictions (visual/word blocking,
     * time/session limits, etc.). Unlike normal leaving, this ignores [LAUNCH_GRACE_MS] and the
     * return window so a restricted app can never be used unprotected during a pause.
     */
    fun hasRestrictedAppVisible(context: Context, visible: Set<String>?): Boolean {
        if (visible.isNullOrEmpty()) return false
        val restricted = TrustedApps.getRestrictedPackages(context)
        return visible.any { it in restricted }
    }

    /**
     * Screens an app legitimately hands off to mid-flow (permission prompts, biometric and credential
     * dialogs, account sign-in, System UI) come from system apps the user can't open themselves. They
     * don't count as leaving; launchable apps (preinstalled browsers included) and the home screen do.
     * This holds on any vendor's build without a package list.
     */
    private fun isSystemPrompt(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return false
        if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0 || pm.getLaunchIntentForPackage(packageName) != null) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return pm.queryIntentActivities(home, 0).none { it.activityInfo?.packageName == packageName }
    }

    /**
     * True once the user has been away for the whole return window; [leftSinceElapsed] is null while not
     * away.
     */
    fun returnWindowExpired(context: Context, leftSinceElapsed: Long?, nowElapsed: Long): Boolean =
        leftSinceElapsed != null && nowElapsed - leftSinceElapsed >= TrustedApps.get(context, TrustedApps.Limit.RETURN_WINDOW_SECONDS) * 1_000L

    /**
     * Replays usage events since [sinceMillis] (wall clock) onto [current]: a set of `package/activity` keys
     * for activities resumed and not yet stopped (`package/` for apps seen when the pause began), i.e. the
     * apps on screen in this profile, split screen and picture-in-picture included. Overlays drawn without
     * an activity never appear. Re-reading an overlapping range gives the same result, so callers can look
     * a few seconds back for events stored late. Returns [current] when there's nothing to read.
     */
    fun readForeground(context: Context, sinceMillis: Long, current: Set<String>?): Set<String>? {
        if (!UsageAccess.isGranted(context)) return current
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return current
        val events = usm.queryEvents(sinceMillis, System.currentTimeMillis())
        val event = UsageEvents.Event()
        var visible = current
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            visible = applyUsageEvent(visible.orEmpty(), event.eventType, event.packageName, event.className)
        }
        return visible
    }

    /**
     * One step of [readForeground]: a resumed activity is added, and removed only once it's stopped (no
     * longer visible). A paused activity can still be on screen: picture-in-picture, or behind a dialog.
     */
    fun applyUsageEvent(visible: Set<String>, eventType: Int, packageName: String, className: String?): Set<String> =
        when (eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> visible + "$packageName/$className"
            UsageEvents.Event.ACTIVITY_STOPPED -> visible - "$packageName/$className" - "$packageName/"
            else -> visible
        }

    /** The packages in a [readForeground] set. */
    fun packagesOf(visible: Set<String>?): Set<String>? = visible?.mapTo(mutableSetOf()) { it.substringBefore('/') }

    /** Apps on screen when the pause began, as [readForeground] keys. */
    fun visibleAtStart(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_VISIBLE_AT_START, emptySet()).orEmpty().mapTo(mutableSetOf()) { "$it/" }

    /**
     * Starts a pause when [packageName] is launched. Refused ([Result.NOT_ALLOWED]) unless it's a trusted
     * app and the pause can be watched (secure-settings access to toggle the service, usage access to
     * notice the user leaving); refused ([Result.COOLDOWN]) during the cooldown after the previous pause.
     *
     * The pause is recorded, its watcher and backstop alarm started, and only then is the service turned
     * off, so protection can't be left off unwatched.
     */
    fun pauseForApp(context: Context, packageName: String): Result = synchronized(pauseLock) {
        if (packageName !in TrustedApps.getPackages(context)) return Result.NOT_ALLOWED
        if (!DechainerAccessibilityService.hasSecureSettingsPermission(context) || !UsageAccess.isGranted(context)) return Result.NOT_ALLOWED
        if (!isPaused(context) && cooldownRemainingMillis(context) > 0) return Result.COOLDOWN

        // Switching between trusted apps keeps the original start and trip count, so it can't stretch a
        // pause.
        val starting = !isPaused(context)
        prefs(context).edit(commit = true) {
            putString(KEY_PAUSED_PACKAGE, packageName)
            if (starting) {
                putLong(KEY_STARTED_ELAPSED, SystemClock.elapsedRealtime())
                putInt(KEY_BOOT_COUNT, bootCount(context))
                putInt(KEY_TRIPS_TAKEN, 0)
                // Apps already on screen (e.g. the other half of a split screen) were resumed before the
                // pause, so the usage events read from now on won't show them; the service, still bound
                // here, can list them.
                putStringSet(KEY_VISIBLE_AT_START, DechainerAccessibilityService.visibleAppPackages() + packageName)
            }
        }
        if (!startWatcher(context)) {
            resume(context)
            return Result.NOT_ALLOWED
        }
        scheduleBackstop(context)

        // Suspend accessibility-restricted apps via Device Owner before turning off the service,
        // so they cannot be opened unprotected during the pause or return window.
        suspendRestrictedApps(context)

        if (DechainerAccessibilityService.isEnabledInSettings(context)) {
            DechainerAccessibilityService.prepareServiceDisable()
            if (!DechainerAccessibilityService.setEnabledInSettings(context, false)) {
                DechainerAccessibilityService.cancelServiceDisable()
                resume(context)
                return Result.NOT_ALLOWED
            }
            // Only a service this pause turned off is turned back on.
            prefs(context).edit(commit = true) { putBoolean(KEY_SERVICE_DISABLED, true) }
        }
        Result.STARTED
    }

    /**
     * Starts a pause, waits for the Accessibility Service to unbind, and opens [packageName]. Used by
     * [io.github.warleysr.dechainer.activities.TrustedAppsLauncherActivity] for apps that check for
     * accessibility services at startup before auto-pause can react.
     */
    suspend fun pauseAndLaunch(context: Context, packageName: String): Result {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return Result.NOT_ALLOWED
        return withContext(NonCancellable) {
            val result = pauseForApp(context, packageName)
            if (result != Result.STARTED) return@withContext result
            var waited = 0L
            while (DechainerAccessibilityService.isRunning && waited < UNBIND_WAIT_MS) {
                delay(UNBIND_POLL_MS)
                waited += UNBIND_POLL_MS
            }
            context.startActivity(launchIntent)
            Result.STARTED
        }
    }

    /**
     * Turns protection back on and starts the cooldown. Safe to call repeatedly or when nothing is paused.
     * If the service can't be turned back on, its usual disable penalty applies.
     */
    fun resume(context: Context) = synchronized(resumeLock) {
        val wasPaused = isPaused(context)
        val serviceDisabled = prefs(context).getBoolean(KEY_SERVICE_DISABLED, false)
        val claimedSuspended = getSuspendedPackages(context)
        prefs(context).edit(commit = true) {
            remove(KEY_PAUSED_PACKAGE)
            remove(KEY_STARTED_ELAPSED)
            remove(KEY_BOOT_COUNT)
            remove(KEY_TRIPS_TAKEN)
            remove(KEY_VISIBLE_AT_START)
            remove(KEY_SERVICE_DISABLED)
            remove(KEY_SUSPENDED_PACKAGES)
            if (wasPaused) {
                putLong(KEY_ENDED_ELAPSED, SystemClock.elapsedRealtime())
                putInt(KEY_ENDED_BOOT_COUNT, bootCount(context))
            }
        }
        cancelBackstop(context)
        context.stopService(Intent(context, TrustedAppsPauseService::class.java))
        val reenabled = !serviceDisabled || reenableService(context)
        if (!reenabled) {
            Timber.e("Trusted apps: couldn't turn the Accessibility Service back on; applying its disable penalty")
            DechainerAccessibilityService.applyDisablePenalty(context)
        } else if (claimedSuspended.isNotEmpty()) {
            releaseSuspendedApps(context, claimedSuspended)
        }
    }

    /**
     * Suspends accessibility-restricted packages that are not already suspended by another source,
     * recording only the packages claimed by this pause so [resume] never unsuspends packages held
     * by manual suspension, Focus Mode, Impulse Lock, or escalation blocks.
     */
    private fun suspendRestrictedApps(context: Context) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        val admin = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val alreadyClaimed = getSuspendedPackages(context)
        val targets = TrustedApps.getAccessibilityRestrictedPackages(context)
        val toSuspend = targets.filter { pkg ->
            pkg !in alreadyClaimed && !isPackageSuspended(dpm, admin, pkg)
        }
        if (toSuspend.isEmpty()) return

        val failed = runCatching {
            dpm.setPackagesSuspended(admin, toSuspend.toTypedArray(), true)
        }.onFailure {
            Timber.w(it, "Trusted apps: failed to suspend restricted apps during pause")
        }.getOrElse { toSuspend.toTypedArray() }

        val newlyClaimed = toSuspend.toSet() - failed.toSet()
        if (newlyClaimed.isNotEmpty()) {
            prefs(context).edit(commit = true) {
                putStringSet(KEY_SUSPENDED_PACKAGES, alreadyClaimed + newlyClaimed)
            }
            runCatching { AppRepository.invalidateCache() }
        }
    }

    private fun releaseSuspendedApps(context: Context, claimed: Set<String>) {
        if (claimed.isEmpty()) return
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        val admin = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val releasable = claimed.filterNot { isTrackedElsewhere(context, it) }
        if (releasable.isEmpty()) return

        runCatching {
            dpm.setPackagesSuspended(admin, releasable.toTypedArray(), false)
            runCatching { AppRepository.invalidateCache() }
        }.onFailure {
            Timber.w(it, "Trusted apps: failed to unsuspend restricted apps on resume")
        }
    }

    private fun isPackageSuspended(dpm: DevicePolicyManager, admin: ComponentName, pkg: String): Boolean =
        try {
            dpm.isPackageSuspended(admin, pkg)
        } catch (_: Exception) {
            false
        }

    private fun isTrackedElsewhere(context: Context, pkg: String): Boolean {
        val manualSuspended = context
            .getSharedPreferences("manual_suspensions_prefs", Context.MODE_PRIVATE)
            .getBoolean(pkg, false)
        return manualSuspended ||
            FocusMode.isHolding(context, pkg) ||
            pkg in SecurityManager.getActiveImpulseSuspension(context) ||
            VisualBlockingSuspensionTracker(context).isSuspended(pkg) ||
            BlockedWordsSuspensionTracker(context).isSuspended(pkg)
    }

    private fun reenableService(context: Context): Boolean {
        if (DechainerAccessibilityService.setEnabledInSettings(context, true)) return true
        // WRITE_SECURE_SETTINGS was revoked: Shizuku, if it's running, can grant it back.
        runCatching {
            ShizukuRunner.exec("pm", "grant", context.packageName, "android.permission.WRITE_SECURE_SETTINGS")
        }
        return DechainerAccessibilityService.setEnabledInSettings(context, true)
    }

    /**
     * Run on app start (including at boot): ends a pause that expired or outlived a reboot, otherwise makes
     * sure its watcher is running. Fails closed: if the watcher can't start, protection resumes.
     */
    fun sync(context: Context) {
        if (!isPaused(context)) {
            val orphaned = getSuspendedPackages(context)
            if (orphaned.isNotEmpty() && DechainerAccessibilityService.isEnabledInSettings(context)) {
                prefs(context).edit(commit = true) { remove(KEY_SUSPENDED_PACKAGES) }
                releaseSuspendedApps(context, orphaned)
            }
            return
        }
        if (remainingMillis(context) == 0L || !startWatcher(context)) resume(context)
    }

    fun resumeIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, TrustedAppsPauseReceiver::class.java).setAction(TrustedAppsPauseReceiver.ACTION_RESUME),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun startWatcher(context: Context): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, TrustedAppsPauseService::class.java))
        true
    } catch (e: Exception) {
        Timber.w(e, "Trusted apps: could not start the watcher")
        false
    }

    // Backstop for the watcher being killed: wakes the app at the deadline to resume protection.
    private fun scheduleBackstop(context: Context) {
        val triggerAt = SystemClock.elapsedRealtime() + remainingMillis(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, resumeIntent(context))
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, resumeIntent(context))
        }
    }

    private fun cancelBackstop(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(resumeIntent(context))
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}
