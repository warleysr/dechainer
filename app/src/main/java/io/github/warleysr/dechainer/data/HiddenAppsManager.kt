package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import io.github.warleysr.dechainer.notifications.HiddenAppsNotifier

/**
 * Manages the "Hide Apps" feature (e.g. hiding banking apps via DPC) without requiring a recovery
 * code or biometrics to toggle.
 *
 * Restriction precedence:
 * - Apps blocked manually via [AppRepository.setAppHidden] (or already hidden in DPC by another
 *   source before this feature ran) are NEVER claimed by this manager and are NEVER unhidden when
 *   hiding is turned off or when an app is removed from the list.
 * - Apps suspended manually or automatically (Focus Mode, Impulse Lock, Visual Blocking, browser /
 *   torrent / 18+ rules, etc.) are NEVER unsuspended by this manager — DPC suspension is untouched.
 */
object HiddenAppsManager {

    private const val PREFS_NAME = "quick_hidden_apps_prefs"
    private const val KEY_SELECTED_PACKAGES = "selected_packages"
    private const val KEY_HIDING_ACTIVE = "hiding_active"
    private const val KEY_CLAIMED_PACKAGES = "claimed_packages"

    private const val TAG = "HiddenAppsManager"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSelectedPackages(context: Context): Set<String> {
        val selfPkg = context.packageName
        return prefs(context)
            .getStringSet(KEY_SELECTED_PACKAGES, emptySet())
            .orEmpty()
            .filterTo(mutableSetOf()) { it != selfPkg }
    }

