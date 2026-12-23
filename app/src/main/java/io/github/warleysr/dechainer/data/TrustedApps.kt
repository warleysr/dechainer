package io.github.warleysr.dechainer.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.warleysr.dechainer.activities.TrustedAppsLauncherActivity
import io.github.warleysr.dechainer.models.ColorFilterScope

/**
 * Trusted apps: apps that refuse to run alongside an accessibility service (e.g. banking, payment or
 * work apps), paused automatically on launch by [TrustedAppsPause].
 *
 * This holds the list and the limits on a pause. Anything that loosens protection (adding an app,
 * raising a limit, shortening the cooldown) is gated by the recovery code in the UI, and refused while
 * [PermanentRestrictionsManager.KEY_TRUSTED_APPS] is permanent. Removing an app or tightening a limit
 * is always allowed.
 */
object TrustedApps {

    /**
     * A limit on a pause, with quick presets ([options]) and allowed bounds ([min]..[max]).
     * [higherIsLooser] says which direction weakens protection: a longer pause, return window or more
     * trips, or a shorter cooldown.
     */
    enum class Limit(
        val key: String,
        val options: List<Int>,
        val default: Int,
        val min: Int,
        val max: Int,
        private val higherIsLooser: Boolean
    ) {
        /** The longest a pause can last, in minutes. */
        MAX_PAUSE_MINUTES("max_pause_minutes", listOf(5, 10, 15, 20, 30, 45, 60), 10, 1, 180, true),

        /**
         * Seconds the user can be away from the trusted apps (e.g. to copy an OTP) before protection
         * resumes.
         */
        RETURN_WINDOW_SECONDS("return_window_seconds", listOf(0, 30, 60, 120), 30, 0, 600, true),

        /**
         * How many times per pause the user may leave the trusted apps; the next time ends the pause. There's
         * deliberately no "unlimited": repeated trips would make every pause a window of unfiltered use.
         */
        TRIPS_PER_PAUSE("trips_per_pause", listOf(1, 2, 3, 5), 3, 1, 50, true),

        /** Minutes after a pause ends before another can start, so pauses can't be chained back to back. */
        COOLDOWN_MINUTES("cooldown_minutes", listOf(0, 1, 2, 5), 2, 0, 120, false);

        /** Whether changing from [current] to [new] weakens protection (needs the recovery code). */
        fun isLoosening(new: Int, current: Int): Boolean = if (higherIsLooser) new > current else new < current
    }

