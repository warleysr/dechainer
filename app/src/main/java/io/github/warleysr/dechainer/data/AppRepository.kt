package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.RestrictionEntry
import android.content.RestrictionsManager
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.core.content.edit
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.models.AppItem
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.models.TimeLimit
import io.github.warleysr.dechainer.models.TimeWindows
import java.util.concurrent.TimeUnit

object AppRepository {
    private const val HIDDEN_APPS_PREFS = "hidden_apps_prefs"
    private const val KEY_HIDDEN_PACKAGES = "hidden_packages"
    private const val UPDATE_BLOCKED_APPS_PREFS = "update_blocked_apps_prefs"
    private const val KEY_UPDATE_BLOCKED_PACKAGES = "update_blocked_packages"
    private const val MANUAL_SUSPENSIONS_PREFS = "manual_suspensions_prefs"

    private val context get() = DechainerApplication.getInstance()
    private val packageManager get() = context.packageManager
    private val dpm get() = DeviceAdmin.policyManager
    private val adminName get() = DeviceAdmin.component

    private val hiddenAppsPrefs
        get() = context.getSharedPreferences(HIDDEN_APPS_PREFS, Context.MODE_PRIVATE)

    private val updateBlockedAppsPrefs
        get() = context.getSharedPreferences(UPDATE_BLOCKED_APPS_PREFS, Context.MODE_PRIVATE)

    private val manualSuspensionsPrefs
        get() = context.getSharedPreferences(MANUAL_SUSPENSIONS_PREFS, Context.MODE_PRIVATE)