    fun isHidingActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HIDING_ACTIVE, false)

    fun getClaimedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_CLAIMED_PACKAGES, emptySet()).orEmpty().toSet()

    fun isClaimed(context: Context, packageName: String): Boolean =
        packageName in getClaimedPackages(context)

    /**
     * Returns true if [packageName] should stay hidden in DPC because Hide Apps is active and
     * includes it (used when a manual block is lifted so Hide Apps can take over without
     * exposing the app prematurely).
     */
    fun shouldRemainHidden(context: Context, packageName: String): Boolean =
        isHidingActive(context) && packageName in getSelectedPackages(context)

    /** Marks [packageName] as claimed by Hide Apps (e.g. after a manual block is lifted). */
    fun claimPackage(context: Context, packageName: String) {
        if (packageName == context.packageName) return
        val updated = getClaimedPackages(context) + packageName
        prefs(context).edit { putStringSet(KEY_CLAIMED_PACKAGES, updated) }
    }

    /**
     * Releases ownership of [packageName] without unhiding it in DPC (e.g. when the user
     * explicitly blocks the app in AppsTab, transferring ownership to [AppRepository]).
     */
    fun releaseClaimOnly(context: Context, packageName: String) {
        val current = getClaimedPackages(context)
        if (packageName !in current) return
        prefs(context).edit { putStringSet(KEY_CLAIMED_PACKAGES, current - packageName) }
    }

    fun setSelectedPackages(context: Context, packages: Set<String>) {
        val sanitized = packages.filterTo(mutableSetOf()) { it != context.packageName }
        prefs(context).edit { putStringSet(KEY_SELECTED_PACKAGES, sanitized) }

        if (isHidingActive(context)) {
            if (sanitized.isEmpty()) {
                setHidingActive(context, false)
            } else {
                reconcileActiveHiding(context, sanitized)
                HiddenAppsNotifier.sync(context)
            }
        } else {
            HiddenAppsNotifier.sync(context)
        }
    }

    fun addPackage(context: Context, packageName: String) {
        if (packageName == context.packageName) return
        setSelectedPackages(context, getSelectedPackages(context) + packageName)
    }

    fun removePackage(context: Context, packageName: String) {
        setSelectedPackages(context, getSelectedPackages(context) - packageName)
    }

    /** Toggles hiding on/off and returns the resulting active state. */
    fun toggleHiding(context: Context): Boolean {
        val next = !isHidingActive(context)
        setHidingActive(context, next)
        return isHidingActive(context)
    }

    fun setHidingActive(context: Context, active: Boolean) {
        if (!active) {
            releaseAll(context)
            HiddenAppsNotifier.sync(context)
            return
        }

        val selected = getSelectedPackages(context)
        if (selected.isEmpty()) {
            prefs(context).edit { putBoolean(KEY_HIDING_ACTIVE, false) }
            HiddenAppsNotifier.sync(context)
            return
        }

        prefs(context).edit { putBoolean(KEY_HIDING_ACTIVE, true) }
        reconcileActiveHiding(context, selected)
        HiddenAppsNotifier.sync(context)
    }

    private fun reconcileActiveHiding(context: Context, targets: Set<String>) {
        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return

        val claimed = getClaimedPackages(context)
        var cacheDirty = false

        // Unhide packages that were removed from the list while hiding was active,
        // ONLY if they were claimed by us and are not blocked by AppRepository.
        val dropped = claimed - targets
        if (dropped.isNotEmpty()) {
            dropped.forEach { pkg ->
                if (!AppRepository.isAppBlocked(pkg)) {
                    runCatching { dpm.setApplicationHidden(admin, pkg, false) }
                        .onFailure { Log.w(TAG, "Failed to unhide removed package $pkg", it) }
                    cacheDirty = true
                }
            }
        }

        val nextClaimed = (claimed intersect targets).toMutableSet()

        targets.forEach { pkg ->
            if (AppRepository.isAppBlocked(pkg)) {
                // Blocked apps restriction always prevails; never claim ownership.
                nextClaimed.remove(pkg)
                return@forEach
            }

            if (pkg in nextClaimed) {
                // Already owned by us; ensure it is hidden.
                if (!isDpmHidden(dpm, admin, pkg)) {
                    if (applyDpmHidden(dpm, admin, pkg)) {
                        cacheDirty = true
                    } else {
                        nextClaimed.remove(pkg)
                    }
                }
            } else {
                // If already hidden in DPC by an external/legacy block, leave it unclaimed so
                // unhiding later can NEVER expose a blocked app.
                if (isDpmHidden(dpm, admin, pkg)) {
                    return@forEach
                }
                if (applyDpmHidden(dpm, admin, pkg)) {
                    nextClaimed.add(pkg)
                    cacheDirty = true
                }
            }
        }

        prefs(context).edit { putStringSet(KEY_CLAIMED_PACKAGES, nextClaimed) }
        if (cacheDirty) {
            AppRepository.invalidateCache()
        }
    }

    private fun releaseAll(context: Context) {
        val claimed = getClaimedPackages(context)
        prefs(context).edit {
            putBoolean(KEY_HIDING_ACTIVE, false)
            remove(KEY_CLAIMED_PACKAGES)
        }
        if (claimed.isEmpty()) return

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return

        var cacheDirty = false
        claimed.forEach { pkg ->
            // Never unhide a package that is manually blocked via AppRepository.
            if (AppRepository.isAppBlocked(pkg)) return@forEach

            val ok = runCatching { dpm.setApplicationHidden(admin, pkg, false) }
                .onFailure { Log.w(TAG, "Failed to unhide package $pkg", it) }
                .getOrDefault(false)
            if (ok) cacheDirty = true
        }

        if (cacheDirty) {
            AppRepository.invalidateCache()
        }
    }

    private fun isDpmHidden(dpm: DevicePolicyManager, admin: ComponentName, packageName: String): Boolean =
        try {
            dpm.isApplicationHidden(admin, packageName)
        } catch (_: Exception) {
            false
        }

    private fun applyDpmHidden(dpm: DevicePolicyManager, admin: ComponentName, packageName: String): Boolean {
        return try {
            var success = dpm.setApplicationHidden(admin, packageName, true)
            if (!success) {
                // Android 14+ DevicePolicyEngine workaround (matches AppRepository.setAppHidden).
                // Safe here because callers already verified !isDpmHidden and !isAppBlocked.
                dpm.setApplicationHidden(admin, packageName, false)
                success = dpm.setApplicationHidden(admin, packageName, true)
            }
            success
        } catch (e: Exception) {
            Log.w(TAG, "Failed to hide package $packageName", e)
            false
        }
    }
}
