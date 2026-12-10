package io.github.warleysr.dechainer.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.warleysr.dechainer.activities.TrustedAppsLauncherActivity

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

    fun getPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_PACKAGES, emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { it != context.packageName }

    fun addPackage(context: Context, packageName: String) {
        if (packageName == context.packageName) return
        prefs(context).edit { putStringSet(KEY_PACKAGES, getPackages(context) + packageName) }
        syncLauncherEntry(context)
    }

    fun removePackage(context: Context, packageName: String) {
        prefs(context).edit { putStringSet(KEY_PACKAGES, getPackages(context) - packageName) }
        syncLauncherEntry(context)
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
