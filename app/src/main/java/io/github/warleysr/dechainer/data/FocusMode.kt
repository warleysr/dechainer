package io.github.warleysr.dechainer.data

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import io.github.warleysr.dechainer.notifications.FocusNotifier
import io.github.warleysr.dechainer.notifications.FocusReceiver
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.tiles.FocusModeTileService
import timber.log.Timber
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.data.AppGroupRepository
import io.github.warleysr.dechainer.data.SuspensionLogRepository

/**
 * Pomodoro-style focus mode. Every entry point (alarm, reboot, notification action, process start)
 * calls [sync], which is idempotent. Deadlines use elapsed realtime while the device stays up and
 * the wall clock only across a reboot, so moving the clock can't shorten a phase.
 */
object FocusMode {
    const val PREFS_NAME = "focus_prefs"

    const val FOCUS_MIN_MINUTES = 5
    const val FOCUS_MAX_MINUTES = 120
    const val FOCUS_DEFAULT_MINUTES = 25

    const val SHORT_BREAK_MIN_MINUTES = 1
    const val SHORT_BREAK_MAX_MINUTES = 30
    const val SHORT_BREAK_DEFAULT_MINUTES = 5

    const val LONG_BREAK_MIN_MINUTES = 5
    const val LONG_BREAK_MAX_MINUTES = 60
    const val LONG_BREAK_DEFAULT_MINUTES = 15

    const val CYCLES_MIN = 2
    const val CYCLES_MAX = 8
    const val CYCLES_DEFAULT = 4

    enum class Phase {
        FOCUS,
        SHORT_BREAK,
        LONG_BREAK,

        /** A break ran out without auto-start on: nothing is suspended until the next focus is started. */
        WAITING
    }

    data class Status(
        val phase: Phase,
        val paused: Boolean,
        val releasedApps: Boolean,
        val remainingMillis: Long,
        val phaseDurationMillis: Long,
        val completedFocus: Int,
        val cyclesBeforeLongBreak: Int
    )

    private const val KEY_FOCUS_MINUTES = "focus_minutes"
    private const val KEY_SHORT_BREAK_MINUTES = "short_break_minutes"
    private const val KEY_LONG_BREAK_MINUTES = "long_break_minutes"
    private const val KEY_CYCLES = "cycles_before_long_break"
    private const val KEY_AUTO_START_FOCUS = "auto_start_focus"
    private const val KEY_SOUND_ENABLED = "sound_enabled"
    private const val KEY_VIBRATION_ENABLED = "vibration_enabled"
    private const val KEY_APPS = "suspended_apps"
    private const val KEY_GROUPS = "suspended_groups"
    private const val KEY_RESTRICTIONS = "focus_restrictions"

