package io.github.warleysr.dechainer.data

import android.content.Context
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.edit
import io.github.warleysr.dechainer.R

object PermanentRestrictionsManager {
    private const val PREFS_NAME = "permanent_restrictions_prefs"
    private const val KEY_PERMANENT_SET = "permanent_keys"
    private const val KEY_EDIT_ACTIVE = "edit_timer_active"
    private const val KEY_EDIT_ACCUMULATED = "edit_timer_accumulated"
    private const val KEY_EDIT_LAST_ELAPSED = "edit_timer_last_elapsed"
    private const val KEY_PENDING_IMPORT_ACTIVE = "pending_import_active"
    private const val KEY_PENDING_IMPORT_KEYS = "pending_import_keys"
    private const val KEY_PENDING_IMPORT_ACCUMULATED = "pending_import_accumulated"
    private const val KEY_PENDING_IMPORT_LAST_ELAPSED = "pending_import_last_elapsed"
    const val TARGET_DURATION_MS = 48L * 60 * 60 * 1000

    const val KEY_REMOVE_DEVICE_OWNER = "remove_device_owner"
    const val KEY_ACTIVITY_BLOCKER = "activity_blocker"
    const val KEY_VISUAL_BLOCKING = "visual_blocking"
    const val KEY_BLOCKED_WORDS = "blocked_words"
    const val KEY_BLOCKED_ACTIVITIES = "blocked_activities"
    const val KEY_BLOCK_TORRENTS = "block_torrents"
    const val KEY_QUARANTINE_MODE = "quarantine_mode"
    const val KEY_PATCHED_APK_ENFORCER = "patched_apk_enforcer"
    const val KEY_BROWSER_RESTRICTIONS = "browser_restrictions"
    const val KEY_DNS_SETTINGS = "dns_settings"
    const val KEY_IMPULSE_LOCK = "impulse_lock"
    const val KEY_FOCUS_MODE = "focus_mode"
    const val KEY_COLOR_FILTER_SETTINGS = "color_filter_settings"
    const val KEY_TRUSTED_APPS = "trusted_apps"

    data class FeatureOption(
        val key: String,
        @StringRes val titleRes: Int,
        @StringRes val descRes: Int,
        val requiresDeviceOwner: Boolean = false
    )

    val appFeatures = listOf(
        FeatureOption(
            key = KEY_REMOVE_DEVICE_OWNER,
            titleRes = R.string.permanent_remove_device_owner,
            descRes = R.string.permanent_remove_device_owner_desc,
            requiresDeviceOwner = true
        ),
        FeatureOption(
            key = KEY_DNS_SETTINGS,
            titleRes = R.string.dns_settings,
            descRes = R.string.dns_description,
            requiresDeviceOwner = true
        ),
        FeatureOption(
            key = KEY_BROWSER_RESTRICTIONS,
            titleRes = R.string.browser_restrictions,
            descRes = R.string.browser_restrictions_desc,
            requiresDeviceOwner = true
        ),
        FeatureOption(
            key = KEY_ACTIVITY_BLOCKER,
            titleRes = R.string.activity_blocker,
            descRes = R.string.activity_blocker_description
        ),
        FeatureOption(
            key = KEY_BLOCKED_ACTIVITIES,
            titleRes = R.string.blocked_activities,
            descRes = R.string.blocked_activities_desc
        ),
        FeatureOption(
            key = KEY_VISUAL_BLOCKING,
            titleRes = R.string.visual_blocking,
            descRes = R.string.visual_blocking_desc
        ),
        FeatureOption(
            key = KEY_BLOCKED_WORDS,
            titleRes = R.string.blocked_words_feat,
            descRes = R.string.blocked_words_feat_description
        ),
        FeatureOption(
            key = KEY_BLOCK_TORRENTS,
            titleRes = R.string.block_torrents,
            descRes = R.string.block_torrents_desc
        ),
        FeatureOption(
            key = KEY_QUARANTINE_MODE,
            titleRes = R.string.quarantine_mode,
            descRes = R.string.quarantine_mode_desc
        ),
        FeatureOption(
            key = KEY_PATCHED_APK_ENFORCER,
            titleRes = R.string.patched_apk_enforcer,
            descRes = R.string.patched_apk_enforcer_desc,
            requiresDeviceOwner = true
        ),
        FeatureOption(
            key = KEY_IMPULSE_LOCK,
            titleRes = R.string.impulse_lock,
            descRes = R.string.impulse_lock_desc
        ),
        FeatureOption(
            key = KEY_FOCUS_MODE,
            titleRes = R.string.focus_mode,
            descRes = R.string.focus_mode_desc
        ),
        FeatureOption(
            key = KEY_COLOR_FILTER_SETTINGS,
            titleRes = R.string.color_filter_settings,
            descRes = R.string.color_filter_settings_desc
        ),
        FeatureOption(
            key = KEY_TRUSTED_APPS,
            titleRes = R.string.trusted_apps_permanent,
            descRes = R.string.trusted_apps_permanent_desc,
            requiresDeviceOwner = true
        )
    )