    private val dailyLimitsPrefs
        get() = context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE)

    private val weeklyLimitsPrefs
        get() = context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)

    private val dailySessionLimitsPrefs
        get() = context.getSharedPreferences(AppSessionLimits.PREFS_NAME, Context.MODE_PRIVATE)

    private val weeklySessionLimitsPrefs
        get() = context.getSharedPreferences(AppSessionLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)

    private val dailyTimeWindowsPrefs
        get() = context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE)

    private val weeklyTimeWindowsPrefs
        get() = context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)

    private val backgroundMediaPrefs
        get() = context.getSharedPreferences(AppBackgroundMediaSettings.PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cachedApps: List<AppItem>? = null
    private val cacheLock = Any()

    fun getApps(forceRefresh: Boolean = false): List<AppItem> {
        if (!forceRefresh) {
            cachedApps?.let { return it }
        }
        synchronized(cacheLock) {
            if (!forceRefresh) {
                cachedApps?.let { return it }
            }
            val fresh = loadAppsFromSystem()
            cachedApps = fresh
            return fresh
        }
    }

    private fun loadAppsFromSystem(): List<AppItem> {
        val limitsPrefs = dailyLimitsPrefs
        val weeklyPrefs = weeklyLimitsPrefs
        val sessionLimitsPrefs = dailySessionLimitsPrefs
        val weeklySessionPrefs = weeklySessionLimitsPrefs
        val reopenPrefs = context.getSharedPreferences("reopen_times", Context.MODE_PRIVATE)
        val ratingsPrefs = context.getSharedPreferences("app_ratings", Context.MODE_PRIVATE)
        val dailyWindowsPrefs = dailyTimeWindowsPrefs
        val weeklyWindowsPrefs = weeklyTimeWindowsPrefs
        val bgMediaPrefs = backgroundMediaPrefs

        val installedApps = packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)

        return installedApps.asSequence()
            .filter { it.packageName != context.packageName }
            .map { appInfo ->
                val packageName = appInfo.packageName
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

                val dpmHidden = try { dpm.isApplicationHidden(adminName, packageName) } catch (_: Exception) { false }
                val isQuickHidden = dpmHidden && HiddenAppsManager.isClaimed(context, packageName) && !isAppBlocked(packageName)
                val isHidden = isAppBlocked(packageName) || (dpmHidden && !isQuickHidden)
                val isUninstallBlocked = try { dpm.isUninstallBlocked(adminName, packageName) } catch (_: Exception) { false }
                val isUpdateBlocked = isUpdateBlocked(packageName)
                val isSuspended = try { dpm.isPackageSuspended(adminName, packageName) } catch (_: Exception) { false }

                AppItem(
                    name = appInfo.loadLabel(packageManager).toString(),
                    packageName = packageName,
                    icon = appInfo.loadIcon(packageManager),
                    isSystem = isSystem,
                    isHidden = isHidden,
                    isUninstallBlocked = isUninstallBlocked,
                    isUpdateBlocked = isUpdateBlocked,
                    timeLimit = AppTimeLimits.read(limitsPrefs, weeklyPrefs, packageName),
                    reopeningSeconds = reopenPrefs.getInt(packageName, 0),
                    timeWindows = AppTimeWindows.read(dailyWindowsPrefs, weeklyWindowsPrefs, packageName),
                    isSuspended = isSuspended,
                    hasExplicitContent = ratingsPrefs.getBoolean(packageName, false),
                    isQuickHidden = isQuickHidden,
                    trackBackgroundMedia = AppBackgroundMediaSettings.isEnabled(bgMediaPrefs, packageName),
                    sessionLimit = AppSessionLimits.read(sessionLimitsPrefs, weeklySessionPrefs, packageName)
                )
            }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    fun invalidateCache() {
        synchronized(cacheLock) {
            cachedApps = null
        }
    }

    private fun updateCachedApp(packageName: String, transform: (AppItem) -> AppItem) {
        synchronized(cacheLock) {
            cachedApps = cachedApps?.map { if (it.packageName == packageName) transform(it) else it }
        }
    }

    fun isAppBlocked(packageName: String): Boolean =
        hiddenAppsPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet())
            ?.contains(packageName) == true

    fun setAppHidden(packageName: String, hidden: Boolean) {
        if (!hidden && HiddenAppsManager.shouldRemainHidden(context, packageName)) {
            // Unblocking a restricted app while Hide Apps is active: lift the permanent/recovery-gated
            // block and transfer ownership to Hide Apps so it stays hidden until Hide Apps is turned off.
            hiddenAppsPrefs.edit {
                putStringSet(
                    KEY_HIDDEN_PACKAGES,
                    (hiddenAppsPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()) - packageName
                )
            }
            HiddenAppsManager.claimPackage(context, packageName)
            updateCachedApp(packageName) { it.copy(isHidden = false, isQuickHidden = true) }
            return
        }

        var success = dpm.setApplicationHidden(adminName, packageName, hidden)
        if (!success && hidden) {
            // In Android 14+, DevicePolicyEngine may retain an old 'true' entry if the app
            // was uninstalled while hidden. Toggling false -> true forces the engine
            // to re-apply the policy to PackageManagerService.
            dpm.setApplicationHidden(adminName, packageName, false)
            success = dpm.setApplicationHidden(adminName, packageName, true)
            Log.d("DechainerPolicyUpdate", "setApplicationHidden retry after reset: package=$packageName accepted=$success")
        }
        // `success` reflects the real PackageManager state at the time of the call
        // (DevicePolicyManagerService double-checks isApplicationHidden() before
        // returning). Only persist the new state locally when it's true - otherwise
        // the cache/prefs would drift from reality and invert the next toggle.
        Log.d("DechainerPolicyUpdate", "setApplicationHidden request: package=$packageName hidden=$hidden accepted=$success")
        if (!success) {
            invalidateCache()
            return
        }

        if (hidden) {
            HiddenAppsManager.releaseClaimOnly(context, packageName)
        }
        updateCachedApp(packageName) { it.copy(isHidden = hidden, isQuickHidden = false) }

        hiddenAppsPrefs.edit {
            if (hidden) {
                putStringSet(
                    KEY_HIDDEN_PACKAGES,
                    (hiddenAppsPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()) + packageName
                )
            } else {
                putStringSet(
                    KEY_HIDDEN_PACKAGES,
                    (hiddenAppsPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()) - packageName
                )
            }
        }
    }

    fun reapplyHiddenIfNeeded(packageName: String) {
        if (!DeviceOwnerRepository.isDeviceOwner()) return
        val wasBlocked = isAppBlocked(packageName)
        val shouldQuickHide = !wasBlocked && HiddenAppsManager.shouldRemainHidden(context, packageName)
        Log.d("DechainerPolicyUpdate", "reapplyHiddenIfNeeded: package=$packageName wasBlocked=$wasBlocked shouldQuickHide=$shouldQuickHide")
        if (!wasBlocked && !shouldQuickHide) return

        var success = try {
            dpm.setApplicationHidden(adminName, packageName, true)
        } catch (_: SecurityException) {
            invalidateCache()
            return
        }
        if (!success) {
            Log.d("DechainerPolicyUpdate", "reapplyHiddenIfNeeded: retrying with DPC reset false -> true for $packageName")
            success = try {
                dpm.setApplicationHidden(adminName, packageName, false)
                dpm.setApplicationHidden(adminName, packageName, true)
            } catch (_: SecurityException) {
                invalidateCache()
                return
            }
        }
        Log.d("DechainerPolicyUpdate", "reapplyHiddenIfNeeded request: package=$packageName accepted=$success")
        if (success) {
            if (shouldQuickHide) {
                HiddenAppsManager.claimPackage(context, packageName)
                updateCachedApp(packageName) { it.copy(isQuickHidden = true) }
            } else {
                updateCachedApp(packageName) { it.copy(isHidden = true, isQuickHidden = false) }
            }
        } else {
            invalidateCache()
        }
    }

    fun getApp(packageName: String): AppItem? {
        return getApps().firstOrNull { it.packageName == packageName }
    }

    fun setAppSuspended(packageName: String, suspended: Boolean) {
        setManualSuspension(packageName, suspended)
        dpm.setPackagesSuspended(adminName, arrayOf(packageName), suspended)
        if (!suspended) {
            VisualBlockingSuspensionTracker(context).endSuspension(packageName)
            BlockedWordsSuspensionTracker(context).endSuspension(packageName)
        }
        updateCachedApp(packageName) { it.copy(isSuspended = suspended) }
        if (suspended) {
            SuspensionLogRepository.log(context, packageName, SuspensionReason.MANUAL)
        }
    }

    fun setManualSuspension(packageName: String, suspended: Boolean) {
        manualSuspensionsPrefs.edit {
            putBoolean(packageName, suspended)
        }
    }

    fun isManuallyControlled(packageName: String): Boolean {
        return manualSuspensionsPrefs.contains(packageName)
    }

    fun isManuallyUnsuspended(packageName: String): Boolean {
        return manualSuspensionsPrefs.contains(packageName) && !manualSuspensionsPrefs.getBoolean(packageName, false)
    }

    fun isManuallySuspended(packageName: String): Boolean {
        return manualSuspensionsPrefs.contains(packageName) && manualSuspensionsPrefs.getBoolean(packageName, false)
    }

    fun shouldBlockSuspension(packageName: String, reason: SuspensionReason?): Boolean {
        return reason?.isInstallationBlock == true && isManuallyUnsuspended(packageName)
    }

    fun clearManualSuspension(packageName: String) {
        manualSuspensionsPrefs.edit {
            remove(packageName)
        }
    }

    fun setUninstallBlocked(packageName: String, block: Boolean) {
        dpm.setUninstallBlocked(adminName, packageName, block)
        updateCachedApp(packageName) { it.copy(isUninstallBlocked = block) }
    }

    fun isUpdateBlocked(packageName: String): Boolean =
        updateBlockedAppsPrefs.getStringSet(KEY_UPDATE_BLOCKED_PACKAGES, emptySet())
            ?.contains(packageName) == true

    fun setUpdateBlocked(packageName: String, block: Boolean) {
        val current = updateBlockedAppsPrefs.getStringSet(KEY_UPDATE_BLOCKED_PACKAGES, emptySet()) ?: emptySet()
        val updated = if (block) current + packageName else current - packageName
        updateBlockedAppsPrefs.edit {
            putStringSet(KEY_UPDATE_BLOCKED_PACKAGES, updated)
        }
        updateCachedApp(packageName) { it.copy(isUpdateBlocked = block) }
    }

    fun setAppTimeLimit(packageName: String, limit: TimeLimit) {
        AppTimeLimits.write(dailyLimitsPrefs, weeklyLimitsPrefs, packageName, limit)
        updateCachedApp(packageName) { it.copy(timeLimit = limit) }
    }

    fun setAppSessionLimit(packageName: String, sessionLimit: SessionLimit) {
        AppSessionLimits.write(dailySessionLimitsPrefs, weeklySessionLimitsPrefs, packageName, sessionLimit)
        updateCachedApp(packageName) { it.copy(sessionLimit = sessionLimit) }
    }

    fun setAppTrackBackgroundMedia(packageName: String, enabled: Boolean) {
        AppBackgroundMediaSettings.setEnabled(backgroundMediaPrefs, packageName, enabled)
        updateCachedApp(packageName) { it.copy(trackBackgroundMedia = enabled) }
    }

    fun getAppTimeLimits(): Map<String, TimeLimit> = AppTimeLimits.readAll(dailyLimitsPrefs, weeklyLimitsPrefs)

    fun getAppUsage(packageName: String, inMinutes: Boolean = false): Long {
        val used = DechainerAccessibilityService.getAppUsageMillis(context, packageName)
        return if (inMinutes) TimeUnit.MILLISECONDS.toMinutes(used) else used
    }

    fun setAppReopenTime(packageName: String, seconds: Int) {
        context.getSharedPreferences("reopen_times", Context.MODE_PRIVATE).edit {
            if (seconds > 0) putInt(packageName, seconds) else remove(packageName)
        }
        updateCachedApp(packageName) { it.copy(reopeningSeconds = seconds) }
    }

    fun getAppReopenTime(packageName: String): Int {
        return context.getSharedPreferences("reopen_times", Context.MODE_PRIVATE).getInt(packageName, 0)
    }

    fun setAppTimeWindows(packageName: String, windows: TimeWindows) {
        AppTimeWindows.write(dailyTimeWindowsPrefs, weeklyTimeWindowsPrefs, packageName, windows)
        updateCachedApp(packageName) { it.copy(timeWindows = windows) }
    }

    fun getApplicationRestrictions(packageName: String): Bundle {
        return dpm.getApplicationRestrictions(adminName, packageName)
    }

    fun setApplicationRestrictions(packageName: String, restrictions: Bundle, merge: Boolean = false) {
        val finalBundle = if (merge) {
            val current = dpm.getApplicationRestrictions(adminName, packageName)
            current.putAll(restrictions)
            current
        } else {
            restrictions
        }
        dpm.setApplicationRestrictions(adminName, packageName, finalBundle)
    }

    fun getAvailableRestrictions(packageName: String): List<RestrictionEntry> {
        val rm = context.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager

        try {
            val appInfo = context.packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            if (appInfo.metaData == null) return emptyList()
        } catch (_: PackageManager.NameNotFoundException) {
            return emptyList()
        }

        val restrictions = rm.getManifestRestrictions(packageName)
        return restrictions?.toList() ?: emptyList()
    }
}
