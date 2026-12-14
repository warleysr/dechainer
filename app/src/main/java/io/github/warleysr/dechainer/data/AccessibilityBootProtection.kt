package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerDeviceAdminReceiver
import timber.log.Timber

/**
 * Protects Accessibility-backed rules across reboots and unexpected disables:
 *
 * 1. Mirrors the expected-enabled flag and controlled packages in Device Protected Storage so a
 *    direct-boot-aware receiver can suspend controlled apps during `LOCKED_BOOT_COMPLETED` (before
 *    the user unlocks the device, including after hard reboots where `ACTION_SHUTDOWN` never ran)
 *    as well as on `ACTION_SHUTDOWN`.
 * 2. After unlock (`BOOT_COMPLETED`, or live via a `ContentObserver` on
 *    `ENABLED_ACCESSIBILITY_SERVICES`), if Accessibility was disabled outside a legitimate flow,
 *    re-enables it immediately when `WRITE_SECURE_SETTINGS` is held or falls back to
 *    [DechainerAccessibilityService.applyDisablePenalty].
 */
object AccessibilityBootProtection {

    enum class Outcome { NO_ACTION, REENABLED, PENALTY_APPLIED }

    internal const val PREFS_NAME = "accessibility_boot_protection"
    private const val KEY_EXPECTED_ENABLED = "expected_enabled"
    private const val KEY_CONTROLLED_PACKAGES = "controlled_packages"

    private fun dpPrefs(context: Context): SharedPreferences =
        context.applicationContext
            .createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isExpectedEnabled(context: Context): Boolean =
        dpPrefs(context).getBoolean(KEY_EXPECTED_ENABLED, false)

    fun recordExpectedEnabled(context: Context, expected: Boolean) {
        dpPrefs(context).edit(commit = true) {
            putBoolean(KEY_EXPECTED_ENABLED, expected)
        }
    }

    fun getControlledPackages(context: Context): Set<String> =
        dpPrefs(context).getStringSet(KEY_CONTROLLED_PACKAGES, emptySet()).orEmpty().toSet()

    fun updateControlledPackages(context: Context, packages: Set<String>) {
        dpPrefs(context).edit(commit = true) {
            putStringSet(KEY_CONTROLLED_PACKAGES, packages.toSet())
        }
    }

    /**
     * Direct-boot-safe: reads only from Device Protected Storage and suspends controlled packages
     * via Device Owner so they stay blocked until [DechainerAccessibilityService.onServiceConnected]
     * unsuspends them.
     */
    fun suspendControlledForBoot(context: Context): Boolean {
        if (!isExpectedEnabled(context)) return false
        val packages = getControlledPackages(context)
        if (packages.isEmpty()) return false

        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        val admin = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return false

        return runCatching {
            dpm.setPackagesSuspended(admin, packages.toTypedArray(), true)
            true
        }.onFailure { e ->
            Timber.w(e, "Failed to suspend controlled packages for boot protection")
        }.getOrDefault(false)
    }

    /**
     * True when Accessibility should be active (not legitimately disabled and not in an active
     * [TrustedAppsPause]) yet is missing from `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`.
     */
    fun shouldEnforceProtection(context: Context): Boolean {
        if (!isExpectedEnabled(context)) return false
        if (DechainerAccessibilityService.disablingService) return false
        if (TrustedAppsPause.isPaused(context) && TrustedAppsPause.remainingMillis(context) > 0L) {
            return false
        }
        return !DechainerAccessibilityService.isEnabledInSettings(context)
    }

    /**
     * Attempts to turn the Accessibility Service back on directly using `WRITE_SECURE_SETTINGS`.
     * Returns false when the permission is missing or writing fails.
     */
    fun tryAutoReenable(context: Context): Boolean {
        if (!DechainerAccessibilityService.hasSecureSettingsPermission(context)) return false
        return DechainerAccessibilityService.setEnabledInSettings(context, true)
    }

    /**
     * Called on `BOOT_COMPLETED` and when `ENABLED_ACCESSIBILITY_SERVICES` changes: re-enables the
     * service automatically if permitted, otherwise applies the standard disable penalty.
     */
    fun enforceIfUnexpectedlyDisabled(context: Context): Outcome {
        if (!shouldEnforceProtection(context)) return Outcome.NO_ACTION
        if (tryAutoReenable(context)) {
            Timber.i("Accessibility service was unexpectedly disabled; re-enabled via WRITE_SECURE_SETTINGS")
            return Outcome.REENABLED
        }
        Timber.w("Accessibility service was unexpectedly disabled; applying disable penalty")
        DechainerAccessibilityService.applyDisablePenalty(context)
        return Outcome.PENALTY_APPLIED
    }
}