    private const val PREFS_NAME = "trusted_apps_prefs"
    private const val KEY_PACKAGES = "packages"
    private const val KEY_LAUNCHER_ENTRY_ENABLED = "launcher_entry_enabled"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isLauncherEntryEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LAUNCHER_ENTRY_ENABLED, false)

    fun setLauncherEntryEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_LAUNCHER_ENTRY_ENABLED, enabled) }
        syncLauncherEntry(context)
    }

    private fun getRawPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_PACKAGES, emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { it != context.packageName }

    /**
     * Packages whose active protections depend on the Accessibility Service (visual blocking,
     * word blocking, screen/activity blocker, time/session/reopening limits, time windows,
     * restricted app groups, per-app color filters, or quarantine).
     *
     * These apps are suspended via Device Owner while a trusted-apps pause temporarily disables
     * the Accessibility Service, so they can never be used unprotected during a pause.
     */
    fun getAccessibilityRestrictedPackages(context: Context): Set<String> {
        val restricted = mutableSetOf<String>()

        // Visual blocking targets: default targets apply when enabled; explicitly saved targets always apply.
        val visualPrefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val visualTargets = if (visualPrefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)) {
            visualPrefs.getStringSet(
                VisualBlockingSettings.KEY_TARGET_PACKAGES,
                VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
            ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        } else {
            visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()).orEmpty()
        }
        restricted.addAll(visualTargets)

        // Active blocked-words targets.
        val blockedWordsPrefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        restricted.addAll(
            blockedWordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()).orEmpty()
        )

        // Screen / activity blocker and passive word blocking rules.
        ScreenBlockerRepository.getRules(context).forEach { rule ->
            if (rule.packageName.isNotBlank()) restricted.add(rule.packageName)
        }

        // Daily and weekly time limits.
        restricted.addAll(
            AppTimeLimits.readAll(
                context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE),
                context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
            ).keys
        )

        // Daily and weekly session limits.
        restricted.addAll(
            AppSessionLimits.readAll(
                context.getSharedPreferences(AppSessionLimits.PREFS_NAME, Context.MODE_PRIVATE),
                context.getSharedPreferences(AppSessionLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
            ).keys
        )

        // Daily and weekly time windows.
        restricted.addAll(
            AppTimeWindows.readAll(
                context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE),
                context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
            ).keys
        )

        // Reopening limits.
        val reopenPrefs = context.getSharedPreferences("reopen_times", Context.MODE_PRIVATE)
        reopenPrefs.all.forEach { (pkg, value) ->
            if ((value as? Int ?: 0) > 0) restricted.add(pkg)
        }

        // App groups with active accessibility-enforced limits.
        AppGroupRepository.getGroups(context).forEach { group ->
            if (group.timeLimit.isSet || group.timeWindows.isNotEmpty() || group.sessionLimit.isSet) {
                restricted.addAll(group.packageNames)
            }
        }

        // Per-app color filter rules (when enabled).
        val colorPrefs = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
        if (ColorFilterSettings.isEnabled(colorPrefs)) {
            ColorFilterSettings.loadModes(colorPrefs).forEach { mode ->
                restricted.addAll(ColorFilterSettings.loadAlwaysOnApps(colorPrefs, mode))
                if (ColorFilterSettings.loadScope(colorPrefs, mode) == ColorFilterScope.ONLY_APPS) {
                    restricted.addAll(ColorFilterSettings.loadOnlyApps(colorPrefs, mode))
                }
            }
        }

        // Active quarantine entries.
        QuarantineManager.getEntries(context).forEach { restricted.add(it.packageName) }

        restricted.remove(context.packageName)
        return restricted
    }

    /**
     * Packages that currently have any active restriction (accessibility-enforced protections,
     * focus mode, or manual block/suspension).
     *
     * These apps must never be allowed in Trusted Apps, because pausing the Accessibility Service
     * for them would bypass their protections.
     */
    fun getRestrictedPackages(context: Context): Set<String> {
        val restricted = getAccessibilityRestrictedPackages(context).toMutableSet()

        // Focus mode target apps and groups.
        val focusGroupIds = FocusMode.getGroupIds(context)
        if (focusGroupIds.isNotEmpty()) {
            AppGroupRepository.getGroups(context).forEach { group ->
                if (group.id in focusGroupIds) restricted.addAll(group.packageNames)
            }
        }
        restricted.addAll(FocusMode.getApps(context))

        // Manually blocked (hidden) or suspended apps.
        val hiddenPrefs = context.getSharedPreferences("hidden_apps_prefs", Context.MODE_PRIVATE)
        restricted.addAll(hiddenPrefs.getStringSet("hidden_packages", emptySet()).orEmpty())

        val manualSuspPrefs = context.getSharedPreferences("manual_suspensions_prefs", Context.MODE_PRIVATE)
        manualSuspPrefs.all.forEach { (pkg, value) ->
            if (value == true) restricted.add(pkg)
        }

        return restricted
    }

    fun isRestricted(context: Context, packageName: String): Boolean =
        packageName in getRestrictedPackages(context)

    fun getPackages(context: Context): Set<String> {
        val raw = getRawPackages(context)
        if (raw.isEmpty()) return emptySet()
        return raw - getRestrictedPackages(context)
    }

    /**
     * Adds [packageName] to the trusted apps list. Returns false without modifying the list if it
     * is Déchaîner itself or has any active restriction.
     */
    fun addPackage(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName || isRestricted(context, packageName)) return false
        prefs(context).edit { putStringSet(KEY_PACKAGES, getPackages(context) + packageName) }
        syncLauncherEntry(context)
        return true
    }

    fun removePackage(context: Context, packageName: String) {
        prefs(context).edit { putStringSet(KEY_PACKAGES, getRawPackages(context) - packageName) }
        syncLauncherEntry(context)
    }

    /**
     * Removes any packages from the trusted apps list that now have active restrictions.
     * Returns the set of packages that were removed.
     */
    fun pruneRestrictedPackages(context: Context): Set<String> {
        val raw = getRawPackages(context)
        if (raw.isEmpty()) return emptySet()
        val restricted = getRestrictedPackages(context)
        val removed = raw intersect restricted
        if (removed.isEmpty()) return emptySet()
        prefs(context).edit { putStringSet(KEY_PACKAGES, raw - removed) }
        syncLauncherEntry(context)
        return removed
    }

    /** Shows the "Trusted apps" launcher entry only when enabled in settings and the list has apps. */
    fun syncLauncherEntry(context: Context) {
        val show = isLauncherEntryEnabled(context) && getPackages(context).isNotEmpty()
        val state = if (show) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, TrustedAppsLauncherActivity::class.java), state, PackageManager.DONT_KILL_APP
        )
    }

    fun get(context: Context, limit: Limit): Int = prefs(context).getInt(limit.key, limit.default)

    fun set(context: Context, limit: Limit, value: Int) {
        require(value in limit.min..limit.max) {
            "Unsupported value $value for $limit (expected ${limit.min}..${limit.max})"
        }
        prefs(context).edit { putInt(limit.key, value) }
    }
}