    private const val KEY_PHASE = "phase"
    private const val KEY_PHASE_START_RTC = "phase_start_rtc"
    private const val KEY_PHASE_START_ELAPSED = "phase_start_elapsed"
    private const val KEY_PHASE_ACCUMULATED = "phase_accumulated"
    private const val KEY_PHASE_LAST_ELAPSED = "phase_last_elapsed"
    private const val KEY_PHASE_DURATION = "phase_duration"
    private const val KEY_PHASE_BOOT_COUNT = "phase_boot_count"
    private const val KEY_PAUSED_REMAINING = "paused_remaining"
    private const val KEY_PAUSE_RELEASES = "pause_releases"
    private const val KEY_COMPLETED_FOCUS = "completed_focus"
    private const val KEY_ACTIVE_SUSPENSION = "active_suspension"
    private const val KEY_ACTIVE_RESTRICTIONS = "active_restrictions"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFocusMinutes(context: Context) = prefs(context)
        .getInt(KEY_FOCUS_MINUTES, FOCUS_DEFAULT_MINUTES).coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES)

    fun setFocusMinutes(context: Context, minutes: Int) = prefs(context).edit {
        putInt(KEY_FOCUS_MINUTES, minutes.coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES))
    }

    fun getShortBreakMinutes(context: Context) = prefs(context)
        .getInt(KEY_SHORT_BREAK_MINUTES, SHORT_BREAK_DEFAULT_MINUTES)
        .coerceIn(SHORT_BREAK_MIN_MINUTES, SHORT_BREAK_MAX_MINUTES)

    fun setShortBreakMinutes(context: Context, minutes: Int) = prefs(context).edit {
        putInt(KEY_SHORT_BREAK_MINUTES, minutes.coerceIn(SHORT_BREAK_MIN_MINUTES, SHORT_BREAK_MAX_MINUTES))
    }

    fun getLongBreakMinutes(context: Context) = prefs(context)
        .getInt(KEY_LONG_BREAK_MINUTES, LONG_BREAK_DEFAULT_MINUTES)
        .coerceIn(LONG_BREAK_MIN_MINUTES, LONG_BREAK_MAX_MINUTES)

    fun setLongBreakMinutes(context: Context, minutes: Int) = prefs(context).edit {
        putInt(KEY_LONG_BREAK_MINUTES, minutes.coerceIn(LONG_BREAK_MIN_MINUTES, LONG_BREAK_MAX_MINUTES))
    }

    fun getCyclesBeforeLongBreak(context: Context) = prefs(context)
        .getInt(KEY_CYCLES, CYCLES_DEFAULT).coerceIn(CYCLES_MIN, CYCLES_MAX)

    fun setCyclesBeforeLongBreak(context: Context, cycles: Int) {
        prefs(context).edit { putInt(KEY_CYCLES, cycles.coerceIn(CYCLES_MIN, CYCLES_MAX)) }
        FocusNotifier.showStatus(context)
    }

    fun isAutoStartFocus(context: Context) = prefs(context).getBoolean(KEY_AUTO_START_FOCUS, false)

    fun setAutoStartFocus(context: Context, enabled: Boolean) =
        prefs(context).edit { putBoolean(KEY_AUTO_START_FOCUS, enabled) }

    fun isSoundEnabled(context: Context) = prefs(context).getBoolean(KEY_SOUND_ENABLED, true)

    fun isVibrationEnabled(context: Context) = prefs(context).getBoolean(KEY_VIBRATION_ENABLED, true)

    fun setVibrationEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit { putBoolean(KEY_VIBRATION_ENABLED, enabled) }

    fun setSoundEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit { putBoolean(KEY_SOUND_ENABLED, enabled) }

    fun getApps(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_APPS, emptySet()) ?: emptySet()

    fun setApps(context: Context, packages: Set<String>) {
        prefs(context).edit { putStringSet(KEY_APPS, packages) }
        if (isEnforcing(context)) {
            applySuspension(context, enforce = true)
            FocusNotifier.showStatus(context)
        }
    }

    fun getGroupIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_GROUPS, emptySet()) ?: emptySet()

    fun setGroupIds(context: Context, groupIds: Set<String>) {
        prefs(context).edit { putStringSet(KEY_GROUPS, groupIds) }
        if (isEnforcing(context)) {
            applySuspension(context, enforce = true)
            FocusNotifier.showStatus(context)
        }
    }

    fun getAllTargetApps(context: Context): Set<String> {
        val individual = getApps(context)
        val groupIds = getGroupIds(context)
        val fromGroups = if (groupIds.isEmpty()) emptySet() else {
            AppGroupRepository.getGroups().filter { it.id in groupIds }.flatMap { it.packageNames }.toSet()
        }
        return individual + fromGroups
    }

    fun getFocusRestrictions(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_RESTRICTIONS, emptySet()) ?: emptySet()

    fun setFocusRestrictions(context: Context, restrictions: Set<String>) {
        prefs(context).edit { putStringSet(KEY_RESTRICTIONS, restrictions) }
        if (isEnforcing(context)) {
            applyRestrictions(context, enforce = true)
        }
    }

    fun getActiveRestrictions(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ACTIVE_RESTRICTIONS, emptySet()) ?: emptySet()

    fun isActive(context: Context) = currentPhase(context) != null

    private fun currentPhase(context: Context): Phase? = prefs(context).getString(KEY_PHASE, null)
        ?.let { runCatching { Phase.valueOf(it) }.getOrNull() }

    private fun isPaused(context: Context) = prefs(context).contains(KEY_PAUSED_REMAINING)

    private fun isTicking(context: Context): Boolean {
        val phase = currentPhase(context) ?: return false
        return phase != Phase.WAITING && !isPaused(context)
    }

    private fun isReleasedPause(context: Context) = prefs(context).getBoolean(KEY_PAUSE_RELEASES, false)

    private fun isEnforcing(context: Context) =
        currentPhase(context) == Phase.FOCUS && !(isPaused(context) && isReleasedPause(context))

    fun getStatus(context: Context): Status? {
        val phase = currentPhase(context) ?: return null
        val p = prefs(context)
        val paused = isPaused(context)
        return Status(
            phase = phase,
            paused = paused,
            releasedApps = paused && isReleasedPause(context),
            remainingMillis = when {
                phase == Phase.WAITING -> 0L
                paused -> p.getLong(KEY_PAUSED_REMAINING, 0L)
                else -> remainingMillis(context).coerceAtLeast(0L)
            },
            phaseDurationMillis = p.getLong(KEY_PHASE_DURATION, 0L),
            completedFocus = p.getInt(KEY_COMPLETED_FOCUS, 0),
            cyclesBeforeLongBreak = getCyclesBeforeLongBreak(context)
        )
    }

    /** What was actually suspended — releasing acts on this, since the configured list may have changed. */
    fun getActiveSuspension(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ACTIVE_SUSPENSION, emptySet()) ?: emptySet()

    fun isHolding(context: Context, pkg: String) = pkg in getActiveSuspension(context)

    fun startFocus(context: Context) {
        if (!isActive(context)) prefs(context).edit { putInt(KEY_COMPLETED_FOCUS, 0) }
        grantNotificationPermission(context)
        enterPhase(context, Phase.FOCUS)
    }

    fun skipBreak(context: Context) {
        val phase = currentPhase(context)
        if (phase != Phase.SHORT_BREAK && phase != Phase.LONG_BREAK) return
        if (phase == Phase.LONG_BREAK) prefs(context).edit { putInt(KEY_COMPLETED_FOCUS, 0) }
        enterPhase(context, Phase.FOCUS)
    }

    /** With [releaseApps] the apps come back too, so callers gate that one behind the recovery code. */
    fun pause(context: Context, releaseApps: Boolean) {
        if (!isTicking(context)) return
        prefs(context).edit {
            putLong(KEY_PAUSED_REMAINING, remainingMillis(context).coerceAtLeast(0L))
            putBoolean(KEY_PAUSE_RELEASES, releaseApps)
        }
        sync(context)
    }

    fun resume(context: Context) {
        val p = prefs(context)
        if (!p.contains(KEY_PAUSED_REMAINING)) return
        val remaining = p.getLong(KEY_PAUSED_REMAINING, 0L)
        val elapsedSoFar = (p.getLong(KEY_PHASE_DURATION, 0L) - remaining).coerceAtLeast(0L)
        // Re-anchor monotonic tracking so the phase ends `remaining` from now.
        p.edit {
            remove(KEY_PAUSED_REMAINING)
            remove(KEY_PAUSE_RELEASES)
            putLong(KEY_PHASE_ACCUMULATED, elapsedSoFar)
            putLong(KEY_PHASE_LAST_ELAPSED, SystemClock.elapsedRealtime())
            putInt(KEY_PHASE_BOOT_COUNT, bootCount(context))
        }
        sync(context)
    }

    /** Outside [Phase.WAITING] this loosens the session, so callers gate it behind the recovery code. */
    fun stop(context: Context) {
        prefs(context).edit {
            remove(KEY_PHASE)
            remove(KEY_PHASE_START_RTC)
            remove(KEY_PHASE_START_ELAPSED)
            remove(KEY_PHASE_ACCUMULATED)
            remove(KEY_PHASE_LAST_ELAPSED)
            remove(KEY_PHASE_DURATION)
            remove(KEY_PHASE_BOOT_COUNT)
            remove(KEY_PAUSED_REMAINING)
            remove(KEY_PAUSE_RELEASES)
            remove(KEY_COMPLETED_FOCUS)
        }
        releaseSuspension(context)
        releaseRestrictions(context)
        cancelAlarm(context)
        FocusNotifier.cancel(context)
        FocusModeTileService.requestUpdate(context)
    }

    /** Advances a phase that ran out (with the alert), then re-applies suspension, alarm and notification. */
    fun sync(context: Context) {
        val ctx = context.applicationContext
        var phase = currentPhase(ctx) ?: run {
            if (getActiveSuspension(ctx).isNotEmpty()) releaseSuspension(ctx)
            if (getActiveRestrictions(ctx).isNotEmpty()) releaseRestrictions(ctx)
            return
        }

        if (isTicking(ctx) && remainingMillis(ctx) <= 0L) {
            val finished = phase
            phase = nextPhase(ctx, finished)
            Timber.d("Focus mode: $finished ran out, moving to $phase")
            startPhase(ctx, phase)
            FocusNotifier.alertPhaseEnded(ctx)
        }

        applyState(ctx)
    }

    fun syncIfDue(context: Context) {
        if (isTicking(context) && remainingMillis(context) <= 0L) sync(context)
    }

    private fun enterPhase(context: Context, phase: Phase) {
        val ctx = context.applicationContext
        startPhase(ctx, phase)
        applyState(ctx)
    }

    private fun applyState(context: Context) {
        applySuspension(context, enforce = isEnforcing(context))
        applyRestrictions(context, enforce = isEnforcing(context))
        scheduleAlarm(context)
        FocusNotifier.showStatus(context)
        FocusModeTileService.requestUpdate(context)
    }

    private fun nextPhase(context: Context, finished: Phase): Phase {
        val completed = prefs(context).getInt(KEY_COMPLETED_FOCUS, 0)
        val (next, newCompleted) = FocusCycle.next(
            finished = finished,
            completedFocus = completed,
            cyclesBeforeLongBreak = getCyclesBeforeLongBreak(context),
            autoStartFocus = isAutoStartFocus(context)
        )
        prefs(context).edit { putInt(KEY_COMPLETED_FOCUS, newCompleted) }
        return next
    }

    private fun startPhase(context: Context, phase: Phase) {
        val minutes = when (phase) {
            Phase.FOCUS -> getFocusMinutes(context)
            Phase.SHORT_BREAK -> getShortBreakMinutes(context)
            Phase.LONG_BREAK -> getLongBreakMinutes(context)
            Phase.WAITING -> 0
        }
        prefs(context).edit {
            remove(KEY_PAUSED_REMAINING)
            remove(KEY_PAUSE_RELEASES)
            putString(KEY_PHASE, phase.name)
            putLong(KEY_PHASE_ACCUMULATED, 0L)
            putLong(KEY_PHASE_LAST_ELAPSED, SystemClock.elapsedRealtime())
            putLong(KEY_PHASE_DURATION, minutes * 60_000L)
            putInt(KEY_PHASE_BOOT_COUNT, bootCount(context))
        }
    }

    // Accumulate monotonic uptime only; never trust the editable wall clock across reboots.
    private fun remainingMillis(context: Context): Long {
        val p = prefs(context)
        val duration = p.getLong(KEY_PHASE_DURATION, 0L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val currentBoot = bootCount(context)
        val savedBoot = p.getInt(KEY_PHASE_BOOT_COUNT, -1)

        val accumulated = p.getLong(KEY_PHASE_ACCUMULATED, 0L).coerceAtLeast(0L)
        val lastElapsed = if (p.contains(KEY_PHASE_LAST_ELAPSED)) {
            p.getLong(KEY_PHASE_LAST_ELAPSED, nowElapsed)
        } else {
            p.getLong(KEY_PHASE_START_ELAPSED, nowElapsed)
        }

        val sameBoot = savedBoot == currentBoot && nowElapsed >= lastElapsed
        val diff = if (sameBoot) nowElapsed - lastElapsed else nowElapsed
        val updatedAccumulated = accumulated + diff

        p.edit {
            putLong(KEY_PHASE_ACCUMULATED, updatedAccumulated)
            putLong(KEY_PHASE_LAST_ELAPSED, nowElapsed)
            putInt(KEY_PHASE_BOOT_COUNT, currentBoot)
        }
        return duration - updatedAccumulated
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    // An app already suspended by something untracked (e.g. the user) is left unclaimed, so ending focus won't release it.
    private fun applySuspension(context: Context, enforce: Boolean) {
        if (!enforce) {
            releaseSuspension(context)
            return
        }

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return

        val targets = getAllTargetApps(context)
        val claimed = getActiveSuspension(context)

        val dropped = claimed - targets
        if (dropped.isNotEmpty()) release(context, dropped)

        val toClaim = targets.filter { pkg ->
            pkg in claimed || !DeviceAdmin.isPackageSuspended(pkg) || isTrackedElsewhere(context, pkg)
        }
        val failed = if (toClaim.isEmpty()) emptyArray()
        else dpm.setPackagesSuspended(admin, toClaim.toTypedArray(), true)

        val nowClaimed = toClaim.toSet() - failed.toSet()
        if (nowClaimed.isNotEmpty()) {
            AppRepository.invalidateCache()
        }
        nowClaimed.forEach { pkg ->
            SuspensionLogRepository.log(context, pkg, SuspensionReason.FOCUS_MODE)
        }
        prefs(context).edit { putStringSet(KEY_ACTIVE_SUSPENSION, nowClaimed) }
        if (failed.isNotEmpty()) Timber.w("Focus mode: could not suspend ${failed.joinToString()}")
    }

    private fun releaseSuspension(context: Context) {
        val claimed = getActiveSuspension(context)
        prefs(context).edit { remove(KEY_ACTIVE_SUSPENSION) }
        if (claimed.isNotEmpty()) release(context, claimed)
    }

    private fun applyRestrictions(context: Context, enforce: Boolean) {
        if (!enforce) {
            releaseRestrictions(context)
            return
        }

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isDeviceOwnerApp(admin.packageName)) return

        val configured = getFocusRestrictions(context)
        val claimed = getActiveRestrictions(context)

        // Clear restrictions that were deselected while the session was running,
        // unless they have since been marked permanent.
        val dropped = claimed - configured
        if (dropped.isNotEmpty()) {
            dropped.forEach { key ->
                if (!PermanentRestrictionsManager.isDpcPermanent(context, key)) {
                    runCatching { dpm.clearUserRestriction(admin, key) }
                }
            }
        }

        val currentDpmRestrictions = dpm.getUserRestrictions(admin)
        val newlyClaimed = mutableSetOf<String>()

        configured.forEach { key ->
            if (key in claimed) {
                // Already managed by our active session
            } else if (!currentDpmRestrictions.containsKey(key)) {
                // Not previously set in system -> apply and claim it so we can revert it later
                try {
                    dpm.addUserRestriction(admin, key)
                    newlyClaimed.add(key)
                } catch (e: Exception) {
                    Timber.w(e, "Focus mode: could not add user restriction $key")
                }
            }
        }

        val nowClaimed = (claimed - dropped) + newlyClaimed
        prefs(context).edit { putStringSet(KEY_ACTIVE_RESTRICTIONS, nowClaimed) }
    }

    private fun releaseRestrictions(context: Context) {
        val claimed = getActiveRestrictions(context)
        prefs(context).edit { remove(KEY_ACTIVE_RESTRICTIONS) }
        if (claimed.isEmpty()) return

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isDeviceOwnerApp(admin.packageName)) return

        claimed.forEach { key ->
            if (!PermanentRestrictionsManager.isDpcPermanent(context, key)) {
                runCatching { dpm.clearUserRestriction(admin, key) }
                    .onFailure { Timber.w(it, "Focus mode: could not clear user restriction $key") }
            }
        }
    }

    /** Removes [restrictionKey] from Focus Mode's claimed set so ending focus will not clear it. */
    fun releaseClaimedRestriction(context: Context, restrictionKey: String) {
        val claimed = getActiveRestrictions(context)
        if (restrictionKey in claimed) {
            prefs(context).edit { putStringSet(KEY_ACTIVE_RESTRICTIONS, claimed - restrictionKey) }
        }
    }

    // Leaves out what an impulse block or visual blocking still holds; their own timers lift those.
    private fun release(context: Context, packages: Set<String>) {
        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return
        val releasable = packages.filterNot { isTrackedElsewhere(context, it) }
        if (releasable.isNotEmpty()) {
            dpm.setPackagesSuspended(admin, releasable.toTypedArray(), false)
            AppRepository.invalidateCache()
        }
    }

    private fun isTrackedElsewhere(context: Context, pkg: String) =
        pkg in SecurityManager.getActiveImpulseSuspension(context) ||
            VisualBlockingSuspensionTracker(context).isSuspended(pkg) ||
            BlockedWordsSuspensionTracker(context).isSuspended(pkg) ||
            TrustedAppsPause.isHolding(context, pkg) ||
            AppRepository.isManuallySuspended(pkg)

    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, FocusReceiver::class.java).setAction(FocusReceiver.ACTION_PHASE_END),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun scheduleAlarm(context: Context) {
        if (!isTicking(context)) {
            cancelAlarm(context)
            return
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = SystemClock.elapsedRealtime() + remainingMillis(context).coerceAtLeast(0L)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, alarmIntent(context))
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, alarmIntent(context))
        }
    }

    private fun cancelAlarm(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
    }

    // Resetting to the default policy after granting keeps the permission granted but still revocable.
    private fun grantNotificationPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val dpm = DeviceAdmin.policyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        runCatching {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                return
            }
            listOf(
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
            ).forEach { state ->
                dpm.setPermissionGrantState(
                    DeviceAdmin.component, context.packageName, Manifest.permission.POST_NOTIFICATIONS, state
                )
            }
        }.onFailure { Timber.w(it, "Focus mode: could not grant notification permission") }
    }
}

object FocusCycle {
    fun next(
        finished: FocusMode.Phase,
        completedFocus: Int,
        cyclesBeforeLongBreak: Int,
        autoStartFocus: Boolean
    ): Pair<FocusMode.Phase, Int> = when (finished) {
        FocusMode.Phase.FOCUS -> {
            val completed = completedFocus + 1
            if (completed >= cyclesBeforeLongBreak) FocusMode.Phase.LONG_BREAK to completed
            else FocusMode.Phase.SHORT_BREAK to completed
        }
        FocusMode.Phase.SHORT_BREAK ->
            (if (autoStartFocus) FocusMode.Phase.FOCUS else FocusMode.Phase.WAITING) to completedFocus
        FocusMode.Phase.LONG_BREAK ->
            (if (autoStartFocus) FocusMode.Phase.FOCUS else FocusMode.Phase.WAITING) to 0
        FocusMode.Phase.WAITING -> FocusMode.Phase.WAITING to completedFocus
    }
}
