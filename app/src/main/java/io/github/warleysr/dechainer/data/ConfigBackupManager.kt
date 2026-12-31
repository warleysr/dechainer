package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.edit
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.models.AppGroup
import io.github.warleysr.dechainer.models.BlockedList
import io.github.warleysr.dechainer.models.ColorFilterMode
import io.github.warleysr.dechainer.models.ColorFilterScope
import io.github.warleysr.dechainer.models.FocusSchedule
import io.github.warleysr.dechainer.models.ScreenBlockRule
import io.github.warleysr.dechainer.models.TimeLimit
import io.github.warleysr.dechainer.models.TimeWindow
import io.github.warleysr.dechainer.models.TimeWindows
import io.github.warleysr.dechainer.screens.common.isLooserLimit
import io.github.warleysr.dechainer.screens.common.isLooserWindows
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.utils.LocaleUtils
import io.github.warleysr.dechainer.utils.ScreenRuleMatcher
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.util.Date
import java.util.Locale

/**
 * Exports and imports Dechainer configuration as a portable JSON file for use across devices.
 *
 * Security & anti-bypass invariants:
 * - Exporting does NOT require a recovery code / active session, so sharing configs is effortless.
 * - Sensitive/ephemeral local state (recovery code, active timers, crash/suspension logs, usage stats)
 *   is never exported.
 * - Importing requires an active recovery session IF AND ONLY IF the imported configuration would
 *   loosen any non-permanent restriction or remove any permanent restriction. Equal or stricter
 *   configurations are imported immediately without asking for the recovery code.
 * - Features or DPC restrictions currently marked permanent can NEVER be loosened by import
 *   (even with an active session) and are reported to the user.
 * - Permanent restrictions (`permanent_keys`), whenever different from the current device's set,
 *   are NOT applied immediately — they are scheduled to take effect after the 48-hour waiting period
 *   and reported to the user.
 */
object ConfigBackupManager {

    const val SCHEMA_VERSION = 1
    const val APP_IDENTIFIER = "dechainer"
    private const val EXPORT_CACHE_DIR = "config_exports"

    private const val HIDDEN_APPS_PREFS = "hidden_apps_prefs"
    private const val KEY_HIDDEN_PACKAGES = "hidden_packages"
    private const val UPDATE_BLOCKED_APPS_PREFS = "update_blocked_apps_prefs"
    private const val KEY_UPDATE_BLOCKED_PACKAGES = "update_blocked_packages"
    private const val MANUAL_SUSPENSIONS_PREFS = "manual_suspensions_prefs"
    private const val REOPEN_TIMES_PREFS = "reopen_times"
    private const val BLOCKED_WORDS_PREFS = "blocked_words_prefs"
    private const val BROWSER_PREFS = "browser_prefs"

    enum class SkipReason {
        LOOSER_THAN_CURRENT,
        PROTECTED_BY_PERMANENT,
        REQUIRES_DEVICE_OWNER,
        APP_NOT_INSTALLED,
        APPLY_FAILED
    }

    enum class SettingKey {
        DPC_RESTRICTIONS,
        PRIVATE_DNS,
        DEVICE_OWNER_TEXTS,
        BLOCKED_APPS,
        SUSPENDED_APPS,
        UNINSTALL_BLOCKED_APPS,
        UPDATE_BLOCKED_APPS,
        APP_TIME_LIMITS,
        APP_TIME_WINDOWS,
        APP_REOPEN_COOLDOWN,
        APP_BACKGROUND_MEDIA,
        APP_GROUPS,
        HIDE_APPS,
        BROWSER_RESTRICTIONS,
        VISUAL_BLOCKING,
        BLOCKED_WORDS,
        SCREEN_BLOCKER,
        BLOCK_TORRENTS,
        IMPULSE_LOCK,
        FOCUS_MODE,
        FOCUS_SCHEDULES,
        COLOR_FILTERS,
        USAGE_WARNINGS,
        TRUSTED_APPS,
        CALENDAR_DISGUISE,
        KEEP_ALIVE_NOTIFICATION,
        SHUFFLE_KEYBOARD,
        APPEARANCE,
        LANGUAGE,
        PERMANENT_RESTRICTIONS
    }

    data class SkippedItem(
        val setting: SettingKey,
        val reason: SkipReason,
        val detail: String? = null
    )

    data class DeferredPermanentChange(
        val addedKeys: Set<String>,
        val removedKeys: Set<String>
    )

    sealed interface ExportOutcome {
        data class Success(val json: String) : ExportOutcome
        data class Error(val message: String) : ExportOutcome
    }

    sealed interface ImportOutcome {
        data class Success(
            val appliedSettings: Set<SettingKey>,
            val skippedItems: List<SkippedItem>,
            val deferredPermanent: DeferredPermanentChange?
        ) : ImportOutcome {
            val hasUnappliedChanges: Boolean
                get() = skippedItems.isNotEmpty() || deferredPermanent != null
        }

        data object SessionRequired : ImportOutcome
        data object InvalidFormat : ImportOutcome
        data class UnsupportedVersion(val version: Int) : ImportOutcome
        data class Error(val message: String) : ImportOutcome
    }

    interface Environment {
        fun isSessionActive(context: Context): Boolean
        fun isDeviceOwner(): Boolean
        fun getActiveDpcRestrictions(): Set<String>
        fun addDpcRestriction(key: String): Boolean
        fun clearDpcRestriction(key: String): Boolean
        fun getPrivateDns(): String?
        fun setPrivateDns(host: String): Boolean
        fun clearPrivateDns(): Boolean
        fun readDeviceOwnerTexts(): DeviceOwnerTexts
        fun updateDeviceOwnerText(field: DeviceOwnerTextManager.Field, value: String?): Boolean
        fun getInstalledPackages(context: Context): Set<String>
        fun getUninstallBlockedPackages(context: Context): Set<String>
        fun setUninstallBlocked(packageName: String, blocked: Boolean): Boolean
        fun setAppHidden(packageName: String, hidden: Boolean): Boolean
        fun setAppSuspended(packageName: String, suspended: Boolean): Boolean
        fun applyBrowserRestrictions(context: Context)
        fun rescheduleFocusSchedules(context: Context)
        fun syncTrustedAppsLauncher(context: Context)
        fun invalidateAppCache()
        fun refreshAppGroupsCache()
        fun getLocale(context: Context): String
        fun setLocale(context: Context, languageCode: String)
        fun nowMillis(): Long
        fun nowElapsedRealtime(): Long
    }