    fun dpcKey(restrictionKey: String): String = "dpc:$restrictionKey"

    fun getPermanentKeys(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_PERMANENT_SET, emptySet())?.toSet() ?: emptySet()
    }

    fun isPermanent(context: Context, key: String): Boolean {
        return key in getPermanentKeys(context)
    }

    fun isDpcPermanent(context: Context, restrictionKey: String): Boolean {
        return isPermanent(context, dpcKey(restrictionKey))
    }

    fun setPermanent(context: Context, key: String, permanent: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = getPermanentKeys(context).toMutableSet()
        if (permanent) updated.add(key) else updated.remove(key)
        prefs.edit {
            putStringSet(KEY_PERMANENT_SET, updated)
        }
        if (permanent && key.startsWith("dpc:")) {
            FocusMode.releaseClaimedRestriction(context, key.removePrefix("dpc:"))
        }
    }

    fun startEditTimer(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_EDIT_ACTIVE, true)
            putLong(KEY_EDIT_ACCUMULATED, 0L)
            putLong(KEY_EDIT_LAST_ELAPSED, SystemClock.elapsedRealtime())
        }
    }

    fun cancelOrLockEdit(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_EDIT_ACTIVE, false)
            putLong(KEY_EDIT_ACCUMULATED, 0L)
            putLong(KEY_EDIT_LAST_ELAPSED, 0L)
        }
    }

    fun getEditRemainingTime(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_EDIT_ACTIVE, false)) return -1L

        var accumulated = prefs.getLong(KEY_EDIT_ACCUMULATED, 0L)
        val lastElapsed = prefs.getLong(KEY_EDIT_LAST_ELAPSED, 0L)
        val now = SystemClock.elapsedRealtime()

        val diff = if (now >= lastElapsed) now - lastElapsed else now
        accumulated += diff

        prefs.edit {
            putLong(KEY_EDIT_ACCUMULATED, accumulated)
            putLong(KEY_EDIT_LAST_ELAPSED, now)
        }

        return (TARGET_DURATION_MS - accumulated).coerceAtLeast(0L)
    }

    fun isEditUnlocked(context: Context): Boolean = getEditRemainingTime(context) == 0L

    fun schedulePendingImport(
        context: Context,
        targetKeys: Set<String>,
        nowElapsed: Long = SystemClock.elapsedRealtime()
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_PENDING_IMPORT_ACTIVE, true)
            putStringSet(KEY_PENDING_IMPORT_KEYS, targetKeys.toSet())
            putLong(KEY_PENDING_IMPORT_ACCUMULATED, 0L)
            putLong(KEY_PENDING_IMPORT_LAST_ELAPSED, nowElapsed)
        }
    }

    fun hasPendingImport(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PENDING_IMPORT_ACTIVE, false)
    }

    fun getPendingImportKeys(context: Context): Set<String>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PENDING_IMPORT_ACTIVE, false)) return null
        return prefs.getStringSet(KEY_PENDING_IMPORT_KEYS, emptySet())?.toSet() ?: emptySet()
    }

    fun getPendingImportRemainingTime(
        context: Context,
        nowElapsed: Long = SystemClock.elapsedRealtime()
    ): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PENDING_IMPORT_ACTIVE, false)) return -1L

        var accumulated = prefs.getLong(KEY_PENDING_IMPORT_ACCUMULATED, 0L)
        val lastElapsed = prefs.getLong(KEY_PENDING_IMPORT_LAST_ELAPSED, 0L)

        val diff = if (nowElapsed >= lastElapsed) nowElapsed - lastElapsed else nowElapsed
        accumulated += diff

        prefs.edit {
            putLong(KEY_PENDING_IMPORT_ACCUMULATED, accumulated)
            putLong(KEY_PENDING_IMPORT_LAST_ELAPSED, nowElapsed)
        }

        return (TARGET_DURATION_MS - accumulated).coerceAtLeast(0L)
    }

    fun cancelPendingImport(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            remove(KEY_PENDING_IMPORT_ACTIVE)
            remove(KEY_PENDING_IMPORT_KEYS)
            remove(KEY_PENDING_IMPORT_ACCUMULATED)
            remove(KEY_PENDING_IMPORT_LAST_ELAPSED)
        }
    }

    /**
     * Applies a scheduled permanent-restrictions import once its 48-hour waiting period has elapsed.
     * Returns `true` if a pending import was applied, `false` otherwise.
     */
    fun applyPendingImportIfReady(
        context: Context,
        nowElapsed: Long = SystemClock.elapsedRealtime(),
        isDeviceOwner: Boolean = runCatching { DeviceOwnerRepository.isDeviceOwner() }.getOrDefault(false),
        onActivateFeature: (String) -> Unit = {},
        onAddDpcRestriction: (String) -> Unit = {}
    ): Boolean {
        val remaining = getPendingImportRemainingTime(context, nowElapsed)
        if (remaining != 0L) return false

        val pendingKeys = getPendingImportKeys(context) ?: run {
            cancelPendingImport(context)
            return false
        }
        val currentKeys = getPermanentKeys(context)
        val doFeatureKeys = appFeatures.filter { it.requiresDeviceOwner }.map { it.key }.toSet()

        val effectiveKeys = pendingKeys.filterTo(mutableSetOf()) { key ->
            val requiresDo = key.startsWith("dpc:") || key in doFeatureKeys
            !requiresDo || isDeviceOwner || key in currentKeys
        }

        val addedKeys = effectiveKeys - currentKeys
        addedKeys.forEach { key ->
            if (key.startsWith("dpc:")) {
                if (isDeviceOwner) onAddDpcRestriction(key.removePrefix("dpc:"))
            } else {
                onActivateFeature(key)
            }
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putStringSet(KEY_PERMANENT_SET, effectiveKeys)
            remove(KEY_PENDING_IMPORT_ACTIVE)
            remove(KEY_PENDING_IMPORT_KEYS)
            remove(KEY_PENDING_IMPORT_ACCUMULATED)
            remove(KEY_PENDING_IMPORT_LAST_ELAPSED)
        }
        return true
    }

    fun applyPendingImportWithDefaults(context: Context): Boolean {
        val isDo = runCatching { DeviceOwnerRepository.isDeviceOwner() }.getOrDefault(false)
        return applyPendingImportIfReady(
            context = context,
            isDeviceOwner = isDo,
            onActivateFeature = { key ->
                when (key) {
                    KEY_VISUAL_BLOCKING -> {
                        val p = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
                        if (!p.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)) {
                            p.edit { putBoolean(VisualBlockingSettings.KEY_ENABLED, true) }
                        }
                    }
                    KEY_BLOCK_TORRENTS -> {
                        if (!io.github.warleysr.dechainer.security.SecurityManager.isBlockTorrentsEnabled(context)) {
                            io.github.warleysr.dechainer.security.SecurityManager.setBlockTorrentsEnabled(context, true)
                        }
                    }
                    KEY_QUARANTINE_MODE -> {
                        if (!io.github.warleysr.dechainer.security.SecurityManager.isPlayStoreRatingCheckEnabled(context)) {
                            io.github.warleysr.dechainer.security.SecurityManager.setPlayStoreRatingCheckEnabled(context, true)
                        }
                        if (!QuarantineManager.isEnabled(context)) {
                            QuarantineManager.setEnabled(context, true)
                        }
                    }
                    KEY_PATCHED_APK_ENFORCER -> {
                        if (!PatchedApkEnforcer.isEnabled(context)) {
                            PatchedApkEnforcer.setEnabled(context, true)
                        }
                    }
                    KEY_COLOR_FILTER_SETTINGS -> {
                        val p = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
                        if (!ColorFilterSettings.isEnabled(p)) {
                            p.edit { putBoolean(ColorFilterSettings.KEY_ENABLED, true) }
                        }
                    }
                }
            },
            onAddDpcRestriction = { dpcKey ->
                runCatching {
                    DeviceAdmin.policyManager.addUserRestriction(DeviceAdmin.component, dpcKey)
                }
            }
        )
    }

    fun clearAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            clear()
        }
    }
}