    val defaultEnvironment: Environment = object : Environment {
        override fun isSessionActive(context: Context): Boolean {
            return SecurityManager.getRecoveryCode(context) == null || SecurityManager.isSessionActive()
        }

        override fun isDeviceOwner(): Boolean =
            runCatching { DeviceOwnerRepository.isDeviceOwner() }.getOrDefault(false)

        override fun getActiveDpcRestrictions(): Set<String> {
            if (!isDeviceOwner()) return emptySet()
            return runCatching {
                val bundle = DeviceAdmin.policyManager.getUserRestrictions(DeviceAdmin.component)
                SystemRestrictions.allKeys.filterTo(mutableSetOf()) { bundle.getBoolean(it, false) }
            }.getOrDefault(emptySet())
        }

        override fun addDpcRestriction(key: String): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                DeviceAdmin.policyManager.addUserRestriction(DeviceAdmin.component, key)
                true
            }.getOrElse {
                Timber.w(it, "Config import: failed to add DPC restriction %s", key)
                false
            }
        }

        override fun clearDpcRestriction(key: String): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                DeviceAdmin.policyManager.clearUserRestriction(DeviceAdmin.component, key)
                true
            }.getOrElse {
                Timber.w(it, "Config import: failed to clear DPC restriction %s", key)
                false
            }
        }

        override fun getPrivateDns(): String? {
            if (!isDeviceOwner()) return null
            return runCatching { DeviceOwnerRepository.getPrivateDNS() }.getOrNull()
        }

        override fun setPrivateDns(host: String): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                DeviceOwnerRepository.setPrivateDNS(host) == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
            }.getOrDefault(false)
        }

        override fun clearPrivateDns(): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                DeviceAdmin.policyManager.setGlobalPrivateDnsModeOpportunistic(DeviceAdmin.component) ==
                    DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
            }.getOrDefault(false)
        }

        override fun readDeviceOwnerTexts(): DeviceOwnerTexts {
            if (!isDeviceOwner()) return DeviceOwnerTexts()
            return runCatching { DeviceOwnerTextManager.readAll() }.getOrDefault(DeviceOwnerTexts())
        }

        override fun updateDeviceOwnerText(field: DeviceOwnerTextManager.Field, value: String?): Boolean {
            if (!isDeviceOwner()) return false
            return DeviceOwnerTextManager.updateField(field, value)
        }

        override fun getInstalledPackages(context: Context): Set<String> = runCatching {
            context.packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                .mapTo(mutableSetOf()) { it.packageName }
        }.getOrDefault(emptySet())

        override fun getUninstallBlockedPackages(context: Context): Set<String> {
            if (!isDeviceOwner()) return emptySet()
            val dpm = DeviceAdmin.policyManager
            val admin = DeviceAdmin.component
            return getInstalledPackages(context).filterTo(mutableSetOf()) { pkg ->
                pkg != context.packageName && runCatching { dpm.isUninstallBlocked(admin, pkg) }.getOrDefault(false)
            }
        }

        override fun setUninstallBlocked(packageName: String, blocked: Boolean): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                AppRepository.setUninstallBlocked(packageName, blocked)
                true
            }.getOrDefault(false)
        }

        override fun setAppHidden(packageName: String, hidden: Boolean): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                AppRepository.setAppHidden(packageName, hidden)
                AppRepository.isAppBlocked(packageName) == hidden
            }.getOrDefault(false)
        }

        override fun setAppSuspended(packageName: String, suspended: Boolean): Boolean {
            if (!isDeviceOwner()) return false
            return runCatching {
                AppRepository.setAppSuspended(packageName, suspended)
                true
            }.getOrDefault(false)
        }

        override fun applyBrowserRestrictions(context: Context) {
            if (!isDeviceOwner()) return
            runCatching { BrowserRestrictionsManager(context).applyRestrictions() }
        }

        override fun rescheduleFocusSchedules(context: Context) {
            runCatching { FocusScheduleManager.reschedule(context) }
        }

        override fun syncTrustedAppsLauncher(context: Context) {
            runCatching { TrustedApps.syncLauncherEntry(context) }
        }

        override fun invalidateAppCache() {
            runCatching { AppRepository.invalidateCache() }
        }

        override fun refreshAppGroupsCache() {
            runCatching { AppGroupRepository.getGroups(forceRefresh = true) }
        }

        override fun getLocale(context: Context): String = LocaleUtils.getLocale(context)

        override fun setLocale(context: Context, languageCode: String) {
            runCatching { LocaleUtils.setLocale(context, languageCode) }
        }

        override fun nowMillis(): Long = System.currentTimeMillis()

        override fun nowElapsedRealtime(): Long = SystemClock.elapsedRealtime()
    }

    fun suggestedExportFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        return "dechainer-config-${formatter.format(Date(nowMillis))}.json"
    }

    fun writeExportFileToCache(context: Context, json: String): File {
        val dir = File(context.cacheDir, EXPORT_CACHE_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val file = File(dir, suggestedExportFileName())
        file.writeText(json, Charsets.UTF_8)
        return file
    }

    /** Exporting does not require a recovery code so sharing configs across devices is effortless. */
    fun exportConfig(
        context: Context,
        env: Environment = defaultEnvironment
    ): ExportOutcome {
        return try {
            val root = JSONObject().apply {
                put("app", APP_IDENTIFIER)
                put("schemaVersion", SCHEMA_VERSION)
                put("appVersion", BuildConfig.VERSION_NAME)
                put("exportedAt", env.nowMillis())

                put("systemRestrictions", exportSystemRestrictions(env))
                put("appPolicies", exportAppPolicies(context, env))
                put("browserRestrictions", exportBrowserRestrictions(context))
                put("visualBlocking", exportVisualBlocking(context))
                put("blockedWords", exportBlockedWords(context))
                put("screenBlocker", exportScreenBlocker(context))
                put("blockTorrents", SecurityManager.isBlockTorrentsEnabled(context))
                put("impulseLock", exportImpulseLock(context))
                put("focusMode", exportFocusMode(context))
                put("focusSchedules", JSONArray(FocusScheduleStorage.encode(FocusScheduleStorage.getSchedules(context))))
                put("colorFilters", exportColorFilters(context))
                put("usageWarnings", exportUsageWarnings(context))
                put("trustedApps", exportTrustedApps(context))
                put("hideApps", exportHideApps(context))
                put("preferences", exportPreferences(context, env))
                put("permanentRestrictions", JSONArray(PermanentRestrictionsManager.getPermanentKeys(context).sorted()))
            }
            ExportOutcome.Success(root.toString(2))
        } catch (t: Throwable) {
            Timber.e(t, "Failed to export configuration")
            ExportOutcome.Error(t.localizedMessage ?: "Export error")
        }
    }

    /**
     * Imports a configuration JSON string.
     *
     * Requires an active recovery session IF AND ONLY IF the imported configuration would loosen
     * any non-permanent restriction or remove any permanent restriction. Equal or stricter
     * configurations are applied without prompting for the recovery code.
     */
    fun importConfig(
        context: Context,
        rawJson: String,
        env: Environment = defaultEnvironment
    ): ImportOutcome {
        val root = try {
            JSONObject(rawJson)
        } catch (_: Throwable) {
            return ImportOutcome.InvalidFormat
        }

        if (root.optString("app") != APP_IDENTIFIER || !root.has("schemaVersion")) {
            return ImportOutcome.InvalidFormat
        }

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion <= 0 || schemaVersion > SCHEMA_VERSION) {
            return ImportOutcome.UnsupportedVersion(schemaVersion)
        }

        val isSessionActive = env.isSessionActive(context)
        if (!isSessionActive && wouldLoosenAnyNonPermanentRestriction(context, root, env)) {
            return ImportOutcome.SessionRequired
        }

        return try {
            val applied = linkedSetOf<SettingKey>()
            val skipped = mutableListOf<SkippedItem>()
            val isDo = env.isDeviceOwner()
            val installedPackages = env.getInstalledPackages(context)

            root.optJSONObject("systemRestrictions")?.let {
                importSystemRestrictions(context, it, isDo, isSessionActive, env, applied, skipped)
            }
            root.optJSONObject("appPolicies")?.let {
                importAppPolicies(context, it, isDo, isSessionActive, installedPackages, env, applied, skipped)
            }
            root.optJSONObject("browserRestrictions")?.let {
                importBrowserRestrictions(context, it, isDo, isSessionActive, env, applied, skipped)
            }
            root.optJSONObject("visualBlocking")?.let {
                importVisualBlocking(context, it, isSessionActive, applied, skipped)
            }
            root.optJSONObject("blockedWords")?.let {
                importBlockedWords(context, it, isSessionActive, applied, skipped)
            }
            root.optJSONObject("screenBlocker")?.let {
                importScreenBlocker(context, it, isSessionActive, applied, skipped)
            }
            if (root.has("blockTorrents")) {
                importBlockTorrents(context, root.optBoolean("blockTorrents", false), isSessionActive, applied, skipped)
            }
            root.optJSONObject("impulseLock")?.let {
                importImpulseLock(context, it, isSessionActive, applied, skipped)
            }
            root.optJSONObject("focusMode")?.let {
                importFocusMode(context, it, isSessionActive, applied, skipped)
            }
            root.optJSONArray("focusSchedules")?.let {
                importFocusSchedules(context, it, isSessionActive, env, applied, skipped)
            }
            root.optJSONObject("colorFilters")?.let {
                importColorFilters(context, it, isSessionActive, applied, skipped)
            }
            root.optJSONObject("usageWarnings")?.let {
                importUsageWarnings(context, it, applied)
            }
            root.optJSONObject("trustedApps")?.let {
                importTrustedApps(context, it, isDo, isSessionActive, env, applied, skipped)
            }
            root.optJSONObject("hideApps")?.let {
                importHideApps(context, it, isDo, applied, skipped)
            }
            root.optJSONObject("preferences")?.let {
                importPreferences(context, it, isSessionActive, env, applied, skipped)
            }

            val deferredPermanent = root.optJSONArray("permanentRestrictions")?.let {
                importPermanentRestrictions(context, it, env)
            }

            TrustedApps.pruneRestrictedPackages(context)
            env.invalidateAppCache()

            ImportOutcome.Success(
                appliedSettings = applied,
                skippedItems = skipped,
                deferredPermanent = deferredPermanent
            )
        } catch (t: Throwable) {
            Timber.e(t, "Failed to import configuration")
            ImportOutcome.Error(t.localizedMessage ?: "Import error")
        }
    }

    // -------------------------------------------------------------------------
    // Pre-flight loosening detection (read-only)
    // -------------------------------------------------------------------------

    private fun wouldLoosenAnyNonPermanentRestriction(
        context: Context,
        root: JSONObject,
        env: Environment
    ): Boolean {
        val selfPkg = context.packageName
        val isDo = env.isDeviceOwner()

        // 1. System restrictions (DPC + DNS)
        root.optJSONObject("systemRestrictions")?.let { obj ->
            if (isDo) {
                val importedDpc = obj.optJSONArray("dpcRestrictions").toStringSet()
                    .filterTo(mutableSetOf()) { it !in SystemRestrictions.excludedKeys }
                val currentDpc = env.getActiveDpcRestrictions()
                val removedNonPermanent = (currentDpc - importedDpc)
                    .any { !PermanentRestrictionsManager.isDpcPermanent(context, it) }
                if (removedNonPermanent) return true

                val importedDns = obj.optString("privateDns", "").trim().ifEmpty { null }
                val currentDns = env.getPrivateDns()?.trim()?.ifEmpty { null }
                if (currentDns != null && importedDns != currentDns &&
                    !PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_DNS_SETTINGS)
                ) {
                    return true
                }
            }
        }

        // 2. App policies
        root.optJSONObject("appPolicies")?.let { obj ->
            if (isDo) {
                val importedBlocked = obj.optJSONArray("blockedApps").toStringSet() - selfPkg
                val currentBlocked = context.getSharedPreferences(HIDDEN_APPS_PREFS, Context.MODE_PRIVATE)
                    .getStringSet(KEY_HIDDEN_PACKAGES, emptySet()).orEmpty()
                if ((currentBlocked - importedBlocked).isNotEmpty()) return true

                val importedSuspended = obj.optJSONArray("suspendedApps").toStringSet() - selfPkg
                val currentSuspended = context.getSharedPreferences(MANUAL_SUSPENSIONS_PREFS, Context.MODE_PRIVATE)
                    .all.mapNotNull { (pkg, v) -> if (v == true) pkg else null }.toSet()
                if ((currentSuspended - importedSuspended).isNotEmpty()) return true

                val importedUninstall = obj.optJSONArray("uninstallBlockedApps").toStringSet() - selfPkg
                val currentUninstall = env.getUninstallBlockedPackages(context)
                if ((currentUninstall - importedUninstall).isNotEmpty()) return true
            }

            if (obj.has("updateBlockedApps")) {
                val importedUpdateBlocked = obj.optJSONArray("updateBlockedApps").toStringSet() - selfPkg
                val currentUpdateBlocked = context.getSharedPreferences(UPDATE_BLOCKED_APPS_PREFS, Context.MODE_PRIVATE)
                    .getStringSet(KEY_UPDATE_BLOCKED_PACKAGES, emptySet()).orEmpty()
                if ((currentUpdateBlocked - importedUpdateBlocked).isNotEmpty()) return true
            }

            // Time limits
            val dailyLimits = context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE)
            val weeklyLimits = context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
            val currentLimits = AppTimeLimits.readAll(dailyLimits, weeklyLimits)
            val importedLimits = parseImportedTimeLimits(obj.optJSONObject("timeLimits"), selfPkg)
            if ((currentLimits.keys + importedLimits.keys).any { pkg ->
                    isLooserLimit(currentLimits[pkg] ?: TimeLimit.NONE, importedLimits[pkg] ?: TimeLimit.NONE)
                }
            ) return true

            // Time windows
            val dailyWindows = context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE)
            val weeklyWindows = context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
            val currentWindows = AppTimeWindows.readAll(dailyWindows, weeklyWindows)
            val importedWindows = parseImportedTimeWindows(obj.optJSONObject("timeWindows"), selfPkg)
            if ((currentWindows.keys + importedWindows.keys).any { pkg ->
                    isLooserWindows(currentWindows[pkg] ?: TimeWindows.NONE, importedWindows[pkg] ?: TimeWindows.NONE)
                }
            ) return true

            // Reopen cooldown
            val reopenPrefs = context.getSharedPreferences(REOPEN_TIMES_PREFS, Context.MODE_PRIVATE)
            val currentReopen = reopenPrefs.all.mapNotNull { (k, v) ->
                val sec = (v as? Int) ?: 0
                if (sec > 0) k to sec else null
            }.toMap()
            val importedReopenObj = obj.optJSONObject("reopenTimes")
            val importedReopen = mutableMapOf<String, Int>()
            importedReopenObj?.keys()?.forEach { pkg ->
                if (pkg != selfPkg) {
                    val sec = importedReopenObj.optInt(pkg, 0)
                    if (sec > 0) importedReopen[pkg] = sec
                }
            }
            if ((currentReopen.keys + importedReopen.keys).any { pkg ->
                    (importedReopen[pkg] ?: 0) < (currentReopen[pkg] ?: 0)
                }
            ) return true

            // Background media
            val bgPrefs = context.getSharedPreferences(AppBackgroundMediaSettings.PREFS_NAME, Context.MODE_PRIVATE)
            val currentBg = AppBackgroundMediaSettings.readAll(bgPrefs)
            val importedBg = obj.optJSONArray("backgroundMediaApps").toStringSet() - selfPkg
            if ((currentBg - importedBg).isNotEmpty()) return true

            // App groups
            obj.optJSONArray("groups")?.let { groupsArr ->
                val currentGroups = decodeGroups(
                    context.getSharedPreferences(AppGroupRepository.PREFS_NAME, Context.MODE_PRIVATE)
                        .getString("groups", null)
                )
                val importedById = decodeGroups(groupsArr.toString()).associateBy { it.id }
                if (currentGroups.any { cur ->
                        val imp = importedById[cur.id]
                        if (imp == null) {
                            cur.timeLimit.isSet || cur.timeWindows.isSet || cur.trackBackgroundMedia
                        } else {
                            isLooserLimit(cur.timeLimit, imp.timeLimit) ||
                                isLooserWindows(cur.timeWindows, imp.timeWindows) ||
                                !imp.packageNames.containsAll(cur.packageNames) ||
                                (cur.trackBackgroundMedia && !imp.trackBackgroundMedia)
                        }
                    }
                ) return true
            }
        }

        // 3. Browser restrictions
        root.optJSONObject("browserRestrictions")?.let { obj ->
            if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS)) {
                val currentLists = decodeBlockedLists(
                    context.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
                        .getString("blocked_lists_json", null)
                )
                val importedLists = decodeBlockedLists(obj.optJSONArray("blockedLists")?.toString())
                val currentSites = currentLists.flatMapTo(mutableSetOf()) { it.sites }
                val importedSites = importedLists.flatMapTo(mutableSetOf()) { it.sites }
                if ((currentSites - importedSites).isNotEmpty()) return true
            }
        }

        // 4. Visual blocking (thresholds are not locked by permanent restrictions, only gated by recovery code)
        root.optJSONObject("visualBlocking")?.let { obj ->
            val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_VISUAL_BLOCKING)
            if (isPermanent) {
                if (visualBlockingThresholdsWouldLoosen(context, obj)) return true
            } else {
                if (visualBlockingWouldLoosen(context, obj)) return true
            }
        }

        // 5. Blocked words
        root.optJSONObject("blockedWords")?.let { obj ->
            if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCKED_WORDS)) {
                val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
                val currentWords = prefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet()).orEmpty()
                val currentTargets = prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()).orEmpty()
                val importedWords = obj.optJSONArray("words").toStringSet()
                val importedTargets = obj.optJSONArray("targetPackages").toStringSet()
                if (!importedWords.containsAll(currentWords) || !importedTargets.containsAll(currentTargets)) return true

                val curSuspEnabled = prefs.getBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, false)
                if (curSuspEnabled && !obj.optBoolean("suspendEnabled", curSuspEnabled)) return true

                val curCount = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT, BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT)
                if (obj.optInt("suspendBlockCount", curCount).coerceAtLeast(1) > curCount) return true

                val curWindow = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES)
                if (obj.optInt("suspendWindowMinutes", curWindow).coerceAtLeast(1) < curWindow) return true

                val curDuration = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES)
                if (obj.optInt("suspendDurationMinutes", curDuration).coerceAtLeast(1) < curDuration) return true
            }
        }

        // 6. Screen blocker
        root.optJSONObject("screenBlocker")?.let { obj ->
            if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCKED_ACTIVITIES)) {
                val currentRules = ScreenBlockerRepository.getRules(context, forceRefresh = true)
                val importedByTarget = ScreenBlockerRepository.decodeRules(obj.optJSONArray("rules")?.toString())
                    .associateBy { it.targetKey() }
                if (currentRules.any { cur ->
                        val imp = importedByTarget[cur.targetKey()]
                        imp == null || ScreenRuleMatcher.isLoosening(cur, imp)
                    }
                ) return true
            }
        }

        // 7. Block torrents
        if (root.has("blockTorrents") &&
            !PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCK_TORRENTS)
        ) {
            if (SecurityManager.isBlockTorrentsEnabled(context) && !root.optBoolean("blockTorrents", false)) {
                return true
            }
        }

        // 8. Impulse lock
        root.optJSONObject("impulseLock")?.let { obj ->
            if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_IMPULSE_LOCK)) {
                if (impulseLockWouldLoosen(context, obj)) return true
            }
        }

        // 9. Focus mode & schedules
        if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_FOCUS_MODE)) {
            root.optJSONObject("focusMode")?.let { obj ->
                if (focusModeWouldLoosen(context, obj)) return true
            }
            root.optJSONArray("focusSchedules")?.let { arr ->
                val current = FocusScheduleStorage.getSchedules(context)
                val importedById = FocusScheduleStorage.decode(arr.toString()).associateBy { it.id }
                if (current.any { cur ->
                        val imp = importedById[cur.id]
                        if (imp == null) cur.enabled
                        else (cur.enabled && !imp.enabled) || (cur.enabled && !imp.daysOfWeek.containsAll(cur.daysOfWeek))
                    }
                ) return true
            }
        }

        // 10. Color filters
        root.optJSONObject("colorFilters")?.let { obj ->
            if (!PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_COLOR_FILTER_SETTINGS)) {
                if (colorFiltersWouldLoosen(context, obj)) return true
            }
        }

        // 11. Trusted apps
        root.optJSONObject("trustedApps")?.let { obj ->
            if (isDo && !PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_TRUSTED_APPS)) {
                val currentPkgs = TrustedApps.getPackages(context)
                val importedPkgs = obj.optJSONArray("packages").toStringSet() - selfPkg
                if ((importedPkgs - currentPkgs).isNotEmpty()) return true
                val limitsObj = obj.optJSONObject("limits")
                if (limitsObj != null && TrustedApps.Limit.entries.any { limit ->
                        limitsObj.has(limit.key) && limit.isLoosening(
                            limitsObj.optInt(limit.key, TrustedApps.get(context, limit)).coerceIn(limit.min, limit.max),
                            TrustedApps.get(context, limit)
                        )
                    }
                ) return true
            }
        }

        // 12. Preferences (keep-alive, shuffle keyboard)
        root.optJSONObject("preferences")?.let { obj ->
            if (obj.has("keepAliveEnabled") &&
                AccessibilityKeepAliveSettings.isEnabled(context) &&
                !obj.optBoolean("keepAliveEnabled", true)
            ) return true

            if (obj.has("shuffleKeyboard") &&
                SecurityManager.isShuffleKeyboardEnabled(context) &&
                !obj.optBoolean("shuffleKeyboard", true)
            ) return true
        }

        // 13. Permanent restrictions removal (removing permanent keys is loosening)
        root.optJSONArray("permanentRestrictions")?.let { arr ->
            val validAppKeys = PermanentRestrictionsManager.appFeatures.mapTo(mutableSetOf()) { it.key }
            val importedKeys = arr.toStringSet().filterTo(mutableSetOf()) { key ->
                key in validAppKeys ||
                    (key.startsWith("dpc:") && key.removePrefix("dpc:") !in SystemRestrictions.excludedKeys)
            }
            val currentKeys = PermanentRestrictionsManager.getPermanentKeys(context)
            if ((currentKeys - importedKeys).isNotEmpty()) return true
        }

        return false
    }

    private fun visualBlockingWouldLoosen(context: Context, obj: JSONObject): Boolean {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val curEnabled = prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)
        if (curEnabled && !obj.optBoolean("enabled", curEnabled)) return true

        val curTargets = prefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES,
            VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        val impTargets = obj.optJSONArray("targetPackages")?.toStringSet() ?: curTargets
        if (!impTargets.containsAll(curTargets)) return true

        val curCats = VisualBlockingSettings.sanitizeCategories(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, VisualBlockingSettings.DEFAULT_CATEGORIES)
        )
        val impCats = obj.optJSONArray("categories")?.toStringSet()
            ?.let { VisualBlockingSettings.sanitizeCategories(it) } ?: curCats
        if (!impCats.containsAll(curCats)) return true

        if (visualBlockingThresholdsWouldLoosen(context, obj)) return true

        val curRescan = VisualBlockingSettings.getRescanMs(prefs)
        val impRescan = parseRescanMsFromBackup(obj, curRescan)
        if (VisualBlockingSettings.isLooserRescan(impRescan, curRescan)) return true

        val curShowTriggers = prefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false)
        if (!curShowTriggers && obj.optBoolean("showTriggers", curShowTriggers)) return true

        val curSuspEnabled = prefs.getBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, false)
        if (curSuspEnabled && !obj.optBoolean("suspendEnabled", curSuspEnabled)) return true

        val curCount = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT, VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT)
        if (obj.optInt("suspendBlockCount", curCount).coerceAtLeast(1) > curCount) return true

        val curWindow = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES)
        if (obj.optInt("suspendWindowMinutes", curWindow).coerceAtLeast(1) < curWindow) return true

        val curDuration = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES)
        if (obj.optInt("suspendDurationMinutes", curDuration).coerceAtLeast(1) < curDuration) return true

        val curDisallowScreenshots = prefs.getBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, false)
        if (curDisallowScreenshots && !obj.optBoolean("disallowScreenshots", curDisallowScreenshots)) return true

        return false
    }

    private fun parseVisualBlockingThreshold(obj: JSONObject, fallback: Float): Float {
        val raw = obj.optDouble("threshold", Double.NaN)
        if (!raw.isFinite()) return fallback
        return raw.toFloat().coerceIn(0f, 1f)
    }

    private fun visualBlockingThresholdsWouldLoosen(context: Context, obj: JSONObject): Boolean {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val curThreshold = prefs.getFloat(VisualBlockingSettings.KEY_THRESHOLD, VisualBlockingSettings.DEFAULT_THRESHOLD)
        val impThreshold = parseVisualBlockingThreshold(obj, curThreshold)
        if (impThreshold > curThreshold + 0.0001f) return true

        val curOverrides = VisualBlockingSettings.parseCategoryThresholds(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS, null)
        )
        val impOverrides = parseCategoryThresholdsObj(obj.optJSONObject("categoryThresholds"))
        if ((curOverrides.keys + impOverrides.keys).any { cat ->
                val curEff = VisualBlockingSettings.effectiveThreshold(cat, curThreshold, curOverrides)
                val impEff = impOverrides[cat] ?: impThreshold
                impEff > curEff + 0.0001f
            }
        ) return true

        return false
    }

    private fun parseRescanMsFromBackup(obj: JSONObject, fallbackMs: Int): Int {
        if (obj.has("rescanMs")) {
            return VisualBlockingSettings.sanitizeRescanMs(obj.optInt("rescanMs", fallbackMs))
        }
        if (obj.has("rescanSeconds")) {
            val sec = obj.optInt("rescanSeconds", fallbackMs / 1000)
            return VisualBlockingSettings.sanitizeRescanMs(sec * 1000)
        }
        return fallbackMs
    }

    private fun impulseLockWouldLoosen(context: Context, obj: JSONObject): Boolean {
        val curChallenges = SecurityManager.getAccessChallenges(context).toSet()
        val impChallenges = obj.optJSONArray("accessChallenges").toStringSet()
            .mapNotNull { runCatching { SecurityManager.ChallengeType.valueOf(it) }.getOrNull() }
            .toSet()
        if (!impChallenges.containsAll(curChallenges)) return true

        val curTetris = SecurityManager.getTetrisMinutes(context)
        val impTetris = obj.optInt("tetrisMinutes", curTetris)
            .coerceIn(SecurityManager.TETRIS_MIN_MINUTES, SecurityManager.TETRIS_MAX_MINUTES)
        if (impTetris < curTetris) return true

        val curReadingCount = SecurityManager.getReadingCount(context)
        val impReadingCount = obj.optInt("readingCount", curReadingCount)
            .coerceAtLeast(SecurityManager.READING_MIN_COUNT)
        if (impReadingCount < curReadingCount) return true

        val curAction = SecurityManager.getImpulseAction(context)
        val impAction = obj.optString("impulseAction", curAction.name)
            .let { runCatching { SecurityManager.ImpulseAction.valueOf(it) }.getOrDefault(curAction) }
        if (curAction == SecurityManager.ImpulseAction.TIMER_AND_SUSPEND &&
            impAction == SecurityManager.ImpulseAction.TIMER_ONLY
        ) return true

        val curDuration = SecurityManager.getImpulseDurationMinutes(context)
        val impDuration = obj.optInt("impulseDurationMinutes", curDuration)
            .coerceIn(SecurityManager.IMPULSE_MIN_DURATION_MINUTES, SecurityManager.IMPULSE_MAX_DURATION_MINUTES)
        if (impDuration < curDuration) return true

        val curApps = SecurityManager.getImpulseSuspendedApps(context)
        val impApps = obj.optJSONArray("impulseSuspendedApps").toStringSet()
        if (!impApps.containsAll(curApps)) return true

        return false
    }

    private fun focusModeWouldLoosen(context: Context, obj: JSONObject): Boolean {
        val curFocus = FocusMode.getFocusMinutes(context)
        if (obj.optInt("focusMinutes", curFocus).coerceIn(FocusMode.FOCUS_MIN_MINUTES, FocusMode.FOCUS_MAX_MINUTES) < curFocus) return true

        val curShort = FocusMode.getShortBreakMinutes(context)
        if (obj.optInt("shortBreakMinutes", curShort).coerceIn(FocusMode.SHORT_BREAK_MIN_MINUTES, FocusMode.SHORT_BREAK_MAX_MINUTES) > curShort) return true

        val curLong = FocusMode.getLongBreakMinutes(context)
        if (obj.optInt("longBreakMinutes", curLong).coerceIn(FocusMode.LONG_BREAK_MIN_MINUTES, FocusMode.LONG_BREAK_MAX_MINUTES) > curLong) return true

        val curCycles = FocusMode.getCyclesBeforeLongBreak(context)
        if (obj.optInt("cyclesBeforeLongBreak", curCycles).coerceIn(FocusMode.CYCLES_MIN, FocusMode.CYCLES_MAX) < curCycles) return true

        if (FocusMode.isAutoStartFocus(context) && !obj.optBoolean("autoStartFocus", true)) return true
        if (!obj.optJSONArray("suspendedApps").toStringSet().containsAll(FocusMode.getApps(context))) return true
        if (!obj.optJSONArray("suspendedGroups").toStringSet().containsAll(FocusMode.getGroupIds(context))) return true

        val impRestrictions = obj.optJSONArray("focusRestrictions").toStringSet()
            .filterTo(mutableSetOf()) { it !in SystemRestrictions.excludedKeys }
        if (!impRestrictions.containsAll(FocusMode.getFocusRestrictions(context))) return true

        return false
    }

    private fun colorFiltersWouldLoosen(context: Context, obj: JSONObject): Boolean {
        val prefs = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
        ColorFilterSettings.migrate(prefs)
        val curEnabled = ColorFilterSettings.isEnabled(prefs)
        if (!curEnabled) return false

        if (!obj.optBoolean("enabled", curEnabled)) return true

        val curModes = ColorFilterSettings.loadModes(prefs)
        val impModes = obj.optJSONArray("modes")?.toStringSet()
            ?.mapNotNull { name -> ColorFilterMode.entries.firstOrNull { it.name == name } }
            ?.filter { it.isAvailable }
            ?.toSet() ?: curModes
        if (!impModes.containsAll(curModes)) return true

        val curIntensity = ColorFilterSettings.nightLightIntensity(prefs)
        if (obj.optInt("nightLightIntensity", curIntensity).coerceIn(0, ColorFilterSettings.MAX_NIGHT_LIGHT_INTENSITY) < curIntensity) return true

        val curTemp = ColorFilterSettings.nightLightTemperature(prefs)
        val impTemp = obj.optInt("nightLightTemperature", curTemp)
        if (impTemp in ColorFilterSettings.NIGHT_LIGHT_TEMPERATURES && impTemp > curTemp) return true

        val curExtraDim = ColorFilterSettings.extraDimLevel(prefs)
        if (obj.optInt("extraDimLevel", curExtraDim).coerceIn(0, 100) < curExtraDim) return true

        val perModeObj = obj.optJSONObject("perMode")
        ColorFilterMode.entries.forEach { mode ->
            if (mode !in curModes) return@forEach
            val mObj = perModeObj?.optJSONObject(mode.name) ?: return@forEach
            val curWindows = ColorFilterSettings.loadWindows(prefs, mode)
            val impWindows = decodeTimeWindowList(mObj.optJSONArray("windows"))
            if (isLooserActiveFilterWindows(curWindows, impWindows)) return true

            val curCov = ColorFilterSettings.loadCoverage(prefs, mode)
            val impScope = mObj.optString("scope", curCov.scope.name)
                .let { name -> ColorFilterScope.entries.firstOrNull { it.name == name } ?: curCov.scope }
            val impCov = ColorFilterScope.Coverage(
                scope = impScope,
                excludedApps = mObj.optJSONArray("excludedApps").toStringSet(),
                onlyApps = mObj.optJSONArray("onlyApps").toStringSet()
            )
            if (ColorFilterScope.isLoosening(curCov, impCov)) return true

            if (mObj.has("alwaysOnApps")) {
                val curAlwaysOn = ColorFilterSettings.loadAlwaysOnApps(prefs, mode)
                val impAlwaysOn = mObj.optJSONArray("alwaysOnApps").toStringSet()
                if (ColorFilterSettings.isLooseningAlwaysOn(curAlwaysOn, impAlwaysOn)) return true
            }
        }
        return false
    }

    // -------------------------------------------------------------------------
    // Export helpers
    // -------------------------------------------------------------------------

    private fun exportSystemRestrictions(env: Environment): JSONObject = JSONObject().apply {
        put("dpcRestrictions", JSONArray(env.getActiveDpcRestrictions().sorted()))
        env.getPrivateDns()?.let { put("privateDns", it) }
        val texts = env.readDeviceOwnerTexts()
        put("deviceOwnerTexts", JSONObject().apply {
            put("organizationName", texts.organizationName)
            put("lockScreenInfo", texts.lockScreenInfo)
            put("shortSupportMessage", texts.shortSupportMessage)
            put("longSupportMessage", texts.longSupportMessage)
            put("startUserSessionMessage", texts.startUserSessionMessage)
            put("endUserSessionMessage", texts.endUserSessionMessage)
        })
    }

    private fun exportAppPolicies(context: Context, env: Environment): JSONObject = JSONObject().apply {
        val hiddenPrefs = context.getSharedPreferences(HIDDEN_APPS_PREFS, Context.MODE_PRIVATE)
        val blockedApps = hiddenPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()).orEmpty().sorted()
        put("blockedApps", JSONArray(blockedApps))

        val manualSuspPrefs = context.getSharedPreferences(MANUAL_SUSPENSIONS_PREFS, Context.MODE_PRIVATE)
        val suspendedApps = manualSuspPrefs.all.mapNotNull { (pkg, v) -> if (v == true) pkg else null }.sorted()
        put("suspendedApps", JSONArray(suspendedApps))

        put("uninstallBlockedApps", JSONArray(env.getUninstallBlockedPackages(context).sorted()))

        val updateBlockedPrefs = context.getSharedPreferences(UPDATE_BLOCKED_APPS_PREFS, Context.MODE_PRIVATE)
        val updateBlockedApps = updateBlockedPrefs.getStringSet(KEY_UPDATE_BLOCKED_PACKAGES, emptySet()).orEmpty().sorted()
        put("updateBlockedApps", JSONArray(updateBlockedApps))

        val dailyLimits = context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE)
        val weeklyLimits = context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
        val limitsObj = JSONObject()
        AppTimeLimits.readAll(dailyLimits, weeklyLimits).forEach { (pkg, limit) ->
            limitsObj.put(pkg, JSONObject().apply {
                put("daily", limit.dailyMinutes)
                limit.weeklyMinutes?.let { put("weekly", JSONArray(it)) }
            })
        }
        put("timeLimits", limitsObj)

        val dailyWindows = context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE)
        val weeklyWindows = context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
        val windowsObj = JSONObject()
        AppTimeWindows.readAll(dailyWindows, weeklyWindows).forEach { (pkg, windows) ->
            windowsObj.put(pkg, JSONObject().apply {
                put("daily", AppTimeWindows.encodeList(windows.dailyWindows))
                windows.weeklyWindows?.let { put("weekly", AppTimeWindows.encodeWeekly(it)) }
            })
        }
        put("timeWindows", windowsObj)

        val reopenPrefs = context.getSharedPreferences(REOPEN_TIMES_PREFS, Context.MODE_PRIVATE)
        val reopenObj = JSONObject()
        reopenPrefs.all.forEach { (pkg, value) ->
            val sec = (value as? Int) ?: 0
            if (sec > 0) reopenObj.put(pkg, sec)
        }
        put("reopenTimes", reopenObj)

        val bgPrefs = context.getSharedPreferences(AppBackgroundMediaSettings.PREFS_NAME, Context.MODE_PRIVATE)
        put("backgroundMediaApps", JSONArray(AppBackgroundMediaSettings.readAll(bgPrefs).sorted()))

        val groupsRaw = context.getSharedPreferences(AppGroupRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .getString("groups", null)
        put("groups", if (!groupsRaw.isNullOrBlank()) JSONArray(groupsRaw) else JSONArray())
    }

    private fun exportBrowserRestrictions(context: Context): JSONObject = JSONObject().apply {
        val prefs = context.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("blocked_lists_json", null)
        put("blockedLists", if (!raw.isNullOrBlank()) JSONArray(raw) else JSONArray())
    }

    private fun exportVisualBlocking(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val targetPackages = prefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES,
            VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        val categories = VisualBlockingSettings.sanitizeCategories(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, VisualBlockingSettings.DEFAULT_CATEGORIES)
        )
        val categoryThresholds = VisualBlockingSettings.parseCategoryThresholds(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS, null)
        )
        val overridesObj = JSONObject()
        categoryThresholds.forEach { (cat, value) -> overridesObj.put(cat, value.toDouble()) }

        return JSONObject().apply {
            put("enabled", prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false))
            put("targetPackages", JSONArray(targetPackages.sorted()))
            put("categories", JSONArray(categories.sorted()))
            put("threshold", prefs.getFloat(VisualBlockingSettings.KEY_THRESHOLD, VisualBlockingSettings.DEFAULT_THRESHOLD).toDouble())
            put("categoryThresholds", overridesObj)
            put("rescanMs", VisualBlockingSettings.getRescanMs(prefs))
            put("showTriggers", prefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false))
            put("suspendEnabled", prefs.getBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, false))
            put("suspendBlockCount", prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT, VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT))
            put("suspendWindowMinutes", prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES))
            put("suspendDurationMinutes", prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES))
            put("disallowScreenshots", prefs.getBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, false))
        }
    }

    private fun exportBlockedWords(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        return JSONObject().apply {
            put("words", JSONArray(prefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet()).orEmpty().sorted()))
            put("targetPackages", JSONArray(prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()).orEmpty().sorted()))
            put("suspendEnabled", prefs.getBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, false))
            put("suspendBlockCount", prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT, BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT))
            put("suspendWindowMinutes", prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES))
            put("suspendDurationMinutes", prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES))
        }
    }

    private fun exportScreenBlocker(context: Context): JSONObject {
        val rules = ScreenBlockerRepository.getRules(context, forceRefresh = true)
        return JSONObject().apply {
            put("rules", JSONArray(ScreenBlockerRepository.encodeRules(rules)))
        }
    }

    private fun exportImpulseLock(context: Context): JSONObject = JSONObject().apply {
        put("accessChallenges", JSONArray(SecurityManager.getAccessChallenges(context).map { it.name }))
        put("tetrisMinutes", SecurityManager.getTetrisMinutes(context))
        put("tetrisSound", SecurityManager.isTetrisSoundEnabled(context))
        put("readingSource", SecurityManager.getReadingSource(context).name)
        put("readingLanguage", SecurityManager.getReadingLanguage(context).name)
        put("readingCount", SecurityManager.getReadingCount(context))
        val customArr = JSONArray()
        SecurityManager.getCustomReadingPassages(context).forEach { p ->
            customArr.put(JSONObject().put("text", p.text).put("source", p.source))
        }
        put("customPassages", customArr)
        put("impulseAction", SecurityManager.getImpulseAction(context).name)
        put("impulseDurationMinutes", SecurityManager.getImpulseDurationMinutes(context))
        put("impulseSuspendedApps", JSONArray(SecurityManager.getImpulseSuspendedApps(context).sorted()))
    }

    private fun exportFocusMode(context: Context): JSONObject = JSONObject().apply {
        put("focusMinutes", FocusMode.getFocusMinutes(context))
        put("shortBreakMinutes", FocusMode.getShortBreakMinutes(context))
        put("longBreakMinutes", FocusMode.getLongBreakMinutes(context))
        put("cyclesBeforeLongBreak", FocusMode.getCyclesBeforeLongBreak(context))
        put("autoStartFocus", FocusMode.isAutoStartFocus(context))
        put("soundEnabled", FocusMode.isSoundEnabled(context))
        put("vibrationEnabled", FocusMode.isVibrationEnabled(context))
        put("suspendedApps", JSONArray(FocusMode.getApps(context).sorted()))
        put("suspendedGroups", JSONArray(FocusMode.getGroupIds(context).sorted()))
        put("focusRestrictions", JSONArray(FocusMode.getFocusRestrictions(context).sorted()))
    }

    private fun exportColorFilters(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
        ColorFilterSettings.migrate(prefs)
        val perMode = JSONObject()
        ColorFilterMode.entries.forEach { mode ->
            perMode.put(mode.name, JSONObject().apply {
                put("windows", AppTimeWindows.encodeList(ColorFilterSettings.loadWindows(prefs, mode)))
                put("scope", ColorFilterSettings.loadScope(prefs, mode).name)
                put("excludedApps", JSONArray(ColorFilterSettings.loadExcludedApps(prefs, mode).sorted()))
                put("onlyApps", JSONArray(ColorFilterSettings.loadOnlyApps(prefs, mode).sorted()))
                put("alwaysOnApps", JSONArray(ColorFilterSettings.loadAlwaysOnApps(prefs, mode).sorted()))
            })
        }
        return JSONObject().apply {
            put("enabled", ColorFilterSettings.isEnabled(prefs))
            put("modes", JSONArray(ColorFilterSettings.loadModes(prefs).map { it.name }.sorted()))
            put("nightLightIntensity", ColorFilterSettings.nightLightIntensity(prefs))
            put("nightLightTemperature", ColorFilterSettings.nightLightTemperature(prefs))
            put("extraDimLevel", ColorFilterSettings.extraDimLevel(prefs))
            put("perMode", perMode)
        }
    }

    private fun exportUsageWarnings(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(UsageWarningSettings.PREFS_NAME, Context.MODE_PRIVATE)
        return JSONObject().apply {
            put("enabled", prefs.getBoolean(UsageWarningSettings.KEY_ENABLED, UsageWarningSettings.DEFAULT_ENABLED))
            put("stages", JSONArray(UsageWarningSettings.encodeStages(UsageWarningSettings.loadOrSeedStages(prefs))))
        }
    }

    private fun exportTrustedApps(context: Context): JSONObject = JSONObject().apply {
        put("packages", JSONArray(TrustedApps.getPackages(context).sorted()))
        put("launcherEntryEnabled", TrustedApps.isLauncherEntryEnabled(context))
        val limits = JSONObject()
        TrustedApps.Limit.entries.forEach { limit ->
            limits.put(limit.key, TrustedApps.get(context, limit))
        }
        put("limits", limits)
    }

    private fun exportHideApps(context: Context): JSONObject = JSONObject().apply {
        put("selectedPackages", JSONArray(HiddenAppsManager.getSelectedPackages(context).sorted()))
        put("hidingActive", HiddenAppsManager.isHidingActive(context))
    }

    private fun exportPreferences(context: Context, env: Environment): JSONObject {
        val theme = ThemeSettings.load(context)
        return JSONObject().apply {
            put("keepAliveEnabled", AccessibilityKeepAliveSettings.isEnabled(context))
            put("shuffleKeyboard", SecurityManager.isShuffleKeyboardEnabled(context))
            put("calendarDisguise", CalendarDisguiseManager.isEnabled(context))
            put("themeMode", theme.mode.id)
            put("themePreset", theme.preset.id)
            put("pureBlack", theme.pureBlack)
            put("language", env.getLocale(context))
        }
    }

    // -------------------------------------------------------------------------
    // Import helpers
    // -------------------------------------------------------------------------

    private fun importSystemRestrictions(
        context: Context,
        obj: JSONObject,
        isDo: Boolean,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val importedDpc = obj.optJSONArray("dpcRestrictions").toStringSet()
            .filterTo(mutableSetOf()) { it !in SystemRestrictions.excludedKeys }
        val currentDpc = env.getActiveDpcRestrictions()

        if (importedDpc.isNotEmpty() || currentDpc.isNotEmpty()) {
            if (!isDo && importedDpc.isNotEmpty()) {
                skipped.add(SkippedItem(SettingKey.DPC_RESTRICTIONS, SkipReason.REQUIRES_DEVICE_OWNER))
            } else if (isDo) {
                val toAdd = importedDpc - currentDpc
                val toRemove = currentDpc - importedDpc
                var anyApplied = false
                toAdd.forEach { key ->
                    if (env.addDpcRestriction(key)) {
                        anyApplied = true
                    } else {
                        skipped.add(SkippedItem(SettingKey.DPC_RESTRICTIONS, SkipReason.APPLY_FAILED, key))
                    }
                }
                val permBlocked = mutableListOf<String>()
                val looserBlocked = mutableListOf<String>()
                toRemove.forEach { key ->
                    when {
                        PermanentRestrictionsManager.isDpcPermanent(context, key) -> permBlocked.add(key)
                        allowLoosening -> {
                            if (env.clearDpcRestriction(key)) anyApplied = true
                            else skipped.add(SkippedItem(SettingKey.DPC_RESTRICTIONS, SkipReason.APPLY_FAILED, key))
                        }
                        else -> looserBlocked.add(key)
                    }
                }
                if (anyApplied) applied.add(SettingKey.DPC_RESTRICTIONS)
                if (permBlocked.isNotEmpty()) {
                    skipped.add(SkippedItem(SettingKey.DPC_RESTRICTIONS, SkipReason.PROTECTED_BY_PERMANENT, permBlocked.sorted().joinToString(", ")))
                }
                if (looserBlocked.isNotEmpty()) {
                    skipped.add(SkippedItem(SettingKey.DPC_RESTRICTIONS, SkipReason.LOOSER_THAN_CURRENT, looserBlocked.sorted().joinToString(", ")))
                }
            }
        }

        val importedDns = obj.optString("privateDns", "").trim().ifEmpty { null }
        val currentDns = env.getPrivateDns()?.trim()?.ifEmpty { null }
        if (importedDns != currentDns) {
            when {
                !isDo && importedDns != null -> {
                    skipped.add(SkippedItem(SettingKey.PRIVATE_DNS, SkipReason.REQUIRES_DEVICE_OWNER, importedDns))
                }
                currentDns != null && PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_DNS_SETTINGS) -> {
                    skipped.add(SkippedItem(SettingKey.PRIVATE_DNS, SkipReason.PROTECTED_BY_PERMANENT, currentDns))
                }
                currentDns != null && !allowLoosening -> {
                    skipped.add(SkippedItem(SettingKey.PRIVATE_DNS, SkipReason.LOOSER_THAN_CURRENT, currentDns))
                }
                importedDns != null && isDo -> {
                    if (env.setPrivateDns(importedDns)) applied.add(SettingKey.PRIVATE_DNS)
                    else skipped.add(SkippedItem(SettingKey.PRIVATE_DNS, SkipReason.APPLY_FAILED, importedDns))
                }
                importedDns == null && currentDns != null && isDo && allowLoosening -> {
                    if (env.clearPrivateDns()) applied.add(SettingKey.PRIVATE_DNS)
                    else skipped.add(SkippedItem(SettingKey.PRIVATE_DNS, SkipReason.APPLY_FAILED, currentDns))
                }
            }
        }

        obj.optJSONObject("deviceOwnerTexts")?.let { textsObj ->
            val fields = listOf(
                DeviceOwnerTextManager.Field.ORGANIZATION_NAME to textsObj.optString("organizationName", ""),
                DeviceOwnerTextManager.Field.LOCK_SCREEN_INFO to textsObj.optString("lockScreenInfo", ""),
                DeviceOwnerTextManager.Field.SHORT_SUPPORT_MESSAGE to textsObj.optString("shortSupportMessage", ""),
                DeviceOwnerTextManager.Field.LONG_SUPPORT_MESSAGE to textsObj.optString("longSupportMessage", ""),
                DeviceOwnerTextManager.Field.START_USER_SESSION_MESSAGE to textsObj.optString("startUserSessionMessage", ""),
                DeviceOwnerTextManager.Field.END_USER_SESSION_MESSAGE to textsObj.optString("endUserSessionMessage", "")
            )
            val hasAnyImportedText = fields.any { it.second.isNotBlank() }
            if (hasAnyImportedText) {
                if (!isDo) {
                    skipped.add(SkippedItem(SettingKey.DEVICE_OWNER_TEXTS, SkipReason.REQUIRES_DEVICE_OWNER))
                } else {
                    var anyUpdated = false
                    fields.forEach { (field, value) ->
                        if (value.isNotBlank() && env.updateDeviceOwnerText(field, value)) {
                            anyUpdated = true
                        }
                    }
                    if (anyUpdated) applied.add(SettingKey.DEVICE_OWNER_TEXTS)
                }
            }
        }
    }

    private fun importAppPolicies(
        context: Context,
        obj: JSONObject,
        isDo: Boolean,
        allowLoosening: Boolean,
        installedPackages: Set<String>,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val selfPkg = context.packageName

        // 1. Blocked (hidden) apps
        val importedBlocked = obj.optJSONArray("blockedApps").toStringSet() - selfPkg
        val hiddenPrefs = context.getSharedPreferences(HIDDEN_APPS_PREFS, Context.MODE_PRIVATE)
        val currentBlocked = hiddenPrefs.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()).orEmpty()
        val toUnblock = currentBlocked - importedBlocked
        val toBlock = importedBlocked - currentBlocked
        if (toBlock.isNotEmpty() || toUnblock.isNotEmpty()) {
            if (!isDo) {
                if (toBlock.isNotEmpty()) skipped.add(SkippedItem(SettingKey.BLOCKED_APPS, SkipReason.REQUIRES_DEVICE_OWNER))
            } else {
                var anyApplied = false
                val notInstalled = mutableListOf<String>()
                toBlock.forEach { pkg ->
                    if (pkg !in installedPackages) notInstalled.add(pkg)
                    else if (env.setAppHidden(pkg, true)) anyApplied = true
                    else skipped.add(SkippedItem(SettingKey.BLOCKED_APPS, SkipReason.APPLY_FAILED, pkg))
                }
                if (toUnblock.isNotEmpty()) {
                    if (allowLoosening) {
                        toUnblock.forEach { pkg ->
                            if (env.setAppHidden(pkg, false)) anyApplied = true
                        }
                    } else {
                        skipped.add(SkippedItem(SettingKey.BLOCKED_APPS, SkipReason.LOOSER_THAN_CURRENT, toUnblock.sorted().joinToString(", ")))
                    }
                }
                if (anyApplied) applied.add(SettingKey.BLOCKED_APPS)
                if (notInstalled.isNotEmpty()) {
                    skipped.add(SkippedItem(SettingKey.BLOCKED_APPS, SkipReason.APP_NOT_INSTALLED, notInstalled.sorted().joinToString(", ")))
                }
            }
        }

        // 2. Manually suspended apps
        val importedSuspended = obj.optJSONArray("suspendedApps").toStringSet() - selfPkg
        val suspPrefs = context.getSharedPreferences(MANUAL_SUSPENSIONS_PREFS, Context.MODE_PRIVATE)
        val currentSuspended = suspPrefs.all.mapNotNull { (pkg, v) -> if (v == true) pkg else null }.toSet()
        val toUnsuspend = currentSuspended - importedSuspended
        val toSuspend = importedSuspended - currentSuspended
        if (toSuspend.isNotEmpty() || toUnsuspend.isNotEmpty()) {
            if (!isDo) {
                if (toSuspend.isNotEmpty()) skipped.add(SkippedItem(SettingKey.SUSPENDED_APPS, SkipReason.REQUIRES_DEVICE_OWNER))
            } else {
                var anyApplied = false
                val notInstalled = mutableListOf<String>()
                toSuspend.forEach { pkg ->
                    if (pkg !in installedPackages) notInstalled.add(pkg)
                    else if (env.setAppSuspended(pkg, true)) anyApplied = true
                    else skipped.add(SkippedItem(SettingKey.SUSPENDED_APPS, SkipReason.APPLY_FAILED, pkg))
                }
                if (toUnsuspend.isNotEmpty()) {
                    if (allowLoosening) {
                        toUnsuspend.forEach { pkg ->
                            if (env.setAppSuspended(pkg, false)) anyApplied = true
                        }
                    } else {
                        skipped.add(SkippedItem(SettingKey.SUSPENDED_APPS, SkipReason.LOOSER_THAN_CURRENT, toUnsuspend.sorted().joinToString(", ")))
                    }
                }
                if (anyApplied) applied.add(SettingKey.SUSPENDED_APPS)
                if (notInstalled.isNotEmpty()) {
                    skipped.add(SkippedItem(SettingKey.SUSPENDED_APPS, SkipReason.APP_NOT_INSTALLED, notInstalled.sorted().joinToString(", ")))
                }
            }
        }

        // 3. Uninstall-blocked apps
        val importedUninstallBlocked = obj.optJSONArray("uninstallBlockedApps").toStringSet() - selfPkg
        val currentUninstallBlocked = env.getUninstallBlockedPackages(context)
        val toAllowUninstall = currentUninstallBlocked - importedUninstallBlocked
        val toBlockUninstall = importedUninstallBlocked - currentUninstallBlocked
        if (toBlockUninstall.isNotEmpty() || toAllowUninstall.isNotEmpty()) {
            if (!isDo) {
                if (toBlockUninstall.isNotEmpty()) skipped.add(SkippedItem(SettingKey.UNINSTALL_BLOCKED_APPS, SkipReason.REQUIRES_DEVICE_OWNER))
            } else {
                var anyApplied = false
                val notInstalled = mutableListOf<String>()
                toBlockUninstall.forEach { pkg ->
                    if (pkg !in installedPackages) notInstalled.add(pkg)
                    else if (env.setUninstallBlocked(pkg, true)) anyApplied = true
                    else skipped.add(SkippedItem(SettingKey.UNINSTALL_BLOCKED_APPS, SkipReason.APPLY_FAILED, pkg))
                }
                if (toAllowUninstall.isNotEmpty()) {
                    if (allowLoosening) {
                        toAllowUninstall.forEach { pkg ->
                            if (env.setUninstallBlocked(pkg, false)) anyApplied = true
                        }
                    } else {
                        skipped.add(SkippedItem(SettingKey.UNINSTALL_BLOCKED_APPS, SkipReason.LOOSER_THAN_CURRENT, toAllowUninstall.sorted().joinToString(", ")))
                    }
                }
                if (anyApplied) applied.add(SettingKey.UNINSTALL_BLOCKED_APPS)
                if (notInstalled.isNotEmpty()) {
                    skipped.add(SkippedItem(SettingKey.UNINSTALL_BLOCKED_APPS, SkipReason.APP_NOT_INSTALLED, notInstalled.sorted().joinToString(", ")))
                }
            }
        }

        // 3b. Update-blocked apps
        if (obj.has("updateBlockedApps")) {
            val updateBlockedPrefs = context.getSharedPreferences(UPDATE_BLOCKED_APPS_PREFS, Context.MODE_PRIVATE)
            val currentUpdateBlocked = updateBlockedPrefs.getStringSet(KEY_UPDATE_BLOCKED_PACKAGES, emptySet()).orEmpty()
            val importedUpdateBlocked = obj.optJSONArray("updateBlockedApps").toStringSet() - selfPkg
            val toAllowUpdate = currentUpdateBlocked - importedUpdateBlocked
            val toBlockUpdate = importedUpdateBlocked - currentUpdateBlocked
            if (toBlockUpdate.isNotEmpty() || toAllowUpdate.isNotEmpty()) {
                val updated = currentUpdateBlocked.toMutableSet()
                var anyApplied = false
                val notInstalled = mutableListOf<String>()
                toBlockUpdate.forEach { pkg ->
                    if (pkg !in installedPackages) notInstalled.add(pkg)
                    else {
                        updated.add(pkg)
                        anyApplied = true
                    }
                }
                if (toAllowUpdate.isNotEmpty()) {
                    if (allowLoosening) {
                        updated.removeAll(toAllowUpdate)
                        anyApplied = true
                    } else {
                        skipped.add(
                            SkippedItem(
                                SettingKey.UPDATE_BLOCKED_APPS,
                                SkipReason.LOOSER_THAN_CURRENT,
                                toAllowUpdate.sorted().joinToString(", ")
                            )
                        )
                    }
                }
                if (anyApplied) {
                    updateBlockedPrefs.edit { putStringSet(KEY_UPDATE_BLOCKED_PACKAGES, updated) }
                    AppRepository.invalidateCache()
                    applied.add(SettingKey.UPDATE_BLOCKED_APPS)
                }
                if (notInstalled.isNotEmpty()) {
                    skipped.add(
                        SkippedItem(
                            SettingKey.UPDATE_BLOCKED_APPS,
                            SkipReason.APP_NOT_INSTALLED,
                            notInstalled.sorted().joinToString(", ")
                        )
                    )
                }
            }
        }

        // 4. Per-app time limits
        val dailyLimits = context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE)
        val weeklyLimits = context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
        val currentLimits = AppTimeLimits.readAll(dailyLimits, weeklyLimits)
        val importedLimits = parseImportedTimeLimits(obj.optJSONObject("timeLimits"), selfPkg)
        var anyLimitApplied = false
        val looserLimitPkgs = mutableListOf<String>()
        (currentLimits.keys + importedLimits.keys).forEach { pkg ->
            val current = currentLimits[pkg] ?: TimeLimit.NONE
            val imported = importedLimits[pkg] ?: TimeLimit.NONE
            if (current == imported) return@forEach
            if (!allowLoosening && isLooserLimit(current, imported)) {
                looserLimitPkgs.add(pkg)
            } else {
                AppTimeLimits.write(dailyLimits, weeklyLimits, pkg, imported)
                anyLimitApplied = true
            }
        }
        if (anyLimitApplied) applied.add(SettingKey.APP_TIME_LIMITS)
        if (looserLimitPkgs.isNotEmpty()) {
            skipped.add(SkippedItem(SettingKey.APP_TIME_LIMITS, SkipReason.LOOSER_THAN_CURRENT, looserLimitPkgs.sorted().joinToString(", ")))
        }

        // 5. Per-app time windows
        val dailyWindows = context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE)
        val weeklyWindows = context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE)
        val currentWindows = AppTimeWindows.readAll(dailyWindows, weeklyWindows)
        val importedWindows = parseImportedTimeWindows(obj.optJSONObject("timeWindows"), selfPkg)
        var anyWindowApplied = false
        val looserWindowPkgs = mutableListOf<String>()
        (currentWindows.keys + importedWindows.keys).forEach { pkg ->
            val current = currentWindows[pkg] ?: TimeWindows.NONE
            val imported = importedWindows[pkg] ?: TimeWindows.NONE
            if (current == imported) return@forEach
            if (!allowLoosening && isLooserWindows(current, imported)) {
                looserWindowPkgs.add(pkg)
            } else {
                AppTimeWindows.write(dailyWindows, weeklyWindows, pkg, imported)
                anyWindowApplied = true
            }
        }
        if (anyWindowApplied) applied.add(SettingKey.APP_TIME_WINDOWS)
        if (looserWindowPkgs.isNotEmpty()) {
            skipped.add(SkippedItem(SettingKey.APP_TIME_WINDOWS, SkipReason.LOOSER_THAN_CURRENT, looserWindowPkgs.sorted().joinToString(", ")))
        }

        // 6. Per-app reopen cooldown
        val reopenPrefs = context.getSharedPreferences(REOPEN_TIMES_PREFS, Context.MODE_PRIVATE)
        val currentReopen = reopenPrefs.all.mapNotNull { (k, v) ->
            val sec = (v as? Int) ?: 0
            if (sec > 0) k to sec else null
        }.toMap()
        val importedReopenObj = obj.optJSONObject("reopenTimes")
        val importedReopen = mutableMapOf<String, Int>()
        importedReopenObj?.keys()?.forEach { pkg ->
            if (pkg == selfPkg) return@forEach
            val sec = importedReopenObj.optInt(pkg, 0)
            if (sec > 0) importedReopen[pkg] = sec
        }
        var anyReopenApplied = false
        val looserReopenPkgs = mutableListOf<String>()
        (currentReopen.keys + importedReopen.keys).forEach { pkg ->
            val current = currentReopen[pkg] ?: 0
            val imported = importedReopen[pkg] ?: 0
            if (current == imported) return@forEach
            if (!allowLoosening && imported < current) {
                looserReopenPkgs.add(pkg)
            } else {
                reopenPrefs.edit {
                    if (imported > 0) putInt(pkg, imported) else remove(pkg)
                }
                anyReopenApplied = true
            }
        }
        if (anyReopenApplied) applied.add(SettingKey.APP_REOPEN_COOLDOWN)
        if (looserReopenPkgs.isNotEmpty()) {
            skipped.add(SkippedItem(SettingKey.APP_REOPEN_COOLDOWN, SkipReason.LOOSER_THAN_CURRENT, looserReopenPkgs.sorted().joinToString(", ")))
        }

        // 7. Per-app background media tracking
        val bgPrefs = context.getSharedPreferences(AppBackgroundMediaSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val currentBg = AppBackgroundMediaSettings.readAll(bgPrefs)
        val importedBg = obj.optJSONArray("backgroundMediaApps").toStringSet() - selfPkg
        val removedBg = currentBg - importedBg
        val addedBg = importedBg - currentBg
        var anyBgApplied = false
        if (addedBg.isNotEmpty()) {
            addedBg.forEach { AppBackgroundMediaSettings.setEnabled(bgPrefs, it, true) }
            anyBgApplied = true
        }
        if (removedBg.isNotEmpty()) {
            if (allowLoosening) {
                removedBg.forEach { AppBackgroundMediaSettings.setEnabled(bgPrefs, it, false) }
                anyBgApplied = true
            } else {
                skipped.add(SkippedItem(SettingKey.APP_BACKGROUND_MEDIA, SkipReason.LOOSER_THAN_CURRENT, removedBg.sorted().joinToString(", ")))
            }
        }
        if (anyBgApplied) applied.add(SettingKey.APP_BACKGROUND_MEDIA)

        // 8. App groups
        obj.optJSONArray("groups")?.let { groupsArr ->
            importAppGroups(context, groupsArr, allowLoosening, env, applied, skipped)
        }
    }

    private fun importAppGroups(
        context: Context,
        groupsArr: JSONArray,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val prefs = context.getSharedPreferences(AppGroupRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val currentGroups = decodeGroups(prefs.getString("groups", null))
        val importedGroups = decodeGroups(groupsArr.toString())
        if (currentGroups.isEmpty() && importedGroups.isEmpty()) return

        if (allowLoosening) {
            if (importedGroups != currentGroups) {
                prefs.edit { putString("groups", encodeGroups(importedGroups)) }
                env.refreshAppGroupsCache()
                applied.add(SettingKey.APP_GROUPS)
            }
            return
        }

        val currentById = currentGroups.associateBy { it.id }
        val importedById = importedGroups.associateBy { it.id }
        val merged = mutableListOf<AppGroup>()
        var anyApplied = false
        val looserGroupNames = mutableListOf<String>()

        currentGroups.forEach { current ->
            val imported = importedById[current.id]
            if (imported == null) {
                if (current.timeLimit.isSet || current.timeWindows.isSet || current.trackBackgroundMedia) {
                    looserGroupNames.add(current.name)
                }
                merged.add(current)
            } else {
                val isLooser = isLooserLimit(current.timeLimit, imported.timeLimit) ||
                    isLooserWindows(current.timeWindows, imported.timeWindows) ||
                    !imported.packageNames.containsAll(current.packageNames) ||
                    (current.trackBackgroundMedia && !imported.trackBackgroundMedia)
                if (isLooser) {
                    looserGroupNames.add(current.name)
                    merged.add(current)
                } else {
                    if (imported != current) anyApplied = true
                    merged.add(imported)
                }
            }
        }

        val alreadyClaimedPackages = merged.flatMapTo(mutableSetOf()) { it.packageNames }
        importedGroups.forEach { imported ->
            if (imported.id !in currentById) {
                val availablePackages = imported.packageNames - alreadyClaimedPackages
                merged.add(imported.copy(packageNames = availablePackages))
                alreadyClaimedPackages.addAll(availablePackages)
                anyApplied = true
            }
        }

        if (anyApplied) {
            prefs.edit { putString("groups", encodeGroups(merged)) }
            env.refreshAppGroupsCache()
            applied.add(SettingKey.APP_GROUPS)
        }
        if (looserGroupNames.isNotEmpty()) {
            skipped.add(SkippedItem(SettingKey.APP_GROUPS, SkipReason.LOOSER_THAN_CURRENT, looserGroupNames.joinToString(", ")))
        }
    }

    private fun importBrowserRestrictions(
        context: Context,
        obj: JSONObject,
        isDo: Boolean,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val prefs = context.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
        val currentLists = decodeBlockedLists(prefs.getString("blocked_lists_json", null))
        val importedLists = decodeBlockedLists(obj.optJSONArray("blockedLists")?.toString())

        if (currentLists.isEmpty() && importedLists.isEmpty()) return

        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS)
        val canLoosen = allowLoosening && !isPermanent

        if (canLoosen) {
            if (importedLists != currentLists) {
                prefs.edit { putString("blocked_lists_json", encodeBlockedLists(importedLists)) }
                if (isDo) {
                    env.applyBrowserRestrictions(context)
                    applied.add(SettingKey.BROWSER_RESTRICTIONS)
                } else {
                    skipped.add(SkippedItem(SettingKey.BROWSER_RESTRICTIONS, SkipReason.REQUIRES_DEVICE_OWNER))
                }
            }
            return
        }

        val currentAllSites = currentLists.flatMapTo(mutableSetOf()) { it.sites }
        val importedAllSites = importedLists.flatMapTo(mutableSetOf()) { it.sites }
        val omittedSites = currentAllSites - importedAllSites

        if (omittedSites.isNotEmpty()) {
            skipped.add(
                SkippedItem(
                    SettingKey.BROWSER_RESTRICTIONS,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }

        val mergedById = linkedMapOf<String, BlockedList>()
        currentLists.forEach { mergedById[it.id] = it }
        var changed = false
        importedLists.forEach { imported ->
            val existing = mergedById[imported.id]
            if (existing == null) {
                mergedById[imported.id] = imported
                changed = true
            } else {
                val unionSites = (existing.sites + imported.sites).distinct()
                if (unionSites != existing.sites || imported.title != existing.title) {
                    mergedById[imported.id] = existing.copy(title = imported.title, sites = unionSites)
                    changed = true
                }
            }
        }

        if (changed) {
            prefs.edit { putString("blocked_lists_json", encodeBlockedLists(mergedById.values.toList())) }
            if (isDo) {
                env.applyBrowserRestrictions(context)
                applied.add(SettingKey.BROWSER_RESTRICTIONS)
            } else {
                skipped.add(SkippedItem(SettingKey.BROWSER_RESTRICTIONS, SkipReason.REQUIRES_DEVICE_OWNER))
            }
        }
    }

    private fun importVisualBlocking(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_VISUAL_BLOCKING)
        val canLoosen = allowLoosening && !isPermanent

        val currentEnabled = prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)
        val currentTargets = prefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES,
            VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        val currentCategories = VisualBlockingSettings.sanitizeCategories(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, VisualBlockingSettings.DEFAULT_CATEGORIES)
        )
        val currentThreshold = prefs.getFloat(VisualBlockingSettings.KEY_THRESHOLD, VisualBlockingSettings.DEFAULT_THRESHOLD)
        val currentOverrides = VisualBlockingSettings.parseCategoryThresholds(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS, null)
        )
        val currentRescan = VisualBlockingSettings.getRescanMs(prefs)
        val currentShowTriggers = prefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false)
        val currentSuspendEnabled = prefs.getBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, false)
        val currentSuspendCount = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT, VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT)
        val currentSuspendWindow = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES)
        val currentSuspendDuration = prefs.getInt(VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES, VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES)
        val currentDisallowScreenshots = prefs.getBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, false)

        var anyApplied = false
        var anyBlockedLoosening = false

        val importedEnabled = obj.optBoolean("enabled", currentEnabled)
        val newEnabled = if (!canLoosen && currentEnabled && !importedEnabled) {
            anyBlockedLoosening = true
            true
        } else {
            if (importedEnabled != currentEnabled) anyApplied = true
            importedEnabled
        }

        val importedTargets = obj.optJSONArray("targetPackages")?.toStringSet() ?: currentTargets
        val newTargets = if (!canLoosen && !importedTargets.containsAll(currentTargets)) {
            anyBlockedLoosening = true
            currentTargets + importedTargets
        } else {
            importedTargets
        }
        if (newTargets != currentTargets) anyApplied = true

        val importedCategories = obj.optJSONArray("categories")?.toStringSet()
            ?.let { VisualBlockingSettings.sanitizeCategories(it) }
            ?: currentCategories
        val newCategories = if (!canLoosen && !importedCategories.containsAll(currentCategories)) {
            anyBlockedLoosening = true
            currentCategories + importedCategories
        } else {
            importedCategories
        }
        if (newCategories != currentCategories) anyApplied = true

        // Threshold adjustments only require the recovery code, even when Visual Blocking is permanent.
        val importedThreshold = parseVisualBlockingThreshold(obj, currentThreshold)
        val newThreshold = if (!allowLoosening && importedThreshold > currentThreshold + 0.0001f) {
            anyBlockedLoosening = true
            currentThreshold
        } else {
            if (kotlin.math.abs(importedThreshold - currentThreshold) > 0.0001f) anyApplied = true
            importedThreshold
        }

        val importedOverrides = parseCategoryThresholdsObj(obj.optJSONObject("categoryThresholds"))
        val mergedOverrides = currentOverrides.toMutableMap()
        (currentOverrides.keys + importedOverrides.keys).forEach { cat ->
            val importedVal = importedOverrides[cat]
            val currentEff = VisualBlockingSettings.effectiveThreshold(cat, currentThreshold, currentOverrides)
            val importedEff = importedVal ?: newThreshold
            if (!allowLoosening && importedEff > currentEff + 0.0001f) {
                anyBlockedLoosening = true
            } else if (importedVal != currentOverrides[cat]) {
                if (importedVal == null) mergedOverrides.remove(cat) else mergedOverrides[cat] = importedVal
                anyApplied = true
            }
        }

        val importedRescan = parseRescanMsFromBackup(obj, currentRescan)
        val newRescan = if (!canLoosen && VisualBlockingSettings.isLooserRescan(importedRescan, currentRescan)) {
            anyBlockedLoosening = true
            currentRescan
        } else {
            if (importedRescan != currentRescan) anyApplied = true
            importedRescan
        }

        val importedShowTriggers = obj.optBoolean("showTriggers", currentShowTriggers)
        val newShowTriggers = if (!canLoosen && !currentShowTriggers && importedShowTriggers) {
            anyBlockedLoosening = true
            false
        } else {
            if (importedShowTriggers != currentShowTriggers) anyApplied = true
            importedShowTriggers
        }

        val importedSuspendEnabled = obj.optBoolean("suspendEnabled", currentSuspendEnabled)
        val newSuspendEnabled = if (!canLoosen && currentSuspendEnabled && !importedSuspendEnabled) {
            anyBlockedLoosening = true
            true
        } else {
            if (importedSuspendEnabled != currentSuspendEnabled) anyApplied = true
            importedSuspendEnabled
        }

        val importedSuspendCount = obj.optInt("suspendBlockCount", currentSuspendCount).coerceAtLeast(1)
        val newSuspendCount = if (!canLoosen && importedSuspendCount > currentSuspendCount) {
            anyBlockedLoosening = true
            currentSuspendCount
        } else {
            if (importedSuspendCount != currentSuspendCount) anyApplied = true
            importedSuspendCount
        }

        val importedSuspendWindow = obj.optInt("suspendWindowMinutes", currentSuspendWindow).coerceAtLeast(1)
        val newSuspendWindow = if (!canLoosen && importedSuspendWindow < currentSuspendWindow) {
            anyBlockedLoosening = true
            currentSuspendWindow
        } else {
            if (importedSuspendWindow != currentSuspendWindow) anyApplied = true
            importedSuspendWindow
        }

        val importedSuspendDuration = obj.optInt("suspendDurationMinutes", currentSuspendDuration).coerceAtLeast(1)
        val newSuspendDuration = if (!canLoosen && importedSuspendDuration < currentSuspendDuration) {
            anyBlockedLoosening = true
            currentSuspendDuration
        } else {
            if (importedSuspendDuration != currentSuspendDuration) anyApplied = true
            importedSuspendDuration
        }

        val importedDisallowScreenshots = obj.optBoolean("disallowScreenshots", currentDisallowScreenshots)
        val newDisallowScreenshots = if (!canLoosen && currentDisallowScreenshots && !importedDisallowScreenshots) {
            anyBlockedLoosening = true
            true
        } else {
            if (importedDisallowScreenshots != currentDisallowScreenshots) anyApplied = true
            importedDisallowScreenshots
        }

        if (anyApplied) {
            prefs.edit {
                putBoolean(VisualBlockingSettings.KEY_ENABLED, newEnabled)
                putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, newTargets)
                putStringSet(VisualBlockingSettings.KEY_CATEGORIES, newCategories)
                putFloat(VisualBlockingSettings.KEY_THRESHOLD, newThreshold)
                putStringSet(
                    VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS,
                    VisualBlockingSettings.encodeCategoryThresholds(mergedOverrides)
                )
                putInt(VisualBlockingSettings.KEY_RESCAN_MS, newRescan)
                putBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, newShowTriggers)
                putBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, newSuspendEnabled)
                putInt(VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT, newSuspendCount)
                putInt(VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES, newSuspendWindow)
                putInt(VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES, newSuspendDuration)
                putBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, newDisallowScreenshots)
            }
            applied.add(SettingKey.VISUAL_BLOCKING)
        }
        if (anyBlockedLoosening) {
            skipped.add(
                SkippedItem(
                    SettingKey.VISUAL_BLOCKING,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importBlockedWords(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCKED_WORDS)
        val canLoosen = allowLoosening && !isPermanent

        val currentWords = prefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet()).orEmpty()
        val currentTargets = prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()).orEmpty()
        val currentSuspendEnabled = prefs.getBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, false)
        val currentSuspendCount = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT, BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT)
        val currentSuspendWindow = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES)
        val currentSuspendDuration = prefs.getInt(BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES, BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES)

        val importedWords = obj.optJSONArray("words").toStringSet()
        val importedTargets = obj.optJSONArray("targetPackages").toStringSet()
        val importedSuspendEnabled = obj.optBoolean("suspendEnabled", currentSuspendEnabled)
        val importedSuspendCount = obj.optInt("suspendBlockCount", currentSuspendCount).coerceAtLeast(1)
        val importedSuspendWindow = obj.optInt("suspendWindowMinutes", currentSuspendWindow).coerceAtLeast(1)
        val importedSuspendDuration = obj.optInt("suspendDurationMinutes", currentSuspendDuration).coerceAtLeast(1)

        var anyApplied = false
        var anyBlocked = false

        val newWords = if (canLoosen) {
            if (importedWords != currentWords) anyApplied = true
            importedWords
        } else {
            if (!importedWords.containsAll(currentWords)) anyBlocked = true
            val merged = currentWords + importedWords
            if (merged != currentWords) anyApplied = true
            merged
        }

        val newTargets = if (canLoosen) {
            if (importedTargets != currentTargets) anyApplied = true
            importedTargets
        } else {
            if (!importedTargets.containsAll(currentTargets)) anyBlocked = true
            val merged = currentTargets + importedTargets
            if (merged != currentTargets) anyApplied = true
            merged
        }

        val newSuspendEnabled = if (!canLoosen && currentSuspendEnabled && !importedSuspendEnabled) {
            anyBlocked = true
            true
        } else {
            if (importedSuspendEnabled != currentSuspendEnabled) anyApplied = true
            importedSuspendEnabled
        }

        val newSuspendCount = if (!canLoosen && importedSuspendCount > currentSuspendCount) {
            anyBlocked = true
            currentSuspendCount
        } else {
            if (importedSuspendCount != currentSuspendCount) anyApplied = true
            importedSuspendCount
        }

        val newSuspendWindow = if (!canLoosen && importedSuspendWindow < currentSuspendWindow) {
            anyBlocked = true
            currentSuspendWindow
        } else {
            if (importedSuspendWindow != currentSuspendWindow) anyApplied = true
            importedSuspendWindow
        }

        val newSuspendDuration = if (!canLoosen && importedSuspendDuration < currentSuspendDuration) {
            anyBlocked = true
            currentSuspendDuration
        } else {
            if (importedSuspendDuration != currentSuspendDuration) anyApplied = true
            importedSuspendDuration
        }

        if (anyApplied) {
            prefs.edit {
                putStringSet(BlockedWordsSettings.KEY_WORDS, newWords)
                putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, newTargets)
                putBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, newSuspendEnabled)
                putInt(BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT, newSuspendCount)
                putInt(BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES, newSuspendWindow)
                putInt(BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES, newSuspendDuration)
            }
            applied.add(SettingKey.BLOCKED_WORDS)
        }
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.BLOCKED_WORDS,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importScreenBlocker(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val currentRules = ScreenBlockerRepository.getRules(context, forceRefresh = true)
        val importedRules = ScreenBlockerRepository.decodeRules(obj.optJSONArray("rules")?.toString())
        if (currentRules.isEmpty() && importedRules.isEmpty()) return

        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCKED_ACTIVITIES)
        val canLoosen = allowLoosening && !isPermanent

        if (canLoosen) {
            if (importedRules != currentRules) {
                ScreenBlockerRepository.replaceRules(context, importedRules)
                applied.add(SettingKey.SCREEN_BLOCKER)
            }
            return
        }

        val importedByTarget = importedRules.associateBy { it.targetKey() }
        val merged = mutableListOf<ScreenBlockRule>()
        var anyApplied = false
        var anyBlocked = false

        currentRules.forEach { current ->
            val imported = importedByTarget[current.targetKey()]
            if (imported == null || ScreenRuleMatcher.isLoosening(current, imported)) {
                anyBlocked = true
                merged.add(current)
            } else {
                val updated = imported.copy(id = current.id)
                if (updated != current) anyApplied = true
                merged.add(updated)
            }
        }

        val existingTargets = merged.mapTo(mutableSetOf()) { it.targetKey() }
        importedRules.forEach { imported ->
            if (imported.targetKey() !in existingTargets) {
                merged.add(imported)
                existingTargets.add(imported.targetKey())
                anyApplied = true
            }
        }

        if (anyApplied) {
            ScreenBlockerRepository.replaceRules(context, merged)
            applied.add(SettingKey.SCREEN_BLOCKER)
        }
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.SCREEN_BLOCKER,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importBlockTorrents(
        context: Context,
        importedEnabled: Boolean,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val current = SecurityManager.isBlockTorrentsEnabled(context)
        if (current == importedEnabled) return
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCK_TORRENTS)
        if (current && !importedEnabled) {
            if (isPermanent) {
                skipped.add(SkippedItem(SettingKey.BLOCK_TORRENTS, SkipReason.PROTECTED_BY_PERMANENT))
            } else if (allowLoosening) {
                SecurityManager.setBlockTorrentsEnabled(context, false)
                applied.add(SettingKey.BLOCK_TORRENTS)
            } else {
                skipped.add(SkippedItem(SettingKey.BLOCK_TORRENTS, SkipReason.LOOSER_THAN_CURRENT))
            }
        } else {
            SecurityManager.setBlockTorrentsEnabled(context, true)
            applied.add(SettingKey.BLOCK_TORRENTS)
        }
    }

    private fun importImpulseLock(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_IMPULSE_LOCK)
        val canLoosen = allowLoosening && !isPermanent
        var anyApplied = false
        var anyBlocked = false

        val currentChallenges = SecurityManager.getAccessChallenges(context).toSet()
        val importedChallenges = obj.optJSONArray("accessChallenges").toStringSet()
            .mapNotNull { runCatching { SecurityManager.ChallengeType.valueOf(it) }.getOrNull() }
            .toSet()
        val nextChallenges = if (!canLoosen && !importedChallenges.containsAll(currentChallenges)) {
            anyBlocked = true
            currentChallenges + importedChallenges
        } else importedChallenges
        if (nextChallenges != currentChallenges) {
            SecurityManager.setAccessChallenges(context, nextChallenges)
            anyApplied = true
        }

        val currentTetris = SecurityManager.getTetrisMinutes(context)
        val importedTetris = obj.optInt("tetrisMinutes", currentTetris)
            .coerceIn(SecurityManager.TETRIS_MIN_MINUTES, SecurityManager.TETRIS_MAX_MINUTES)
        if (!canLoosen && importedTetris < currentTetris) {
            anyBlocked = true
        } else if (importedTetris != currentTetris) {
            SecurityManager.setTetrisMinutes(context, importedTetris)
            anyApplied = true
        }

        if (obj.has("tetrisSound")) {
            val importedSound = obj.optBoolean("tetrisSound", SecurityManager.isTetrisSoundEnabled(context))
            if (importedSound != SecurityManager.isTetrisSoundEnabled(context)) {
                SecurityManager.setTetrisSoundEnabled(context, importedSound)
                anyApplied = true
            }
        }

        obj.optString("readingSource", "").takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { SecurityManager.ReadingSource.valueOf(raw) }.getOrNull()?.let { src ->
                if (src != SecurityManager.getReadingSource(context)) {
                    SecurityManager.setReadingSource(context, src)
                    anyApplied = true
                }
            }
        }

        obj.optString("readingLanguage", "").takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { SecurityManager.ReadingLanguage.valueOf(raw) }.getOrNull()?.let { lang ->
                if (lang != SecurityManager.getReadingLanguage(context)) {
                    SecurityManager.setReadingLanguage(context, lang)
                    anyApplied = true
                }
            }
        }

        val currentReadingCount = SecurityManager.getReadingCount(context)
        val importedReadingCount = obj.optInt("readingCount", currentReadingCount)
            .coerceAtLeast(SecurityManager.READING_MIN_COUNT)
        if (!canLoosen && importedReadingCount < currentReadingCount) {
            anyBlocked = true
        } else if (importedReadingCount != currentReadingCount) {
            SecurityManager.setReadingCount(context, importedReadingCount)
            anyApplied = true
        }

        obj.optJSONArray("customPassages")?.let { arr ->
            val importedPassages = (0 until arr.length()).mapNotNull { i ->
                val item = arr.optJSONObject(i) ?: return@mapNotNull null
                val text = item.optString("text", "").trim()
                if (text.isEmpty()) null else ReadingPassage(text, item.optString("source", "").trim())
            }
            val currentPassages = SecurityManager.getCustomReadingPassages(context)
            val mergedPassages = (currentPassages + importedPassages).distinct()
            if (mergedPassages != currentPassages) {
                SecurityManager.setCustomReadingPassages(context, mergedPassages)
                anyApplied = true
            }
        }

        val currentAction = SecurityManager.getImpulseAction(context)
        val importedAction = obj.optString("impulseAction", currentAction.name)
            .let { runCatching { SecurityManager.ImpulseAction.valueOf(it) }.getOrDefault(currentAction) }
        if (!canLoosen && currentAction == SecurityManager.ImpulseAction.TIMER_AND_SUSPEND &&
            importedAction == SecurityManager.ImpulseAction.TIMER_ONLY
        ) {
            anyBlocked = true
        } else if (importedAction != currentAction) {
            SecurityManager.setImpulseAction(context, importedAction)
            anyApplied = true
        }

        val currentDuration = SecurityManager.getImpulseDurationMinutes(context)
        val importedDuration = obj.optInt("impulseDurationMinutes", currentDuration)
            .coerceIn(SecurityManager.IMPULSE_MIN_DURATION_MINUTES, SecurityManager.IMPULSE_MAX_DURATION_MINUTES)
        if (!canLoosen && importedDuration < currentDuration) {
            anyBlocked = true
        } else if (importedDuration != currentDuration) {
            SecurityManager.setImpulseDurationMinutes(context, importedDuration)
            anyApplied = true
        }

        val currentApps = SecurityManager.getImpulseSuspendedApps(context)
        val importedApps = obj.optJSONArray("impulseSuspendedApps").toStringSet()
        val nextApps = if (!canLoosen && !importedApps.containsAll(currentApps)) {
            anyBlocked = true
            currentApps + importedApps
        } else importedApps
        if (nextApps != currentApps) {
            SecurityManager.setImpulseSuspendedApps(context, nextApps)
            anyApplied = true
        }

        if (anyApplied) applied.add(SettingKey.IMPULSE_LOCK)
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.IMPULSE_LOCK,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importFocusMode(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_FOCUS_MODE)
        val canLoosen = allowLoosening && !isPermanent
        var anyApplied = false
        var anyBlocked = false

        val currentFocus = FocusMode.getFocusMinutes(context)
        val importedFocus = obj.optInt("focusMinutes", currentFocus)
            .coerceIn(FocusMode.FOCUS_MIN_MINUTES, FocusMode.FOCUS_MAX_MINUTES)
        if (!canLoosen && importedFocus < currentFocus) anyBlocked = true
        else if (importedFocus != currentFocus) {
            FocusMode.setFocusMinutes(context, importedFocus)
            anyApplied = true
        }

        val currentShort = FocusMode.getShortBreakMinutes(context)
        val importedShort = obj.optInt("shortBreakMinutes", currentShort)
            .coerceIn(FocusMode.SHORT_BREAK_MIN_MINUTES, FocusMode.SHORT_BREAK_MAX_MINUTES)
        if (!canLoosen && importedShort > currentShort) anyBlocked = true
        else if (importedShort != currentShort) {
            FocusMode.setShortBreakMinutes(context, importedShort)
            anyApplied = true
        }

        val currentLong = FocusMode.getLongBreakMinutes(context)
        val importedLong = obj.optInt("longBreakMinutes", currentLong)
            .coerceIn(FocusMode.LONG_BREAK_MIN_MINUTES, FocusMode.LONG_BREAK_MAX_MINUTES)
        if (!canLoosen && importedLong > currentLong) anyBlocked = true
        else if (importedLong != currentLong) {
            FocusMode.setLongBreakMinutes(context, importedLong)
            anyApplied = true
        }

        val currentCycles = FocusMode.getCyclesBeforeLongBreak(context)
        val importedCycles = obj.optInt("cyclesBeforeLongBreak", currentCycles)
            .coerceIn(FocusMode.CYCLES_MIN, FocusMode.CYCLES_MAX)
        if (!canLoosen && importedCycles < currentCycles) anyBlocked = true
        else if (importedCycles != currentCycles) {
            FocusMode.setCyclesBeforeLongBreak(context, importedCycles)
            anyApplied = true
        }

        val currentAutoStart = FocusMode.isAutoStartFocus(context)
        val importedAutoStart = obj.optBoolean("autoStartFocus", currentAutoStart)
        if (!canLoosen && currentAutoStart && !importedAutoStart) anyBlocked = true
        else if (importedAutoStart != currentAutoStart) {
            FocusMode.setAutoStartFocus(context, importedAutoStart)
            anyApplied = true
        }

        if (obj.has("soundEnabled")) {
            val importedSound = obj.optBoolean("soundEnabled", FocusMode.isSoundEnabled(context))
            if (importedSound != FocusMode.isSoundEnabled(context)) {
                FocusMode.setSoundEnabled(context, importedSound)
                anyApplied = true
            }
        }
        if (obj.has("vibrationEnabled")) {
            val importedVib = obj.optBoolean("vibrationEnabled", FocusMode.isVibrationEnabled(context))
            if (importedVib != FocusMode.isVibrationEnabled(context)) {
                FocusMode.setVibrationEnabled(context, importedVib)
                anyApplied = true
            }
        }

        val currentApps = FocusMode.getApps(context)
        val importedApps = obj.optJSONArray("suspendedApps").toStringSet()
        val nextApps = if (!canLoosen && !importedApps.containsAll(currentApps)) {
            anyBlocked = true
            currentApps + importedApps
        } else importedApps
        if (nextApps != currentApps) {
            FocusMode.setApps(context, nextApps)
            anyApplied = true
        }

        val currentGroups = FocusMode.getGroupIds(context)
        val importedGroups = obj.optJSONArray("suspendedGroups").toStringSet()
        val nextGroups = if (!canLoosen && !importedGroups.containsAll(currentGroups)) {
            anyBlocked = true
            currentGroups + importedGroups
        } else importedGroups
        if (nextGroups != currentGroups) {
            FocusMode.setGroupIds(context, nextGroups)
            anyApplied = true
        }

        val currentRestrictions = FocusMode.getFocusRestrictions(context)
        val importedRestrictions = obj.optJSONArray("focusRestrictions").toStringSet()
            .filterTo(mutableSetOf()) { it !in SystemRestrictions.excludedKeys }
        val nextRestrictions = if (!canLoosen && !importedRestrictions.containsAll(currentRestrictions)) {
            anyBlocked = true
            currentRestrictions + importedRestrictions
        } else importedRestrictions
        if (nextRestrictions != currentRestrictions) {
            FocusMode.setFocusRestrictions(context, nextRestrictions)
            anyApplied = true
        }

        if (anyApplied) applied.add(SettingKey.FOCUS_MODE)
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.FOCUS_MODE,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importFocusSchedules(
        context: Context,
        arr: JSONArray,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val current = FocusScheduleStorage.getSchedules(context)
        val imported = FocusScheduleStorage.decode(arr.toString())
        if (current.isEmpty() && imported.isEmpty()) return

        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_FOCUS_MODE)
        val canLoosen = allowLoosening && !isPermanent

        if (canLoosen) {
            if (imported != current) {
                FocusScheduleStorage.saveSchedules(context, imported)
                env.rescheduleFocusSchedules(context)
                applied.add(SettingKey.FOCUS_SCHEDULES)
            }
            return
        }

        val importedById = imported.associateBy { it.id }
        val merged = mutableListOf<FocusSchedule>()
        var anyApplied = false
        var anyBlocked = false

        current.forEach { cur ->
            val imp = importedById[cur.id]
            if (imp == null) {
                if (cur.enabled) anyBlocked = true
                merged.add(cur)
            } else {
                val disabled = cur.enabled && !imp.enabled
                val daysRemoved = cur.enabled && !imp.daysOfWeek.containsAll(cur.daysOfWeek)
                if (disabled || daysRemoved) {
                    anyBlocked = true
                    merged.add(cur)
                } else {
                    if (imp != cur) anyApplied = true
                    merged.add(imp)
                }
            }
        }

        val existingIds = merged.mapTo(mutableSetOf()) { it.id }
        imported.forEach { imp ->
            if (imp.id !in existingIds) {
                merged.add(imp)
                existingIds.add(imp.id)
                anyApplied = true
            }
        }

        if (anyApplied) {
            FocusScheduleStorage.saveSchedules(context, merged)
            env.rescheduleFocusSchedules(context)
            applied.add(SettingKey.FOCUS_SCHEDULES)
        }
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.FOCUS_SCHEDULES,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importColorFilters(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val prefs = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
        ColorFilterSettings.migrate(prefs)
        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_COLOR_FILTER_SETTINGS)
        val canLoosen = allowLoosening && !isPermanent

        val currentEnabled = ColorFilterSettings.isEnabled(prefs)
        val currentModes = ColorFilterSettings.loadModes(prefs)

        var anyApplied = false
        var anyBlocked = false

        val importedEnabled = obj.optBoolean("enabled", currentEnabled)
        val newEnabled = if (!canLoosen && currentEnabled && !importedEnabled) {
            anyBlocked = true
            true
        } else {
            if (importedEnabled != currentEnabled) anyApplied = true
            importedEnabled
        }

        val importedModes = obj.optJSONArray("modes")?.toStringSet()
            ?.mapNotNull { name -> ColorFilterMode.entries.firstOrNull { it.name == name } }
            ?.filter { it.isAvailable }
            ?.toSet()
            ?: currentModes
        val newModes = if (!canLoosen && currentEnabled && !importedModes.containsAll(currentModes)) {
            anyBlocked = true
            currentModes + importedModes
        } else importedModes
        if (newModes != currentModes) anyApplied = true

        val currentIntensity = ColorFilterSettings.nightLightIntensity(prefs)
        val importedIntensity = obj.optInt("nightLightIntensity", currentIntensity)
            .coerceIn(0, ColorFilterSettings.MAX_NIGHT_LIGHT_INTENSITY)
        val newIntensity = if (!canLoosen && currentEnabled && importedIntensity < currentIntensity) {
            anyBlocked = true
            currentIntensity
        } else {
            if (importedIntensity != currentIntensity) anyApplied = true
            importedIntensity
        }

        val currentTemp = ColorFilterSettings.nightLightTemperature(prefs)
        val importedTemp = obj.optInt("nightLightTemperature", currentTemp)
        val newTemp = if (importedTemp in ColorFilterSettings.NIGHT_LIGHT_TEMPERATURES) {
            if (!canLoosen && currentEnabled && importedTemp > currentTemp) {
                anyBlocked = true
                currentTemp
            } else {
                if (importedTemp != currentTemp) anyApplied = true
                importedTemp
            }
        } else currentTemp

        val currentExtraDim = ColorFilterSettings.extraDimLevel(prefs)
        val importedExtraDim = obj.optInt("extraDimLevel", currentExtraDim).coerceIn(0, 100)
        val newExtraDim = if (!canLoosen && currentEnabled && importedExtraDim < currentExtraDim) {
            anyBlocked = true
            currentExtraDim
        } else {
            if (importedExtraDim != currentExtraDim) anyApplied = true
            importedExtraDim
        }

        val perModeObj = obj.optJSONObject("perMode")
        val modeUpdates = mutableMapOf<ColorFilterMode, Triple<List<TimeWindow>, ColorFilterScope.Coverage, Set<String>>>()
        ColorFilterMode.entries.forEach { mode ->
            val mObj = perModeObj?.optJSONObject(mode.name) ?: return@forEach
            val curWindows = ColorFilterSettings.loadWindows(prefs, mode)
            val impWindows = decodeTimeWindowList(mObj.optJSONArray("windows"))
            val windowsLooser = !canLoosen && currentEnabled && mode in currentModes &&
                isLooserActiveFilterWindows(curWindows, impWindows)
            val finalWindows = if (windowsLooser) {
                anyBlocked = true
                curWindows
            } else {
                if (impWindows != curWindows) anyApplied = true
                impWindows
            }

            val curCoverage = ColorFilterSettings.loadCoverage(prefs, mode)
            val impScope = mObj.optString("scope", curCoverage.scope.name)
                .let { name -> ColorFilterScope.entries.firstOrNull { it.name == name } ?: curCoverage.scope }
            val impCoverage = ColorFilterScope.Coverage(
                scope = impScope,
                excludedApps = mObj.optJSONArray("excludedApps").toStringSet(),
                onlyApps = mObj.optJSONArray("onlyApps").toStringSet()
            )
            val coverageLooser = !canLoosen && currentEnabled && mode in currentModes &&
                ColorFilterScope.isLoosening(curCoverage, impCoverage)
            val finalCoverage = if (coverageLooser) {
                anyBlocked = true
                curCoverage
            } else {
                if (impCoverage != curCoverage) anyApplied = true
                impCoverage
            }

            val curAlwaysOn = ColorFilterSettings.loadAlwaysOnApps(prefs, mode)
            val impAlwaysOn = if (mObj.has("alwaysOnApps")) mObj.optJSONArray("alwaysOnApps").toStringSet() else curAlwaysOn
            val alwaysOnLooser = !canLoosen && currentEnabled && mode in currentModes &&
                ColorFilterSettings.isLooseningAlwaysOn(curAlwaysOn, impAlwaysOn)
            val finalAlwaysOn = if (alwaysOnLooser) {
                anyBlocked = true
                curAlwaysOn + impAlwaysOn
            } else {
                impAlwaysOn
            }
            if (finalAlwaysOn != curAlwaysOn) anyApplied = true

            modeUpdates[mode] = Triple(finalWindows, finalCoverage, finalAlwaysOn)
        }

        if (anyApplied) {
            prefs.edit {
                putBoolean(ColorFilterSettings.KEY_ENABLED, newEnabled)
                putStringSet(ColorFilterSettings.KEY_MODES, ColorFilterSettings.encodeModes(newModes))
                putInt(ColorFilterSettings.KEY_NIGHT_LIGHT_INTENSITY, newIntensity)
                putInt(ColorFilterSettings.KEY_NIGHT_LIGHT_TEMPERATURE, newTemp)
                putInt(ColorFilterSettings.KEY_EXTRA_DIM_LEVEL, newExtraDim)
                modeUpdates.forEach { (mode, triple) ->
                    val (windows, coverage, alwaysOnApps) = triple
                    putString(ColorFilterSettings.windowsKey(mode), AppTimeWindows.encode(windows))
                    putString(ColorFilterSettings.scopeKey(mode), coverage.scope.name)
                    putStringSet(ColorFilterSettings.excludedAppsKey(mode), coverage.excludedApps)
                    putStringSet(ColorFilterSettings.onlyAppsKey(mode), coverage.onlyApps)
                    putStringSet(ColorFilterSettings.alwaysOnAppsKey(mode), alwaysOnApps)
                }
            }
            applied.add(SettingKey.COLOR_FILTERS)
        }
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.COLOR_FILTERS,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importUsageWarnings(
        context: Context,
        obj: JSONObject,
        applied: MutableSet<SettingKey>
    ) {
        val prefs = context.getSharedPreferences(UsageWarningSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val curEnabled = prefs.getBoolean(UsageWarningSettings.KEY_ENABLED, UsageWarningSettings.DEFAULT_ENABLED)
        val impEnabled = obj.optBoolean("enabled", curEnabled)
        val curStages = UsageWarningSettings.loadOrSeedStages(prefs)
        val impStages = obj.optJSONArray("stages")?.let { UsageWarningSettings.decodeStages(it.toString()) } ?: curStages

        if (impEnabled != curEnabled || impStages != curStages) {
            prefs.edit {
                putBoolean(UsageWarningSettings.KEY_ENABLED, impEnabled)
                putString(UsageWarningSettings.KEY_STAGES, UsageWarningSettings.encodeStages(impStages))
            }
            applied.add(SettingKey.USAGE_WARNINGS)
        }
    }

    private fun importTrustedApps(
        context: Context,
        obj: JSONObject,
        isDo: Boolean,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val currentPkgs = TrustedApps.getPackages(context)
        val importedPkgs = obj.optJSONArray("packages").toStringSet() - context.packageName

        if (!isDo && importedPkgs.isNotEmpty()) {
            skipped.add(SkippedItem(SettingKey.TRUSTED_APPS, SkipReason.REQUIRES_DEVICE_OWNER))
            return
        }

        val isPermanent = PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_TRUSTED_APPS)
        val canLoosen = allowLoosening && !isPermanent
        var anyApplied = false
        var anyBlocked = false

        val addedPkgs = (importedPkgs - currentPkgs)
            .filterNot { TrustedApps.isRestricted(context, it) }
        if (addedPkgs.isNotEmpty()) {
            if (canLoosen) {
                addedPkgs.forEach {
                    if (TrustedApps.addPackage(context, it)) anyApplied = true
                }
            } else {
                anyBlocked = true
            }
        }
        val removedPkgs = currentPkgs - importedPkgs
        if (removedPkgs.isNotEmpty()) {
            removedPkgs.forEach { TrustedApps.removePackage(context, it) }
            anyApplied = true
        }

        val limitsObj = obj.optJSONObject("limits")
        TrustedApps.Limit.entries.forEach { limit ->
            if (limitsObj != null && limitsObj.has(limit.key)) {
                val cur = TrustedApps.get(context, limit)
                val imp = limitsObj.optInt(limit.key, cur).coerceIn(limit.min, limit.max)
                if (imp == cur) return@forEach
                if (!canLoosen && limit.isLoosening(imp, cur)) {
                    anyBlocked = true
                } else {
                    TrustedApps.set(context, limit, imp)
                    anyApplied = true
                }
            }
        }

        if (obj.has("launcherEntryEnabled")) {
            val curLauncher = TrustedApps.isLauncherEntryEnabled(context)
            val impLauncher = obj.optBoolean("launcherEntryEnabled", curLauncher)
            if (impLauncher != curLauncher) {
                TrustedApps.setLauncherEntryEnabled(context, impLauncher)
                anyApplied = true
            }
        }

        if (anyApplied) {
            env.syncTrustedAppsLauncher(context)
            applied.add(SettingKey.TRUSTED_APPS)
        }
        if (anyBlocked) {
            skipped.add(
                SkippedItem(
                    SettingKey.TRUSTED_APPS,
                    if (isPermanent) SkipReason.PROTECTED_BY_PERMANENT else SkipReason.LOOSER_THAN_CURRENT
                )
            )
        }
    }

    private fun importHideApps(
        context: Context,
        obj: JSONObject,
        isDo: Boolean,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        val importedSelected = obj.optJSONArray("selectedPackages").toStringSet() - context.packageName
        if (importedSelected.isEmpty()) return
        if (!isDo) {
            skipped.add(SkippedItem(SettingKey.HIDE_APPS, SkipReason.REQUIRES_DEVICE_OWNER))
            return
        }
        val currentSelected = HiddenAppsManager.getSelectedPackages(context)
        val merged = currentSelected + importedSelected
        if (merged != currentSelected) {
            HiddenAppsManager.setSelectedPackages(context, merged)
            applied.add(SettingKey.HIDE_APPS)
        }
    }

    private fun importPreferences(
        context: Context,
        obj: JSONObject,
        allowLoosening: Boolean,
        env: Environment,
        applied: MutableSet<SettingKey>,
        skipped: MutableList<SkippedItem>
    ) {
        if (obj.has("keepAliveEnabled")) {
            val cur = AccessibilityKeepAliveSettings.isEnabled(context)
            val imp = obj.optBoolean("keepAliveEnabled", cur)
            if (!allowLoosening && cur && !imp) {
                skipped.add(SkippedItem(SettingKey.KEEP_ALIVE_NOTIFICATION, SkipReason.LOOSER_THAN_CURRENT))
            } else if (imp != cur) {
                AccessibilityKeepAliveSettings.setEnabled(context, imp)
                applied.add(SettingKey.KEEP_ALIVE_NOTIFICATION)
            }
        }

        if (obj.has("shuffleKeyboard")) {
            val cur = SecurityManager.isShuffleKeyboardEnabled(context)
            val imp = obj.optBoolean("shuffleKeyboard", cur)
            if (!allowLoosening && cur && !imp) {
                skipped.add(SkippedItem(SettingKey.SHUFFLE_KEYBOARD, SkipReason.LOOSER_THAN_CURRENT))
            } else if (imp != cur) {
                SecurityManager.setShuffleKeyboardEnabled(context, imp)
                applied.add(SettingKey.SHUFFLE_KEYBOARD)
            }
        }

        if (obj.has("calendarDisguise")) {
            val cur = CalendarDisguiseManager.isEnabled(context)
            val imp = obj.optBoolean("calendarDisguise", cur)
            if (imp != cur) {
                CalendarDisguiseManager.setEnabled(context, imp)
                applied.add(SettingKey.CALENDAR_DISGUISE)
            }
        }

        val currentTheme = ThemeSettings.load(context)
        val impMode = ThemeMode.fromId(obj.optString("themeMode", currentTheme.mode.id))
        val impPreset = AppThemePreset.fromId(obj.optString("themePreset", currentTheme.preset.id))
        val impPureBlack = obj.optBoolean("pureBlack", currentTheme.pureBlack)
        if (impMode != currentTheme.mode || impPreset != currentTheme.preset || impPureBlack != currentTheme.pureBlack) {
            ThemeSettings.setMode(context, impMode)
            ThemeSettings.setPreset(context, impPreset)
            ThemeSettings.setPureBlack(context, impPureBlack)
            applied.add(SettingKey.APPEARANCE)
        }

        val impLang = obj.optString("language", "").trim()
        if (impLang.isNotEmpty() && impLang != env.getLocale(context)) {
            env.setLocale(context, impLang)
            applied.add(SettingKey.LANGUAGE)
        }
    }

    private fun importPermanentRestrictions(
        context: Context,
        arr: JSONArray,
        env: Environment
    ): DeferredPermanentChange? {
        val validAppKeys = PermanentRestrictionsManager.appFeatures.mapTo(mutableSetOf()) { it.key }
        val importedKeys = arr.toStringSet().filterTo(mutableSetOf()) { key ->
            key in validAppKeys ||
                (key.startsWith("dpc:") && key.removePrefix("dpc:") !in SystemRestrictions.excludedKeys)
        }
        val currentKeys = PermanentRestrictionsManager.getPermanentKeys(context)

        if (importedKeys == currentKeys) {
            return null
        }

        // Permanent restrictions, whenever different from current, only take effect after 48 hours.
        PermanentRestrictionsManager.schedulePendingImport(
            context = context,
            targetKeys = importedKeys,
            nowElapsed = env.nowElapsedRealtime()
        )
        return DeferredPermanentChange(
            addedKeys = importedKeys - currentKeys,
            removedKeys = currentKeys - importedKeys
        )
    }

    // -------------------------------------------------------------------------
    // Utility helpers
    // -------------------------------------------------------------------------

    internal fun isLooserActiveFilterWindows(current: List<TimeWindow>, imported: List<TimeWindow>): Boolean {
        if (current.isEmpty()) return false
        return (0 until 1440).any { minute ->
            current.any { it.contains(minute) } && imported.none { it.contains(minute) }
        }
    }

    private fun parseImportedTimeLimits(obj: JSONObject?, selfPkg: String): Map<String, TimeLimit> {
        val result = mutableMapOf<String, TimeLimit>()
        obj?.keys()?.forEach { pkg ->
            if (pkg == selfPkg) return@forEach
            val item = obj.optJSONObject(pkg) ?: return@forEach
            val weeklyArr = item.optJSONArray("weekly")
            val limit = if (weeklyArr != null && weeklyArr.length() == DayOfWeek.entries.size) {
                TimeLimit.perDay((0 until weeklyArr.length()).map { weeklyArr.getInt(it).coerceAtLeast(0) })
            } else {
                TimeLimit.daily(item.optInt("daily", 0).coerceAtLeast(0))
            }
            if (limit.isSet) result[pkg] = limit
        }
        return result
    }

    private fun parseImportedTimeWindows(obj: JSONObject?, selfPkg: String): Map<String, TimeWindows> {
        val result = mutableMapOf<String, TimeWindows>()
        obj?.keys()?.forEach { pkg ->
            if (pkg == selfPkg) return@forEach
            val item = obj.optJSONObject(pkg) ?: return@forEach
            val weekly = AppTimeWindows.decodeWeekly(item.optJSONArray("weekly"))
            val daily = decodeTimeWindowList(item.optJSONArray("daily"))
            val tw = weekly?.let { TimeWindows.perDay(it) } ?: TimeWindows.daily(daily)
            if (tw.isSet) result[pkg] = tw
        }
        return result
    }

    private fun parseCategoryThresholdsObj(ovObj: JSONObject?): Map<String, Float> {
        val result = mutableMapOf<String, Float>()
        ovObj?.keys()?.forEach { cat ->
            val v = ovObj.optDouble(cat, Double.NaN).toFloat()
            if (cat in VisualBlockingSettings.SELECTABLE_CATEGORIES && !v.isNaN() && v in 0f..1f) {
                result[cat] = v
            }
        }
        return result
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        val result = mutableSetOf<String>()
        for (i in 0 until length()) {
            val s = optString(i, "").trim()
            if (s.isNotEmpty()) result.add(s)
        }
        return result
    }

    private fun decodeTimeWindowList(arr: JSONArray?): List<TimeWindow> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            runCatching { TimeWindow(o.getInt("s"), o.getInt("e")) }.getOrNull()
        }
    }

    private fun decodeGroups(json: String?): List<AppGroup> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                val packages = obj.optJSONArray("packages").toStringSet()
                val windows = decodeTimeWindowList(obj.optJSONArray("windows"))
                val weeklyWindows = AppTimeWindows.decodeWeekly(obj.optJSONArray("weeklyWindows"))
                val weekly = obj.optJSONArray("weeklyLimit")
                    ?.let { arr -> (0 until arr.length()).map { arr.getInt(it) } }
                    ?.takeIf { it.size == DayOfWeek.entries.size }
                AppGroup(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    packageNames = packages,
                    timeLimit = weekly?.let { TimeLimit.perDay(it) } ?: TimeLimit.daily(obj.optInt("limit", 0)),
                    timeWindows = weeklyWindows?.let { TimeWindows.perDay(it) } ?: TimeWindows.daily(windows),
                    trackBackgroundMedia = obj.optBoolean("trackBackgroundMedia", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeGroups(groups: List<AppGroup>): String {
        val array = JSONArray()
        groups.forEach { group ->
            array.put(JSONObject().apply {
                put("id", group.id)
                put("name", group.name)
                put("packages", JSONArray(group.packageNames.toList()))
                put("limit", group.timeLimit.dailyMinutes)
                group.timeLimit.weeklyMinutes?.let { put("weeklyLimit", JSONArray(it)) }
                put("windows", AppTimeWindows.encodeList(group.timeWindows.dailyWindows))
                group.timeWindows.weeklyWindows?.let { put("weeklyWindows", AppTimeWindows.encodeWeekly(it)) }
                if (group.trackBackgroundMedia) put("trackBackgroundMedia", true)
            })
        }
        return array.toString()
    }

    private fun decodeBlockedLists(json: String?): List<BlockedList> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                val sitesArr = obj.optJSONArray("sites")
                val sites = mutableListOf<String>()
                if (sitesArr != null) {
                    for (j in 0 until sitesArr.length()) {
                        val s = sitesArr.optString(j, "").trim()
                        if (s.isNotEmpty()) sites.add(s)
                    }
                }
                BlockedList(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    sites = sites
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeBlockedLists(lists: List<BlockedList>): String {
        val array = JSONArray()
        lists.forEach { list ->
            array.put(JSONObject().apply {
                put("id", list.id)
                put("title", list.title)
                put("sites", JSONArray(list.sites))
            })
        }
        return array.toString()
    }
}
