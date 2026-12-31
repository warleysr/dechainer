package io.github.warleysr.dechainer

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.Intent.FLAG_ACTIVITY_NEW_TASK
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.warleysr.dechainer.data.VisualBlockingTrigger
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import androidx.core.content.edit
import io.github.warleysr.dechainer.activities.AccessibilityRequestActivity
import io.github.warleysr.dechainer.activities.BlockedWordActivity
import io.github.warleysr.dechainer.activities.EmbeddedBrowserBlockedActivity
import io.github.warleysr.dechainer.activities.NsfwContentBlockedActivity
import io.github.warleysr.dechainer.activities.OutsideTimeWindowActivity
import io.github.warleysr.dechainer.activities.ReopeningLimitActivity
import io.github.warleysr.dechainer.activities.SessionLimitActivity
import io.github.warleysr.dechainer.activities.TimeUpActivity
import io.github.warleysr.dechainer.data.AccessibilityBootProtection
import io.github.warleysr.dechainer.data.AccessibilityKeepAliveSettings
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.PatchedApkEnforcer
import io.github.warleysr.dechainer.data.AppBackgroundMediaSettings
import io.github.warleysr.dechainer.data.AppGroupRepository
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.AppSessionLimits
import io.github.warleysr.dechainer.data.AppTimeLimits
import io.github.warleysr.dechainer.data.AppTimeWindows
import io.github.warleysr.dechainer.data.SessionLimitTracker
import io.github.warleysr.dechainer.data.BrowserRestrictionsManager
import io.github.warleysr.dechainer.data.ColorFilterController
import io.github.warleysr.dechainer.data.ColorFilterSettings
import io.github.warleysr.dechainer.data.TrustedApps
import io.github.warleysr.dechainer.data.TrustedAppsPause
import io.github.warleysr.dechainer.data.CrashLogRepository
import io.github.warleysr.dechainer.data.DeviceAdmin
import io.github.warleysr.dechainer.data.CuratedBlockedApps
import io.github.warleysr.dechainer.data.FocusMode
import io.github.warleysr.dechainer.data.NonCompliantBrowsers
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.QuarantineManager
import io.github.warleysr.dechainer.data.StatsRepository
import io.github.warleysr.dechainer.data.SuspensionLogRepository
import io.github.warleysr.dechainer.models.BlockEventType
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.data.PlayStoreRatingFetcher
import io.github.warleysr.dechainer.data.ScreenBlockerRepository
import io.github.warleysr.dechainer.data.UsageWarningSettings
import io.github.warleysr.dechainer.data.BlockedWordsSettings
import io.github.warleysr.dechainer.data.BlockedWordsSuspensionTracker
import io.github.warleysr.dechainer.data.VisualBlockingSettings
import io.github.warleysr.dechainer.data.VisualBlockingSuspensionTracker
import io.github.warleysr.dechainer.models.AppGroup
import io.github.warleysr.dechainer.models.ColorFilterMode
import io.github.warleysr.dechainer.models.ScreenBlockMode
import io.github.warleysr.dechainer.models.ScreenBlockRule
import io.github.warleysr.dechainer.models.TimeWindow
import io.github.warleysr.dechainer.models.SessionLimitConfig
import io.github.warleysr.dechainer.models.UsageAlertStage
import io.github.warleysr.dechainer.notifications.AccessibilityKeepAliveService
import io.github.warleysr.dechainer.notifications.BackgroundMediaDeadlineReceiver
import io.github.warleysr.dechainer.notifications.BackgroundMediaMonitor
import io.github.warleysr.dechainer.notifications.FocusService
import io.github.warleysr.dechainer.notifications.MediaSessionMonitorService
import io.github.warleysr.dechainer.notifications.SuspensionNotifier
import io.github.warleysr.dechainer.notifications.UsageWarningNotifier
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.utils.HomeScreenDetector
import io.github.warleysr.dechainer.utils.NightLightOverlay
import io.github.warleysr.dechainer.utils.ActiveUsageTracker
import io.github.warleysr.dechainer.utils.ActiveWordBlockTracker
import io.github.warleysr.dechainer.utils.BlockedWordMatcher
import io.github.warleysr.dechainer.utils.EmbeddedBrowserDetector
import io.github.warleysr.dechainer.utils.NsfwContentDetector
import io.github.warleysr.dechainer.utils.NsfwScanWindows
import androidx.annotation.RequiresApi
import io.github.warleysr.dechainer.utils.ScreenRuleMatcher
import io.github.warleysr.dechainer.utils.SecureScreenOverlay
import io.github.warleysr.dechainer.utils.WindowHierarchyTracker
import org.jsoup.HttpStatusException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import timber.log.Timber
import java.util.concurrent.Executors
import kotlin.math.max
import java.lang.ref.WeakReference

@SuppressLint("AccessibilityPolicy")
class DechainerAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var currentPackage: String? = null
    private var lastCheckDate: String = LocalDate.now().toString()
    private val lastClosedTimes = HashMap<String, Long>();

    private var backgroundMediaMonitor: BackgroundMediaMonitor? = null
    private var rawPlayingMediaPackages: Set<String> = emptySet()

    // Apps with a reopen interval that lost the screen, keyed to when. Leaving only counts as closing once
    // the home screen shows; coming back first (a popup, recents, an app opened from a notification) cancels it.
    private val pendingLeaves = HashMap<String, Long>()
    private val homeScreenDetector by lazy { HomeScreenDetector(this) }

    private lateinit var limitPrefs: SharedPreferences
    private lateinit var weeklyLimitPrefs: SharedPreferences
    private lateinit var sessionLimitPrefs: SharedPreferences
    private lateinit var weeklySessionLimitPrefs: SharedPreferences
    private lateinit var sessionTracker: SessionLimitTracker
    private lateinit var usagePrefs: SharedPreferences
    private lateinit var reopenPrefs: SharedPreferences
    private lateinit var timeWindowPrefs: SharedPreferences
    private lateinit var weeklyTimeWindowPrefs: SharedPreferences
    private lateinit var groupsPrefs: SharedPreferences
    private lateinit var groupUsagePrefs: SharedPreferences
    private lateinit var backgroundMediaPrefs: SharedPreferences
    private lateinit var blockedWordsPrefs: SharedPreferences
    private lateinit var activityBlockerPrefs: SharedPreferences
    private lateinit var securityPrefs: SharedPreferences
    private lateinit var ratingPrefs: SharedPreferences
    private lateinit var visualBlockingPrefs: SharedPreferences
    private lateinit var usageWarningPrefs: SharedPreferences
    private lateinit var colorFilterPrefs: SharedPreferences

    private data class CompiledScreenRule(
        val rule: ScreenBlockRule,
        val wordPatterns: Map<String, Regex>
    )

    private var forbiddenPatterns: Map<String, Regex> = emptyMap()
    private var compiledScreenRules: List<CompiledScreenRule> = emptyList()
    private var targetPackages: Set<String> = emptySet()

    private val windowHierarchyTracker = WindowHierarchyTracker()
    private val activityClassCache = HashMap<String, Boolean>()
    private val browserRestrictionsSupportCache = HashMap<String, Boolean>()
    private var lastScreenBlockElapsedMs = 0L
    private var lastTrustedCooldownToastMs = 0L
    private var lastEmbeddedBrowserScanElapsedMs = 0L
    private var lastEmbeddedBrowserBlockElapsedMs = 0L

    private val activeWordBlockTracker = ActiveWordBlockTracker()

    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    // NSFW image/video monitoring: lazily created so the model is only loaded into memory
    // once the user actually opens the monitored app, and reused afterwards to avoid the
    // cost of reloading/re-initializing the interpreter on every screen.
    private var nsfwDetector: NsfwContentDetector? = null
    private var lastNsfwScanElapsedMs = 0L

    // Cached copies of visualBlockingPrefs (VisualBlockingSettings), refreshed in
    // updateVisualBlockingSettings() so onAccessibilityEvent doesn't hit SharedPreferences on
    // every event — kept in sync live via prefsListener while the settings screen is open.
    private var nsfwEnabled: Boolean = false
    private var nsfwTargetPackages: Set<String> = VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
    private var nsfwCategories: Set<String> = VisualBlockingSettings.DEFAULT_CATEGORIES
    private var nsfwThreshold: Float = VisualBlockingSettings.DEFAULT_THRESHOLD
    private var nsfwRescanMs: Int = VisualBlockingSettings.DEFAULT_RESCAN_MS
    private var nsfwCategoryThresholds: Map<String, Float> = emptyMap()
    private var nsfwSuspendEnabled: Boolean = false
    private var nsfwShowTriggers: Boolean = false
    private var nsfwSuspendBlockCount: Int = VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT
    private var nsfwSuspendWindowMinutes: Int = VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
    private var nsfwSuspendDurationMinutes: Int = VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES
    private var nsfwDisallowScreenshots: Boolean = false

    // Sliding-window block counter + persisted deadlines of the timed suspensions above.
    private lateinit var nsfwSuspensionTracker: VisualBlockingSuspensionTracker

    private var blockedWordsSuspendEnabled: Boolean = false
    private var blockedWordsSuspendBlockCount: Int = BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT
    private var blockedWordsSuspendWindowMinutes: Int = BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
    private var blockedWordsSuspendDurationMinutes: Int = BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES
    private lateinit var blockedWordsSuspensionTracker: BlockedWordsSuspensionTracker

    private var usageWarningEnabled: Boolean = UsageWarningSettings.DEFAULT_ENABLED
    private var usageWarningStages: List<UsageAlertStage> = emptyList()

    private var currentWarnKey: String? = null
    private var currentWarnIsSession: Boolean = false
    private var currentWarnIsGroup: Boolean = false

    private var activeStageId: String? = null

    // Pending "lift the suspension" callbacks, keyed by package so a new suspension of the same
    // app replaces the previous timer instead of racing it.
    private val nsfwSuspensionReleases = HashMap<String, Runnable>()
    private val blockedWordsSuspensionReleases = HashMap<String, Runnable>()

    // Same idea for the impulse block, which suspends its whole app list as one unit.
    private var impulseReleaseRunnable: Runnable? = null

    // NsfwContentDetector may use a GPU delegate, which LiteRT requires to be created and
    // driven from the same thread — this dedicated single-thread executor/dispatcher gives it
    // that guarantee across scans AND keeps takeScreenshot callbacks off the main thread so
    // high-frequency accessibility events can't stall screenshots.
    private val nsfwExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "NsfwDetector") }
    private val nsfwDispatcher = nsfwExecutor.asCoroutineDispatcher()

    private val nsfwStateLock = Any()
    private var nsfwScanInFlight = false
    private var nsfwTrailingScanPending = false
    private var nsfwRescanJob: Job? = null
    private var nsfwTrailingScanJob: Job? = null

    private var lastIdleActiveWordCheckElapsedMs = 0L

    // Frame-confirmation debouncing: requires 2 consecutive positive scans on the same package
    // before executing a block, filtering out transient single-frame false alarms.
    private var pendingNsfwViolationPkg: String? = null
    private var pendingNsfwViolationTimestamp = 0L
    private val inFlightPatchChecks = java.util.Collections.synchronizedSet(HashSet<String>())

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_PACKAGE_ADDED) return
            val packageName = intent.data?.encodedSchemeSpecificPart ?: return
            browserRestrictionsSupportCache.remove(packageName)
            PatchedApkEnforcer.invalidatePackageCache(packageName)

            val isUpdate = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            if (!isUpdate) {
                AppRepository.reapplyHiddenIfNeeded(packageName)
            }

            if (PatchedApkEnforcer.isEnabled(applicationContext)) {
                serviceScope.launch(Dispatchers.IO) {
                    val evaluations = PatchedApkEnforcer.evaluatePackage(applicationContext, packageName)
                    val violation = evaluations.firstOrNull { !it.isCompliant }
                    if (violation != null) {
                        Timber.w(
                            "PatchedApkEnforcer: suspending $packageName for rule '${violation.rule.name}' (${violation.result.status})"
                        )
                        withContext(Dispatchers.Main) {
                            suspendPackage(
                                packageName,
                                reason = SuspensionReason.MISSING_REQUIRED_PATCH,
                                details = "${violation.rule.name} (${violation.result.status.name})"
                            )
                        }
                    }
                }
            }

            if (AppRepository.isManuallyUnsuspended(packageName)) {
                Timber.d("Package $packageName is manually unsuspended by user, skipping automatic suspension")
                return
            }

            val manager = BrowserRestrictionsManager(applicationContext)
            val isBrowser = manager.isBrowser(packageName)
            val isNonCompliant = NonCompliantBrowsers.isNonCompliant(applicationContext, packageName)

            if (isBrowser || isNonCompliant) {
                val supportsRestrictions = manager.supportsRestrictions(packageName)
                if (supportsRestrictions) {
                    manager.applyRestrictions(
                        installed = !isUpdate,
                        packageNames = listOf(packageName),
                        applyExtensionBlocklist = !isUpdate
                    )
                    return
                }

                suspendPackage(packageName, reason = SuspensionReason.UNSUPPORTED_BROWSER)
                return
            }
            else {
                val isTorrentApp = manager.isTorrentApp(packageName)
                if (isTorrentApp && SecurityManager.isBlockTorrentsEnabled(applicationContext)) {
                    suspendPackage(packageName, reason = SuspensionReason.TORRENT_APP)
                    return
                }
            }

            if (CuratedBlockedApps.isCuratedBlocked(applicationContext, packageName)) {
                suspendPackage(packageName, reason = SuspensionReason.CURATED_BLOCKLIST)
                return
            }

            if (!isUpdate && SecurityManager.isPlayStoreRatingCheckEnabled(applicationContext)) {
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val info = PlayStoreRatingFetcher.fetch(packageName)

                        if (info.hasUnrestrictedInternet) {
                            val supportsRestrictions = manager.supportsRestrictions(packageName)
                            if (supportsRestrictions) {
                                manager.applyRestrictions(
                                    installed = true,
                                    packageNames = listOf(packageName)
                                )
                            } else {
                                withContext(Dispatchers.Main) {
                                    suspendPackage(packageName, reason = SuspensionReason.UNSUPPORTED_BROWSER)
                                }
                                ratingPrefs.edit { putBoolean(packageName, true) }
                                return@launch
                            }
                        }

                        if (info.hasExplicitContent) {
                            withContext(Dispatchers.Main) {
                                suspendPackage(packageName, reason = SuspensionReason.RATED_18_PLUS)
                            }
                            ratingPrefs.edit { putBoolean(packageName, true) }
                            return@launch
                        }

                        ratingPrefs.edit { putBoolean(packageName, false) }

                        if (QuarantineManager.quarantineIfEligible(applicationContext, packageName, info)) {
                            withContext(Dispatchers.Main) {
                                scheduleNextQuarantineExpiration()
                            }
                        }

                    } catch (e: HttpStatusException) {
                        Timber.w(e, "Play Store HTTP error checking $packageName (status=${e.statusCode})")
                        if (e.statusCode == 404) {
                            ratingPrefs.edit { putBoolean(packageName, false) }
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "Transient error checking Play Store rating for $packageName; will retry later")
                    }
                }
            }
        }
    }

    private var lastForegroundPackage: String? = null

    private val unlockRetryRunnable = Runnable { if (currentPackage == null) trackAppAlreadyInFront() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(unlockRetryRunnable)
                    stopNsfwRescan()
                    lastForegroundPackage = currentPackage
                    stopTrackingAndSave(screenOff = true)
                    currentPackage = null
                    syncVisualBlockingScreenshotRestriction()
                    windowHierarchyTracker.reset()
                    activeWordBlockTracker.reset()
                    evaluateBackgroundMedia()
                }

                Intent.ACTION_SCREEN_ON -> {
                    syncColorFilters()
                    checkAndScheduleQuarantineExpiration()
                    lastForegroundPackage?.let {
                        checkDateReset()
                        val now = SystemClock.elapsedRealtime()
                        synchronized(usageLock) {
                            currentPackage = it
                            val delta = usageTracker.setForeground(it, now) { pkg ->
                                AppGroupRepository.getGroupForPackage(pkg)?.id
                            }
                            persistUsageDelta(delta)
                        }
                        startTracking(it)
                        syncVisualBlockingScreenshotRestriction()
                        evaluateBackgroundMedia()
                    }
                }

                // A service that connected under the lock screen found no app to track; try again now.
                Intent.ACTION_USER_PRESENT -> {
                    if (currentPackage == null) {
                        handler.removeCallbacks(unlockRetryRunnable)
                        trackAppAlreadyInFront()
                        // The app's window may not be listed until the lock screen has gone: try once more.
                        handler.postDelayed(unlockRetryRunnable, UNLOCK_RETRY_MS)
                    }
                    // A video already playing sends no events, so scan without waiting for one.
                    handler.removeCallbacks(nsfwUnlockScanRunnable)
                    handler.postDelayed(nsfwUnlockScanRunnable, NSFW_UNLOCK_SCAN_DELAY_MS)
                    // Again, in case the window list was still catching up; the gap must exceed
                    // NSFW_SCAN_INTERVAL_MS.
                    handler.postDelayed(nsfwUnlockScanRunnable, NSFW_UNLOCK_SCAN_RETRY_MS)
                }

                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> syncColorFilters()
            }
        }
    }

    private val colorFilterObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            syncColorFilters()
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (prefs) {
            limitPrefs, weeklyLimitPrefs, sessionLimitPrefs, weeklySessionLimitPrefs -> {
                if (key == currentPackage) {
                    handler.removeCallbacks(blockRunnable)
                    currentPackage?.let { startTracking(it) }
                }
                applyPlayingMediaPackages(rawPlayingMediaPackages)
                persistControlledPackages()
            }

            reopenPrefs -> {
                persistControlledPackages()
            }

            timeWindowPrefs, weeklyTimeWindowPrefs -> {
                if (key == currentPackage) {
                    handler.removeCallbacks(blockRunnable)
                    handler.removeCallbacks(windowEndRunnable)
                    currentPackage?.let { startTracking(it) }
                }
                applyPlayingMediaPackages(rawPlayingMediaPackages)
                persistControlledPackages()
            }

            groupsPrefs -> {
                handler.removeCallbacks(blockRunnable)
                handler.removeCallbacks(windowEndRunnable)
                currentPackage?.let { startTracking(it) }
                syncBackgroundMediaMonitor()
                persistControlledPackages()
            }

            backgroundMediaPrefs -> {
                syncBackgroundMediaMonitor()
            }

            blockedWordsPrefs -> {
                updateForbiddenPatterns()
                persistControlledPackages()
            }

            activityBlockerPrefs -> {
                if (key == ScreenBlockerRepository.KEY_RULES) {
                    updateScreenBlockRules()
                    persistControlledPackages()
                }
            }

            visualBlockingPrefs -> {
                updateVisualBlockingSettings()
                persistControlledPackages()
            }

            colorFilterPrefs -> {
                syncColorFilters()
            }

            usageWarningPrefs -> {
                updateUsageWarningSettings()
                if (!usageWarningEnabled) {
                    cancelActiveUsageWarning()
                }
                currentPackage?.let { startTracking(it) }
            }

            securityPrefs -> {
                // Written by SecurityManager both when the panic button starts a block and when
                // the block is found to have run out.
                if (key == "impulse_block_active") syncImpulseSuspension()
            }
        }
    }

    private fun updateVisualBlockingSettings() {
        nsfwEnabled = visualBlockingPrefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)
        nsfwTargetPackages = visualBlockingPrefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES, VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        nsfwCategories = VisualBlockingSettings.sanitizeCategories(
            visualBlockingPrefs.getStringSet(
                VisualBlockingSettings.KEY_CATEGORIES, VisualBlockingSettings.DEFAULT_CATEGORIES
            )
        )
        nsfwRescanMs = VisualBlockingSettings.getRescanMs(visualBlockingPrefs)
        if (!nsfwEnabled || nsfwRescanMs == 0) stopNsfwRescan()
        nsfwThreshold = visualBlockingPrefs.getFloat(
            VisualBlockingSettings.KEY_THRESHOLD, VisualBlockingSettings.DEFAULT_THRESHOLD
        )
        nsfwCategoryThresholds = VisualBlockingSettings.parseCategoryThresholds(
            visualBlockingPrefs.getStringSet(VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS, null)
        )
        nsfwSuspendEnabled = visualBlockingPrefs.getBoolean(
            VisualBlockingSettings.KEY_SUSPEND_ENABLED, false
        )
        nsfwShowTriggers = visualBlockingPrefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false)
        nsfwSuspendBlockCount = visualBlockingPrefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT,
            VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT
        )
        nsfwSuspendWindowMinutes = visualBlockingPrefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES,
            VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
        )
        nsfwSuspendDurationMinutes = visualBlockingPrefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES,
            VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES
        )
        nsfwDisallowScreenshots = visualBlockingPrefs.getBoolean(
            VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, false
        )
        syncVisualBlockingScreenshotRestriction()
    }

    private fun updateUsageWarningSettings() {
        usageWarningEnabled = usageWarningPrefs.getBoolean(
            UsageWarningSettings.KEY_ENABLED, UsageWarningSettings.DEFAULT_ENABLED
        )
        usageWarningStages = UsageWarningSettings.loadOrSeedStages(usageWarningPrefs)
            .sortedByDescending { it.minutesBefore }
    }

    private fun cancelActiveUsageWarning() {
        val key = currentWarnKey ?: return
        val stageId = activeStageId ?: return
        UsageWarningNotifier.cancel(applicationContext, key, stageId)
    }

    private fun updateForbiddenPatterns() {
        val words = blockedWordsPrefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet()) ?: emptySet()
        forbiddenPatterns = words.associateWith { word ->
            BlockedWordMatcher.buildRegex(word)
        }
        targetPackages = blockedWordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()
        blockedWordsSuspendEnabled = blockedWordsPrefs.getBoolean(
            BlockedWordsSettings.KEY_SUSPEND_ENABLED, false
        )
        blockedWordsSuspendBlockCount = blockedWordsPrefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT,
            BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT
        )
        blockedWordsSuspendWindowMinutes = blockedWordsPrefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES,
            BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
        )
        blockedWordsSuspendDurationMinutes = blockedWordsPrefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES,
            BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES
        )
    }

    private fun updateScreenBlockRules() {
        val rules = ScreenBlockerRepository.getRules(applicationContext, forceRefresh = true)
        compiledScreenRules = rules.map { rule ->
            val patterns = if (rule.mode == ScreenBlockMode.PASSIVE_WORDS) {
                rule.words.associateWith { word -> BlockedWordMatcher.buildRegex(word) }
            } else {
                emptyMap()
            }
            CompiledScreenRule(rule, patterns)
        }
    }

    private val blockRunnable = Runnable {
        executeBlocking()
    }

    private val windowEndRunnable = Runnable {
        executeBlocking(outsideWindow = true)
    }

    private val bgMediaDeadlineRunnable = Runnable {
        evaluateBackgroundMedia()
    }

    private val warnTickRunnable = Runnable {
        tickUsageWarning()
    }

    private val colorFilterSyncRunnable = Runnable {
        syncColorFilters()
    }

    private val nightLightOverlay by lazy { NightLightOverlay(this) }
    private val secureScreenOverlay by lazy { SecureScreenOverlay(this) }

    private var colorFilterForegroundPackage: String? = null
    private var colorFilterAppliedModes: Set<ColorFilterMode> = emptySet()

    companion object {
        private const val MAX_CLICK_TEXT_NODES = 24
        private const val MAX_CLICK_TEXT_DEPTH = 4
        private const val MAX_QUERY_SCAN_NODES = 120
        private const val TOP_SEARCH_BAR_HEIGHT_RATIO = 0.18f

        private const val NSFW_SCAN_INTERVAL_MS = 2000L

        private const val NSFW_CONFIRM_WINDOW_MS = 4000L
        private const val NSFW_CONFIRM_RESCAN_DELAY_MS = 250L
        private const val NSFW_PENDING_RESET_MS = 2000L
        private const val ACTIVE_WORD_IDLE_CONTENT_INTERVAL_MS = 150L

        // The lock screen takes a moment to go away after unlock; until then the app's window isn't listed.
        private const val NSFW_UNLOCK_SCAN_DELAY_MS = 1000L
        private const val NSFW_UNLOCK_SCAN_RETRY_MS = 3500L

        private const val USAGE_WARNING_TICK_INTERVAL_MS = 2000L

        // --- Generic, app-agnostic media-detection signals, tried in this order for every app ---

        // 1) Node class-name substrings that indicate a view is likely rendering media. Covers
        // both the stock Android widgets and the common naming convention custom view classes
        // use across many apps' own codebases (e.g. "MediaFrameLayout", "PhotoView", "GifImageView").
        // Doesn't help with Compose apps, which collapse everything to plain "android.view.View".
        private val NSFW_MEDIA_CLASS_KEYWORDS = listOf(
            "Image", "Photo", "Video", "Media", "Player", "Gif", "TextureView", "SurfaceView", "WebView"
        )

        // Media classes that usually play video: a region of one keeps the periodic rescan going.
        private val NSFW_VIDEO_CLASS_KEYWORDS = listOf("Video", "Player", "SurfaceView", "TextureView")

        // 2) Shared PT/EN vocabulary for the media-type label apps set for screen readers — the
        // same list is checked against both fields, just with different strictness: contentDescription
        // is a curated a11y string an app author wrote on purpose, so a loose "contains" match is
        // safe; a node's plain text can be arbitrary user content (e.g. a chat message), so it's
        // only matched as a *prefix* to avoid tripping on a message that merely mentions "foto".
        private val NSFW_MEDIA_KEYWORDS = listOf(
            "imagem", "image", "picture", "foto", "photo", "vídeo", "video", "gif", "media", "mídia"
        )

        // 3) Narrow, app-specific exception: Reddit's feed thumbnails carry no media-specific text
        // at all — the only label on the card is a combined one for the whole post (rating tag +
        // title + attribution), e.g. "18+, Anal, Postado no r/short_porn 2 anos atrás, 5". This
        // isn't really a "media" signal, it's a "this is a post" signal used as a fallback proxy
        // until/unless the geometric fallback below is confirmed to find the same thumbnails on
        // its own (it targets exactly this kind of unlabeled-image gap, but more generically).
        private val NSFW_MEDIA_DESCRIPTION_PATTERNS = listOf(
            Regex("""^\d{1,2}\+,"""), // e.g. "18+, ..."
            Regex("postado (no|em)", RegexOption.IGNORE_CASE),
            Regex("posted (in|to)", RegexOption.IGNORE_CASE)
        )

        // 4) Geometric fallback for apps that expose neither a distinctive class name nor any
        // accessibility text on their media views (only tried when 1-3 find nothing on a given
        // screen, see findNsfwMediaRegions): a leaf node with no text/description at all, sized
        // and shaped like a plausible photo/video, is very likely to be an unlabeled image view —
        // this is the generic, app-agnostic case the keyword-based signals above can't cover.
        private const val NSFW_FALLBACK_MIN_ASPECT = 0.4f
        private const val NSFW_FALLBACK_MAX_ASPECT = 3.0f
        // Caps worst-case cost when a screen has many large, empty, unlabeled containers (which
        // aren't actually media) — the largest candidates are kept as the most plausible ones.
        private const val NSFW_FALLBACK_MAX_CANDIDATES = 5

        private const val NSFW_MIN_MEDIA_SIZE_DP = 96
        private const val NSFW_DIAG_MIN_SIZE_DP = 48
        private const val NSFW_DIAG_MAX_NODES = 40
        private const val KEY_ACCESSIBILITY_ADDED_DISALLOW_INSTALL_APPS =
            "accessibility_added_disallow_install_apps"
        private const val KEY_VISUAL_BLOCKING_APPLIED_DISALLOW_SCREENSHOTS =
            "visual_blocking_applied_disallow_screenshots"

        var isRunning by mutableStateOf(false)
            private set

        var disablingService = false
            private set

        var checkingRating = false
            private set

        private val usageLock = Any()

        private val usageTracker = ActiveUsageTracker()

        private const val BG_MEDIA_DEADLINE_REQUEST_CODE = 0x0B6AED

        fun onBackgroundMediaDeadline() {
            instance?.get()?.let { service ->
                service.handler.post { service.evaluateBackgroundMedia() }
            }
        }

        fun syncBackgroundMedia() {
            instance?.get()?.let { service ->
                service.handler.post {
                    service.syncBackgroundMediaMonitor()
                    service.evaluateBackgroundMedia()
                }
            }
        }

        fun getAppUsageMillis(context: Context, packageName: String): Long = synchronized(usageLock) {
            val saved = context.getSharedPreferences("internal_usage_stats", MODE_PRIVATE)
                .getLong(packageName, 0L)
            saved + usageTracker.liveMillisForApp(packageName, SystemClock.elapsedRealtime())
        }

        fun getGroupUsageMillis(context: Context, groupId: String, packageNames: Set<String>): Long =
            synchronized(usageLock) {
                val saved = context.getSharedPreferences("group_usage_stats", MODE_PRIVATE)
                    .getLong(groupId, 0L)
                saved + usageTracker.liveMillisForGroup(packageNames, SystemClock.elapsedRealtime())
            }

        fun prepareServiceDisable() { disablingService = true }

        /** Undoes [prepareServiceDisable] when the disable didn't happen, so a later one is punished again. */
        fun cancelServiceDisable() { disablingService = false }

        fun isServiceEnabled(context: Context): Boolean {
            val service = ComponentName(context, DechainerAccessibilityService::class.java)
            return android.provider.Settings.Secure.getString(
                context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )?.split(':')?.any { ComponentName.unflattenFromString(it) == service } == true
        }

        const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val ANDROID_PACKAGE = "android"
        private const val UNKNOWN_WINDOW_TYPE = -1

        private const val UNLOCK_RETRY_MS = 1000L

        /**
         * Whether a window-state change means the user switched apps. These don't, because counting them
         * would move [currentPackage] away from the app actually in use (pausing its visual scans and
         * giving its usage time and colour filters to another app):
         * - a keyboard showed up: an input-method window, or an unlisted window from an enabled keyboard
         *   ([isInputMethodPackage]);
         * - a window appeared on a private virtual display, e.g. a hidden 1x1 one ([onPrivateDisplay]);
         *   public displays (desktop mode, external or cover screens) still count;
         * - another app's overlay, such as a chat head, changed. Overlays report one of
         *   [NON_APP_WINDOW_TYPES]; they count only once [windowFocused], when the user is actually using
         *   them (e.g. a floating browser).
         * Any other type counts, including one Android reports as unknown (-1, as some split-screen halves
         * are), and so does null, a window that isn't listed yet, so a real switch is never missed.
         */
        internal fun isAppSwitchWindow(
            onPrivateDisplay: Boolean,
            windowType: Int?,
            windowFocused: Boolean,
            isInputMethodPackage: Boolean
        ): Boolean {
            if (onPrivateDisplay || windowType == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return false
            // Only unlisted ones: a keyboard app's listed windows (e.g. its settings) still count.
            if (isInputMethodPackage && windowType == null) return false
            return windowFocused || windowType !in NON_APP_WINDOW_TYPES
        }

        /**
         * Stricter than [isAppSwitchWindow]: colour-filter toggles write `Settings.Secure` (e.g.
         * `accessibility_display_daltonizer_enabled`), which triggers a display refresh that can
         * dismiss transient overlays (screenshot UI, IME bars, autofill/clipboard popups). Only real
         * app windows (`TYPE_APPLICATION`, unknown `-1` split-screen halves, or unlisted fullscreen
         * launches from non-keyboard packages) move the colour-filter foreground package; system or
         * accessibility overlays and unlisted non-fullscreen popups preserve the current filter state.
         */
        internal fun isColorFilterSwitchWindow(
            onPrivateDisplay: Boolean,
            windowType: Int?,
            isFullScreen: Boolean,
            isInputMethodPackage: Boolean
        ): Boolean {
            if (onPrivateDisplay) return false
            if (windowType == AccessibilityWindowInfo.TYPE_APPLICATION || windowType == UNKNOWN_WINDOW_TYPE) {
                return !isInputMethodPackage || isFullScreen
            }
            if (windowType == null) return isFullScreen && !isInputMethodPackage
            return false
        }

        /** Window types that are never an app's own screen: other apps' overlays and system decorations. */
        private val NON_APP_WINDOW_TYPES = setOf(
            AccessibilityWindowInfo.TYPE_SYSTEM,
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
            AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
        )

        /**
         * Whether an accessibility event's content belongs to [targetPackage] and may be scanned
         * for passive word blocking. Rejects keyboard (IME) windows (e.g. autocomplete/suggestion
         * bars), SystemUI, private virtual displays, accessibility overlays, split-screen dividers,
         * and events emitted by any package other than [targetPackage].
         */
        internal fun isPassiveWordEvent(
            targetPackage: String,
            eventPackage: String?,
            onPrivateDisplay: Boolean,
            windowType: Int?,
            isInputMethodPackage: Boolean
        ): Boolean {
            if (onPrivateDisplay) return false
            if (windowType == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return false
            if (windowType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                windowType == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
            ) return false
            if (eventPackage == null || eventPackage == SYSTEM_UI_PACKAGE) return false
            if (eventPackage != targetPackage) return false
            // Unlisted windows from an enabled keyboard are treated as IME overlays; its listed
            // app windows (e.g. keyboard settings) still have TYPE_APPLICATION.
            if (isInputMethodPackage && windowType == null) return false
            return true
        }

        /**
         * Whether [displayId] is a private display, given its [Display.getFlags] ([flags] is only asked
         * for other displays). The main display and events without a display are public. Android hides
         * other apps' private displays from this app, so a display it won't describe (null) is private.
         */
        internal fun isPrivateDisplay(displayId: Int, flags: () -> Int?): Boolean {
            if (displayId == Display.DEFAULT_DISPLAY || displayId == Display.INVALID_DISPLAY) return false
            val displayFlags = flags() ?: return true
            return displayFlags and Display.FLAG_PRIVATE != 0
        }

        @Volatile
        private var instance: WeakReference<DechainerAccessibilityService>? = null

        fun hasSecureSettingsPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        /** Packages with an app window on the default display; empty while the service isn't running. */
        fun visibleAppPackages(): Set<String> = runCatching {
            instance?.get()?.windows.orEmpty()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.displayId == Display.DEFAULT_DISPLAY }
                .mapNotNullTo(mutableSetOf()) { it.root?.packageName?.toString() }
        }.getOrDefault(emptySet())

        private fun enabledServices(context: Context): List<String> =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').filter { it.isNotBlank() }

        /** Whether this service is in the system's enabled list (it may not be bound yet). */
        fun isEnabledInSettings(context: Context): Boolean {
            val self = ComponentName(context, DechainerAccessibilityService::class.java)
            return enabledServices(context).any { ComponentName.unflattenFromString(it) == self }
        }

        /**
         * Adds or removes this service in the enabled list, keeping every other service. Needs
         * WRITE_SECURE_SETTINGS; returns false without it.
         */
        fun setEnabledInSettings(context: Context, enabled: Boolean): Boolean {
            val self = ComponentName(context, DechainerAccessibilityService::class.java)
            val others = enabledServices(context).filter { ComponentName.unflattenFromString(it) != self }
            val services = if (enabled) others + self.flattenToString() else others
            return try {
                val resolver = context.contentResolver
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services.joinToString(":"))
                if (enabled) {
                    Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                } else if (services.isEmpty()) {
                    Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
                }
                true
            } catch (e: SecurityException) {
                Timber.w(e, "WRITE_SECURE_SETTINGS missing; can't change the accessibility service")
                false
            }
        }

        private const val KEY_CONTROLLED_PACKAGES = "accessibility_controlled_packages"

        /**
         * What happens when the service goes away without [prepareServiceDisable]: the controlled apps (as
         * of the last unbind) are suspended, installs are blocked and the user is asked to turn the service
         * back on. [onServiceConnected] undoes it. Also applied when a trusted-apps pause can't turn the
         * service back on.
         */
        fun applyDisablePenalty(context: Context) {
            val app = context.applicationContext
            val securityPrefs = app.getSharedPreferences("security_prefs", Context.MODE_PRIVATE)
            val packages = securityPrefs.getStringSet(KEY_CONTROLLED_PACKAGES, emptySet()).orEmpty()
                .ifEmpty { AccessibilityBootProtection.getControlledPackages(app) }
            suspendPackages(app, packages.toTypedArray(), reason = SuspensionReason.ACCESSIBILITY_DISABLED)

            val dpm = app.getSystemService(DevicePolicyManager::class.java)
            val admin = ComponentName(app, DechainerDeviceAdminReceiver::class.java)
            if (dpm != null && dpm.isDeviceOwnerApp(app.packageName)) {
                val alreadyRestricted = dpm.getUserRestrictions(admin)
                    .getBoolean(UserManager.DISALLOW_INSTALL_APPS)
                if (!alreadyRestricted) {
                    securityPrefs.edit(commit = true) {
                        putBoolean(KEY_ACCESSIBILITY_ADDED_DISALLOW_INSTALL_APPS, true)
                    }
                    dpm.addUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
                }
            }

            app.startActivity(Intent(app, AccessibilityRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        fun suspendNonCompliantPatchedApps(
            context: Context,
            evaluations: List<PatchedApkEnforcer.PackageEvaluation>
        ): Int {
            val violations = evaluations.filter { !it.isCompliant }.distinctBy { it.packageName }
            var suspendedCount = 0
            for (violation in violations) {
                val count = suspendPackages(
                    context = context,
                    packages = arrayOf(violation.packageName),
                    suspend = true,
                    reason = SuspensionReason.MISSING_REQUIRED_PATCH,
                    details = "${violation.rule.name} (${violation.result.status.name})"
                )
                suspendedCount += count
            }
            return suspendedCount
        }

        private fun suspendPackages(
            context: Context,
            packages: Array<String>,
            suspend: Boolean = true,
            reason: SuspensionReason? = null,
            details: String? = null,
            notify: Boolean = true
        ): Int {
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return 0
            val admin = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
            if (!dpm.isAdminActive(admin)) return 0

            val eligiblePackages = packages.filter { pkg ->
                if (suspend) {
                    if (AppRepository.shouldBlockSuspension(pkg, reason)) {
                        Timber.d("Skipping automatic installation block ($reason) for $pkg: manually unsuspended by user")
                        false
                    } else {
                        true
                    }
                } else {
                    val manuallySuspended = AppRepository.isManuallySuspended(pkg)
                    if (manuallySuspended) {
                        Timber.d("Skipping automatic un-suspension of $pkg: manually suspended by user")
                    }
                    !manuallySuspended
                }
            }.toTypedArray()

            if (eligiblePackages.isEmpty()) return 0

            val failed = dpm.setPackagesSuspended(admin, eligiblePackages, suspend).orEmpty().toSet()
            val succeeded = eligiblePackages.filter { it !in failed }
            if (failed.isNotEmpty()) {
                Timber.w("setPackagesSuspended($suspend) failed for: $failed")
            }
            if (succeeded.isEmpty()) return 0

            // Suspension changed outside AppRepository, so the cached AppItem list is now stale.
            // Without this the Apps tab keeps showing the pre-suspension state (e.g. "Suspend" on an
            // app the 18+ / browser / torrent rules just suspended).
            AppRepository.invalidateCache()
            if (suspend && reason != null) {
                succeeded.forEach { pkg ->
                    SuspensionLogRepository.log(context, pkg, reason, details)
                    if (notify && reason.shouldNotifyUser) {
                        SuspensionNotifier.notify(context, pkg, reason, details)
                    }
                    if (reason.isInstallationBlock) {
                        QuarantineManager.confirmQuarantine(context, pkg)
                    }
                }
            }
            return succeeded.size
        }

        private const val SCREEN_BLOCK_DEBOUNCE_MS = 450L
        private const val EMBEDDED_BROWSER_SCAN_INTERVAL_MS = 500L
        private const val EMBEDDED_BROWSER_BLOCK_DEBOUNCE_MS = 1500L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        bound = true
        instance = WeakReference(this)
        disablingService = false
        CrashLogRepository.recordServiceEvent(applicationContext, "onServiceConnected")

        limitPrefs = getSharedPreferences(AppTimeLimits.PREFS_NAME, MODE_PRIVATE)
        weeklyLimitPrefs = getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, MODE_PRIVATE)
        sessionLimitPrefs = getSharedPreferences(AppSessionLimits.PREFS_NAME, MODE_PRIVATE)
        weeklySessionLimitPrefs = getSharedPreferences(AppSessionLimits.WEEKLY_PREFS_NAME, MODE_PRIVATE)
        sessionTracker = SessionLimitTracker.fromContext(applicationContext)
        usagePrefs = getSharedPreferences("internal_usage_stats", MODE_PRIVATE)
        reopenPrefs = getSharedPreferences("reopen_times", MODE_PRIVATE)
        timeWindowPrefs = getSharedPreferences(AppTimeWindows.PREFS_NAME, MODE_PRIVATE)
        weeklyTimeWindowPrefs = getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, MODE_PRIVATE)
        groupsPrefs = getSharedPreferences(AppGroupRepository.PREFS_NAME, MODE_PRIVATE)
        groupUsagePrefs = getSharedPreferences("group_usage_stats", MODE_PRIVATE)
        backgroundMediaPrefs = getSharedPreferences(AppBackgroundMediaSettings.PREFS_NAME, MODE_PRIVATE)

        val persistedUsageDate = StatsRepository.getLiveUsageDate(applicationContext)
        if (persistedUsageDate != null) {
            lastCheckDate = persistedUsageDate
        } else {
            lastCheckDate = LocalDate.now().toString()
            StatsRepository.setLiveUsageDate(applicationContext, lastCheckDate)
        }
        checkDateReset()
        blockedWordsPrefs = getSharedPreferences(BlockedWordsSettings.PREFS_NAME, MODE_PRIVATE)
        activityBlockerPrefs = getSharedPreferences(ScreenBlockerRepository.PREFS_NAME, MODE_PRIVATE)
        securityPrefs = getSharedPreferences("security_prefs", MODE_PRIVATE)
        ratingPrefs = getSharedPreferences("app_ratings", MODE_PRIVATE)
        visualBlockingPrefs = getSharedPreferences(VisualBlockingSettings.PREFS_NAME, MODE_PRIVATE)
        usageWarningPrefs = getSharedPreferences(UsageWarningSettings.PREFS_NAME, MODE_PRIVATE)
        colorFilterPrefs = getSharedPreferences(ColorFilterSettings.PREFS_NAME, MODE_PRIVATE)
        ColorFilterSettings.migrate(colorFilterPrefs)
        nsfwSuspensionTracker = VisualBlockingSuspensionTracker(applicationContext)
        blockedWordsSuspensionTracker = BlockedWordsSuspensionTracker(applicationContext)

        limitPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        weeklyLimitPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        sessionLimitPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        weeklySessionLimitPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        reopenPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        timeWindowPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        weeklyTimeWindowPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        groupsPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        backgroundMediaPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        blockedWordsPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        activityBlockerPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        visualBlockingPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        usageWarningPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        colorFilterPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        securityPrefs.registerOnSharedPreferenceChangeListener(prefsListener)

        updateForbiddenPatterns()
        updateScreenBlockRules()
        updateVisualBlockingSettings()
        updateUsageWarningSettings()

        ColorFilterController.observedUris.forEach {
            contentResolver.registerContentObserver(it, false, colorFilterObserver)
        }
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, inputMethodObserver
        )
        syncColorFilters()

        val blockedPackages = getControlledPackages()
        AccessibilityBootProtection.recordExpectedEnabled(applicationContext, true)
        persistControlledPackages()
        suspendPackages(blockedPackages, false)

        // Must run after the un-suspend above, which would otherwise release a package that is
        // still serving a visual-blocking suspension, a blocked-words suspension, an impulse block
        // or a focus period.
        restoreNsfwSuspensions()
        restoreBlockedWordsSuspensions()
        syncImpulseSuspension()
        FocusMode.sync(applicationContext)
        enforceNonCompliantBrowsers()
        syncNonCompliantBrowsers()
        enforceCuratedBlockedApps()
        syncCuratedBlockedApps()
        checkAndScheduleQuarantineExpiration()

        if (AccessibilityKeepAliveSettings.isEnabled(this)) {
            AccessibilityKeepAliveService.start(this)
        }

        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(this, DechainerDeviceAdminReceiver::class.java)
        if (securityPrefs.getBoolean(KEY_ACCESSIBILITY_ADDED_DISALLOW_INSTALL_APPS, false)) {
            securityPrefs.edit { remove(KEY_ACCESSIBILITY_ADDED_DISALLOW_INSTALL_APPS) }
            if (dpm.isDeviceOwnerApp(packageName) &&
                !PermanentRestrictionsManager.isDpcPermanent(this, UserManager.DISALLOW_INSTALL_APPS)
            ) {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
            }
        }
        if (securityPrefs.getBoolean(KEY_VISUAL_BLOCKING_APPLIED_DISALLOW_SCREENSHOTS, false)) {
            securityPrefs.edit { remove(KEY_VISUAL_BLOCKING_APPLIED_DISALLOW_SCREENSHOTS) }
            if (dpm.isDeviceOwnerApp(packageName)) {
                runCatching { dpm.setScreenCaptureDisabled(admin, false) }
            }
        }
        ApkUpdateInstaller.restoreUnknownSourcesRestrictionsIfIdle(applicationContext)

        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, packageFilter)

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        registerReceiver(screenReceiver, screenFilter)
        handler.post {
            trackAppAlreadyInFront()
            if (nsfwEnabled) maybeScanForNsfwContent()
        }

        backgroundMediaMonitor = BackgroundMediaMonitor(applicationContext, handler) { playing ->
            rawPlayingMediaPackages = playing
            applyPlayingMediaPackages(playing)
        }
        MediaSessionMonitorService.onConnectionChanged = { _ ->
            handler.post { syncBackgroundMediaMonitor() }
        }
        syncBackgroundMediaMonitor()

        if (BuildConfig.DEBUG) {
            val filter = IntentFilter("io.github.warleysr.dechainer.DEBUG_INSTALL")
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    disablingService = true
                    AccessibilityBootProtection.recordExpectedEnabled(context, false)
                    context.getSharedPreferences("security_prefs", MODE_PRIVATE).edit {
                        putBoolean(SecurityManager.DEBUG_AUTO_START_SESSION_KEY, true)
                    }
                    SecurityManager.suspendUnknownSourcesRestrictionForDebugInstall(context)
                    FocusService.stopForDebugInstall(context)
                    AccessibilityKeepAliveService.stopForDebugInstall(context)
                    disableSelf()
                }
            }

            // Require DUMP (signature|privileged|development) so adb shell can trigger debug installs
            // while regular third-party apps cannot send this broadcast.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    receiver,
                    filter,
                    android.Manifest.permission.DUMP,
                    null,
                    RECEIVER_EXPORTED
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(receiver, filter, android.Manifest.permission.DUMP, null)
            }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        CrashLogRepository.recordServiceEvent(
            applicationContext,
            "onUnbind (disablingService=$disablingService)"
        )
        unregisterReceiver(packageReceiver)
        unregisterReceiver(screenReceiver)
        limitPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        weeklyLimitPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        sessionLimitPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        weeklySessionLimitPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        reopenPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        timeWindowPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        weeklyTimeWindowPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        groupsPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        backgroundMediaPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        MediaSessionMonitorService.onConnectionChanged = null
        backgroundMediaMonitor?.stop()
        backgroundMediaMonitor = null
        rawPlayingMediaPackages = emptySet()
        cancelBackgroundMediaDeadline()
        blockedWordsPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        activityBlockerPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        visualBlockingPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        usageWarningPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        colorFilterPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        securityPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        contentResolver.unregisterContentObserver(colorFilterObserver)
        contentResolver.unregisterContentObserver(inputMethodObserver)
        handler.removeCallbacks(colorFilterSyncRunnable)
        handler.removeCallbacks(unlockRetryRunnable)
        bound = false
        stopNsfwRescan()
        // Must run after unregistering the observer, or restoring would re-enforce the modes.
        ColorFilterController.release(applicationContext)
        nightLightOverlay.hide()
        impulseReleaseRunnable?.let { handler.removeCallbacks(it) }
        impulseReleaseRunnable = null
        quarantineExpirationRunnable?.let { handler.removeCallbacks(it) }
        quarantineExpirationRunnable = null
        // Drop the pending release timers: with the service gone the block below re-suspends the
        // controlled packages on purpose, and a stale timer firing afterwards would undo that.
        // The deadlines stay persisted, so restoreNsfwSuspensions() and restoreBlockedWordsSuspensions()
        // pick them up on reconnect.
        nsfwSuspensionReleases.values.forEach { handler.removeCallbacks(it) }
        nsfwSuspensionReleases.clear()
        blockedWordsSuspensionReleases.values.forEach { handler.removeCallbacks(it) }
        blockedWordsSuspensionReleases.clear()
        restoreVisualBlockingScreenshotRestriction()
        stopTrackingAndSave()
        synchronized(usageLock) {
            val delta = usageTracker.clear(SystemClock.elapsedRealtime()) { pkg ->
                AppGroupRepository.getGroupForPackage(pkg)?.id
            }
            persistUsageDelta(delta)
        }
        // Close on the same thread that created/drove it (GPU delegate requirement), then let
        // that queued close finish before shutting the dispatcher's executor down.
        val detectorToClose = nsfwDetector
        nsfwDetector = null
        if (detectorToClose != null) {
            serviceScope.launch(nsfwDispatcher) { detectorToClose.close() }
        }
        nsfwDispatcher.close()
        isRunning = false
        // An old instance can unbind after a newer one connected; only clear the reference to this one.
        if (instance?.get() === this) instance = null

        if (disablingService) {
            AccessibilityKeepAliveService.stop(applicationContext)
        }

        // Saved so a penalty applied while the service is off (or during Direct Boot) covers the same apps.
        persistControlledPackages()
        if (!disablingService && !AccessibilityBootProtection.tryAutoReenable(this)) {
            applyDisablePenalty(this)
        }

        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        CrashLogRepository.recordServiceEvent(applicationContext, "onInterrupt")
        stopNsfwRescan()
        handler.removeCallbacks(blockRunnable)
        handler.removeCallbacks(windowEndRunnable)
        handler.removeCallbacks(warnTickRunnable)
        cancelBackgroundMediaDeadline()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val switchContext = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            evaluateWindowSwitch(event)
        } else {
            null
        }
        val isSwitch = switchContext?.isAppSwitch == true
        if (switchContext?.isColorFilterSwitch == true) {
            onColorFilterForegroundChanged(event)
        }
        if (event.packageName == packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val className = event.className?.toString()
                if (className != null && className.startsWith(packageName)) {
                    stopTrackingAndSave()
                    currentPackage = null
                    syncVisualBlockingScreenshotRestriction()
                    windowHierarchyTracker.reset()
                    activeWordBlockTracker.reset()
                    syncBackgroundMediaMonitor()
                    evaluateBackgroundMedia()
                }
            }
            return
        }

        // Visual blocking covers every window of a target app (split screen, picture-in-picture,
        // floating players), not only the app in front, so the event's own package counts too.
        if (nsfwEnabled &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) &&
            (event.packageName?.toString() in nsfwTargetPackages || currentPackage in nsfwTargetPackages)
        ) {
            maybeScanForNsfwContent()
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            handleActiveBlockingEvent(event)
        }

        // App tracking to control time limits and time between re-openings
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val newPackage = event.packageName?.toString() ?: return
            val className = event.className?.toString() ?: ""
            if (!isSwitch) return

            if (newPackage != currentPackage && handleTrustedAppLaunch(newPackage)) return

            handleActiveBlockingWindowStateChanged(newPackage)

            if (newPackage != currentPackage) switchTo(newPackage)

            // Checked on every launcher event, not just on a package change: going from recents to home stays in the launcher.
            if (pendingLeaves.isNotEmpty() && homeScreenDetector.isHomeScreen(event, rootInActiveWindow)) {
                pendingLeaves.forEach { (pkg, leftAt) -> lastClosedTimes[pkg] = leftAt }
                pendingLeaves.clear()
            }

            if (className.isNotBlank()) {
                val isActivity = isActivityClass(newPackage, className)
                val liveWindowIds = getLiveAppWindowIds(newPackage)
                val currentPath = windowHierarchyTracker.onWindowStateChanged(
                    packageName = newPackage,
                    className = className,
                    windowId = event.windowId,
                    isActivity = isActivity,
                    liveWindowIds = liveWindowIds
                )
                ScreenBlockerRepository.recordPath(applicationContext, newPackage, currentPath)

                val totalMatch = compiledScreenRules.firstOrNull {
                    it.rule.mode == ScreenBlockMode.TOTAL &&
                        ScreenRuleMatcher.matches(it.rule, newPackage, currentPath)
                }
                if (totalMatch != null) {
                    val nowMs = SystemClock.elapsedRealtime()
                    if (nowMs - lastScreenBlockElapsedMs >= SCREEN_BLOCK_DEBOUNCE_MS) {
                        lastScreenBlockElapsedMs = nowMs
                        StatsRepository.recordBlockEvent(
                            applicationContext,
                            BlockEventType.ACTIVITY,
                            newPackage,
                            currentPath.joinToString(" > ")
                        )
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    return
                }

                checkPassiveScreenRules(newPackage, currentPath, event)
            }
            checkEmbeddedBrowser(newPackage, forceImmediate = true)
        }

        // Passive blocking: when a forbidden word appears in a targeted window/hierarchy
        else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val pkg = currentPackage ?: return

            checkEmbeddedBrowser(pkg)

            if (SecurityManager.isPlayStoreRatingCheckEnabled(applicationContext) &&
                !ratingPrefs.contains(pkg) &&
                !checkingRating
            ) {
                if (AppRepository.isManuallyUnsuspended(pkg)) {
                    return
                }
                checkingRating = true
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val info = PlayStoreRatingFetcher.fetch(pkg)

                        if (info.hasUnrestrictedInternet) {
                            val manager = BrowserRestrictionsManager(applicationContext)
                            val supportsRestrictions = manager.supportsRestrictions(pkg)
                            if (supportsRestrictions) {
                                manager.applyRestrictions(packageNames = listOf(pkg))
                            } else {
                                withContext(Dispatchers.Main) {
                                    suspendPackage(pkg, reason = SuspensionReason.UNSUPPORTED_BROWSER)
                                }
                                ratingPrefs.edit { putBoolean(pkg, true) }
                                return@launch
                            }
                        }

                        if (info.hasExplicitContent)
                            withContext(Dispatchers.Main) {
                                suspendPackage(pkg, reason = SuspensionReason.RATED_18_PLUS)
                            }

                        ratingPrefs.edit { putBoolean(pkg, info.hasExplicitContent) }
                    } catch (e: HttpStatusException) {
                        Timber.w(e, "Play Store HTTP error checking $pkg (status=${e.statusCode})")
                        if (e.statusCode == 404) {
                            ratingPrefs.edit { putBoolean(pkg, false) }
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "Transient error checking Play Store rating for $pkg; will retry later")
                    } finally {
                        checkingRating = false
                    }
                }
            }

            val hasPassiveForPkg = compiledScreenRules.any {
                it.rule.mode == ScreenBlockMode.PASSIVE_WORDS &&
                    (it.rule.packageName == pkg || it.rule.isLegacyClassOnly)
            }
            if (hasPassiveForPkg && isPassiveContentEventForPackage(event, pkg)) {
                val currentPath = windowHierarchyTracker.onWindowContentChanged(
                    packageName = pkg,
                    windowId = event.windowId,
                    liveWindowIds = getLiveAppWindowIds(pkg)
                )
                checkPassiveScreenRules(pkg, currentPath, event)
            }
        }
    }

    private fun switchTo(newPackage: String) {
        stopTrackingAndSave()
        pendingLeaves.remove(newPackage)
        checkDateReset()
        val now = SystemClock.elapsedRealtime()
        synchronized(usageLock) {
            currentPackage = newPackage
            val delta = usageTracker.setForeground(newPackage, now) { pkg ->
                AppGroupRepository.getGroupForPackage(pkg)?.id
            }
            persistUsageDelta(delta)
        }
        startTracking(newPackage)
        checkPatchedApkOnForeground(newPackage)
        if (hasAnyBackgroundMediaTrackingEnabled() && backgroundMediaMonitor?.isStarted() == false) {
            syncBackgroundMediaMonitor()
        }
        evaluateBackgroundMedia()
        activeWordBlockTracker.reset()

        if (nsfwEnabled && newPackage in nsfwTargetPackages) {
            warmUpNsfwDetector()
        }
        syncVisualBlockingScreenshotRestriction()
    }

    private fun checkPatchedApkOnForeground(pkg: String) {
        if (pkg == packageName || pkg == SYSTEM_UI_PACKAGE) return
        if (!PatchedApkEnforcer.isEnabled(applicationContext)) return
        if (PatchedApkEnforcer.isCachedCompliant(applicationContext, pkg)) return
        if (!inFlightPatchChecks.add(pkg)) return

        serviceScope.launch(Dispatchers.IO) {
            try {
                val evaluations = PatchedApkEnforcer.evaluatePackage(applicationContext, pkg)
                val violation = evaluations.firstOrNull { !it.isCompliant }
                if (violation == null) {
                    PatchedApkEnforcer.markCachedCompliant(applicationContext, pkg)
                } else {
                    Timber.w(
                        "PatchedApkEnforcer (foreground): suspending $pkg for rule '${violation.rule.name}' (${violation.result.status})"
                    )
                    withContext(Dispatchers.Main) {
                        suspendPackage(
                            pkg,
                            reason = SuspensionReason.MISSING_REQUIRED_PATCH,
                            details = "${violation.rule.name} (${violation.result.status.name})"
                        )
                        if (currentPackage == pkg) {
                            performGlobalAction(GLOBAL_ACTION_HOME)
                        }
                    }
                }
            } finally {
                inFlightPatchChecks.remove(pkg)
            }
        }
    }

    /**
     * Nothing tells a newly connected service which app is already in front, and that app may send no
     * window-state change for a long time; without this its limits and checks wouldn't apply until then.
     */
    private fun trackAppAlreadyInFront() {
        if (!isRunning) return
        val pkg = runCatching {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
                ?.root?.packageName?.toString()
        }.getOrNull() ?: return
        if (pkg == packageName || pkg == SYSTEM_UI_PACKAGE || pkg == currentPackage) return
        if (pkg in TrustedApps.getPackages(applicationContext) &&
            TrustedAppsPause.cooldownRemainingMillis(applicationContext) > 0
        ) {
            blockTrustedAppDuringCooldown()
            return
        }
        switchTo(pkg)
        setColorFilterForeground(pkg)
        checkEmbeddedBrowser(pkg, forceImmediate = true)
    }

    private fun handleTrustedAppLaunch(pkg: String): Boolean {
        return when (TrustedAppsPause.pauseForApp(applicationContext, pkg)) {
            TrustedAppsPause.Result.STARTED -> true
            TrustedAppsPause.Result.COOLDOWN -> {
                blockTrustedAppDuringCooldown()
                true
            }
            TrustedAppsPause.Result.NOT_ALLOWED -> false
        }
    }

    private fun blockTrustedAppDuringCooldown() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrustedCooldownToastMs >= 1500L) {
            lastTrustedCooldownToastMs = now
            val seconds = (TrustedAppsPause.cooldownRemainingMillis(applicationContext) + 999) / 1000
            handler.post {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.trusted_apps_cooldown_active, seconds),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private data class WindowSwitchContext(
        val isAppSwitch: Boolean,
        val isColorFilterSwitch: Boolean
    )

    /** Evaluates whether [event] is an app switch for app tracking and (more strictly) for colour filters. */
    private fun evaluateWindowSwitch(event: AccessibilityEvent): WindowSwitchContext {
        val pkg = event.packageName?.toString() ?: return WindowSwitchContext(false, false)
        if (pkg == SYSTEM_UI_PACKAGE) return WindowSwitchContext(false, false)
        val displayId = eventDisplayId(event)
        val onPrivateDisplay = isPrivateDisplay(displayId)
        val window = if (onPrivateDisplay) null else windowOnDisplay(displayId, event.windowId)
        val isKeyboard = pkg in enabledInputMethodPackages()
        val appSwitch = isAppSwitchWindow(onPrivateDisplay, window?.type, window?.isFocused == true, isKeyboard)
        val colorFilterSwitch = appSwitch &&
            pkg != ANDROID_PACKAGE &&
            isColorFilterSwitchWindow(onPrivateDisplay, window?.type, event.isFullScreen, isKeyboard)
        if (!appSwitch) {
            Timber.d(
                "Ignoring window change from $pkg (display=$displayId, private=$onPrivateDisplay, " +
                    "windowType=${window?.type}, focused=${window?.isFocused}, keyboard=$isKeyboard)"
            )
        } else if (!colorFilterSwitch) {
            Timber.d(
                "Preserving colour filter state on transient window from $pkg " +
                    "(windowType=${window?.type}, fullScreen=${event.isFullScreen}, keyboard=$isKeyboard)"
            )
        }
        return WindowSwitchContext(appSwitch, colorFilterSwitch)
    }

    // Enabled keyboards change rarely; cached, and cleared by inputMethodObserver when they do.
    @Volatile
    private var inputMethodPackages: Set<String>? = null

    private val inputMethodObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            inputMethodPackages = null
        }
    }

    // Cached only once read, so a failed lookup is retried on the next event.
    private fun enabledInputMethodPackages(): Set<String> = inputMethodPackages ?: runCatching {
        getSystemService(InputMethodManager::class.java)?.enabledInputMethodList
            ?.mapTo(mutableSetOf()) { it.packageName }
    }.getOrNull()?.also { inputMethodPackages = it } ?: emptySet()

    /**
     * The display [event] happened on. [AccessibilityEvent.getDisplayId] needs Android 13; before that the
     * event is taken to be on the main screen, so a real switch isn't missed. Android 11 and 12 don't list
     * windows of app-owned private displays to accessibility services at all, so there's no other way to
     * tell, and private displays aren't detected there.
     */
    private fun eventDisplayId(event: AccessibilityEvent): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) event.displayId else Display.DEFAULT_DISPLAY

    private fun isPrivateDisplay(displayId: Int): Boolean {
        val displayManager = getSystemService(DisplayManager::class.java) ?: return false
        return isPrivateDisplay(displayId) { displayManager.getDisplay(displayId)?.flags }
    }

    /** [getWindows] only lists the default display's windows. */
    private fun windowOnDisplay(displayId: Int, windowId: Int): AccessibilityWindowInfo? = runCatching {
        val displayWindows = if (displayId == Display.DEFAULT_DISPLAY) windows else windowsOnAllDisplays[displayId]
        displayWindows?.firstOrNull { it.id == windowId }
    }.getOrNull()

    private fun isActivityClass(pkg: String, className: String): Boolean {
        val key = "$pkg/$className"
        activityClassCache[key]?.let { return it }
        val isAct = try {
            packageManager.getActivityInfo(ComponentName(pkg, className), 0)
            true
        } catch (_: Exception) {
            false
        }
        if (activityClassCache.size > 500) activityClassCache.clear()
        activityClassCache[key] = isAct
        return isAct
    }

    private fun getLiveAppWindowIds(pkg: String): Set<Int> {
        val result = mutableSetOf<Int>()
        try {
            windows?.forEach { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = window.root
                    if (root != null) {
                        try {
                            if (root.packageName?.toString() == pkg) {
                                result.add(window.id)
                            }
                        } finally {
                            root.recycle()
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun isPassiveContentEventForPackage(event: AccessibilityEvent, targetPackage: String): Boolean {
        val eventPackage = event.packageName?.toString()
        val displayId = eventDisplayId(event)
        val onPrivateDisplay = isPrivateDisplay(displayId)
        val window = if (onPrivateDisplay) null else windowOnDisplay(displayId, event.windowId)
        val isKeyboard = eventPackage != null && eventPackage in enabledInputMethodPackages()
        return isPassiveWordEvent(
            targetPackage = targetPackage,
            eventPackage = eventPackage,
            onPrivateDisplay = onPrivateDisplay,
            windowType = window?.type,
            isInputMethodPackage = isKeyboard
        )
    }

    private fun checkPassiveScreenRules(
        pkg: String,
        currentPath: List<String>,
        event: AccessibilityEvent
    ) {
        if (!isPassiveContentEventForPackage(event, pkg)) return

        val matchingRules = compiledScreenRules.filter {
            it.rule.mode == ScreenBlockMode.PASSIVE_WORDS &&
                it.wordPatterns.isNotEmpty() &&
                ScreenRuleMatcher.matches(it.rule, pkg, currentPath)
        }
        if (matchingRules.isEmpty()) return

        val screenText = buildScreenText(event, pkg) ?: return

        for (compiled in matchingRules) {
            for ((word, regex) in compiled.wordPatterns) {
                if (regex.containsMatchIn(screenText)) {
                    val nowMs = SystemClock.elapsedRealtime()
                    if (nowMs - lastScreenBlockElapsedMs >= SCREEN_BLOCK_DEBOUNCE_MS) {
                        lastScreenBlockElapsedMs = nowMs
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        showBlockedActivity(word)
                    }
                    return
                }
            }
        }
    }

    private fun buildScreenText(event: AccessibilityEvent, expectedPackage: String): String? {
        val sb = StringBuilder()

        event.text.forEach { sb.append(it).append(' ') }

        val rootNode = event.source ?: rootInActiveWindow
        rootNode?.also { root ->
            try {
                val nodePkg = root.packageName?.toString()
                val nodeWindowType = runCatching {
                    val w = root.window
                    try {
                        w?.type
                    } finally {
                        w?.recycle()
                    }
                }.getOrNull()
                val validNode = nodeWindowType != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                    nodeWindowType != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                    nodeWindowType != AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER &&
                    (nodePkg == null || nodePkg == expectedPackage)
                if (validNode) {
                    fun traverse(node: AccessibilityNodeInfo) {
                        node.text?.let { sb.append(it).append(' ') }
                        node.contentDescription?.let { sb.append(it).append(' ') }
                        for (i in 0 until node.childCount) {
                            val child = node.getChild(i) ?: continue
                            try {
                                traverse(child)
                            } finally {
                                child.recycle()
                            }
                        }
                    }
                    traverse(root)
                }
            } finally {
                root.recycle()
            }
        }

        return sb.toString().trim().takeIf { it.isNotBlank() }
    }

    private fun showBlockedActivity(
        forbiddenWord: String,
        blockedPackage: String? = null,
        suspendedMinutes: Int = 0
    ) {
        val pkg = blockedPackage ?: currentPackage ?: packageName
        StatsRepository.recordBlockEvent(
            applicationContext,
            BlockEventType.WORD,
            pkg,
            forbiddenWord
        )
        if (QuarantineManager.onBlockTriggered(applicationContext, pkg)) {
            scheduleNextQuarantineExpiration()
        }
        serviceScope.launch {
            withContext(Dispatchers.Main) {
                val intent = Intent(
                    this@DechainerAccessibilityService, BlockedWordActivity::class.java
                ).apply {
                    flags = FLAG_ACTIVITY_NEW_TASK
                    putExtra("word", forbiddenWord)
                    putExtra(BlockedWordActivity.EXTRA_SUSPENDED_MINUTES, suspendedMinutes)
                }
                startActivity(intent)
            }
        }
    }

    private var quarantineExpirationRunnable: Runnable? = null

    private fun checkAndScheduleQuarantineExpiration() {
        QuarantineManager.expireDueQuarantines(applicationContext)
        scheduleNextQuarantineExpiration()
    }

    private fun scheduleNextQuarantineExpiration() {
        quarantineExpirationRunnable?.let { handler.removeCallbacks(it) }
        quarantineExpirationRunnable = null

        val nextExpiry = QuarantineManager.getNextExpirationTime(applicationContext) ?: return
        val delayMs = (nextExpiry - System.currentTimeMillis()).coerceAtLeast(0L)
        val runnable = Runnable {
            quarantineExpirationRunnable = null
            QuarantineManager.expireDueQuarantines(applicationContext)
            scheduleNextQuarantineExpiration()
        }
        quarantineExpirationRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun enforceNonCompliantBrowsers() {
        val packages = NonCompliantBrowsers.getPackages(applicationContext)
        if (packages.isEmpty()) return

        val toSuspend = packages.filter { pkg ->
            val installed = runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess
            installed &&
                !DeviceAdmin.isPackageSuspended(pkg, ifUnreadable = true) &&
                !AppRepository.isManuallyUnsuspended(pkg)
        }
        if (toSuspend.isNotEmpty()) {
            suspendPackages(toSuspend.toTypedArray(), reason = SuspensionReason.UNSUPPORTED_BROWSER)
        }
    }

    private fun syncNonCompliantBrowsers() {
        serviceScope.launch(Dispatchers.IO) {
            val result = NonCompliantBrowsers.syncIfNeeded(applicationContext)
            if (result is NonCompliantBrowsers.SyncResult.Updated) {
                withContext(Dispatchers.Main) {
                    browserRestrictionsSupportCache.clear()
                    enforceNonCompliantBrowsers()
                }
            }
        }
    }

    private fun enforceCuratedBlockedApps() {
        val packages = CuratedBlockedApps.getAllBlockedPackages(applicationContext)
        if (packages.isEmpty()) return

        val toSuspend = packages.filter { pkg ->
            val installed = runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess
            installed &&
                !DeviceAdmin.isPackageSuspended(pkg, ifUnreadable = true) &&
                !AppRepository.isManuallyUnsuspended(pkg)
        }
        if (toSuspend.isNotEmpty()) {
            suspendPackages(toSuspend.toTypedArray(), reason = SuspensionReason.CURATED_BLOCKLIST)
        }
    }

    private fun syncCuratedBlockedApps() {
        serviceScope.launch(Dispatchers.IO) {
            val result = CuratedBlockedApps.syncIfNeeded(applicationContext)
            if (result is CuratedBlockedApps.SyncResult.Updated) {
                withContext(Dispatchers.Main) {
                    enforceCuratedBlockedApps()
                }
            }
        }
    }

    private fun supportsBrowserRestrictionsCached(pkg: String): Boolean {
        browserRestrictionsSupportCache[pkg]?.let { return it }
        val supported = BrowserRestrictionsManager(applicationContext).supportsRestrictions(pkg)
        if (browserRestrictionsSupportCache.size > 200) browserRestrictionsSupportCache.clear()
        browserRestrictionsSupportCache[pkg] = supported
        return supported
    }

    private fun checkEmbeddedBrowser(pkg: String, forceImmediate: Boolean = false) {
        if (pkg == packageName || EmbeddedBrowserDetector.isExemptPackage(pkg)) return
        if (supportsBrowserRestrictionsCached(pkg)) return
        if (AppRepository.isManuallyUnsuspended(pkg)) return

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastEmbeddedBrowserBlockElapsedMs < EMBEDDED_BROWSER_BLOCK_DEBOUNCE_MS) return
        if (!forceImmediate && nowMs - lastEmbeddedBrowserScanElapsedMs < EMBEDDED_BROWSER_SCAN_INTERVAL_MS) return
        lastEmbeddedBrowserScanElapsedMs = nowMs

        val root = rootInActiveWindow ?: return
        val result = try {
            if (root.packageName?.toString() != pkg) null
            else EmbeddedBrowserDetector.detect(pkg, root)
        } finally {
            root.recycle()
        } ?: return

        lastEmbeddedBrowserBlockElapsedMs = nowMs
        Timber.d(
            "Embedded browser detected in $pkg (signal=${result.signal}, host=${result.detectedHost})"
        )
        suspendPackage(
            pkg,
            reason = SuspensionReason.UNSUPPORTED_BROWSER,
            details = result.detectedHost,
            notify = false
        )
        showEmbeddedBrowserBlockedActivity(result.detectedHost)
    }

    private fun showEmbeddedBrowserBlockedActivity(detectedHost: String?) {
        serviceScope.launch {
            withContext(Dispatchers.Main) {
                val intent = Intent(
                    this@DechainerAccessibilityService, EmbeddedBrowserBlockedActivity::class.java
                ).apply {
                    flags = FLAG_ACTIVITY_NEW_TASK
                    if (!detectedHost.isNullOrBlank()) {
                        putExtra(EmbeddedBrowserBlockedActivity.EXTRA_HOST, detectedHost)
                    }
                }
                startActivity(intent)
            }
        }
    }

    /**
     * Kicks off [NsfwContentDetector]'s one-time setup (mmap the model + build the interpreter,
     * including XNNPACK delegate compilation) as soon as the user opens a monitored app, instead
     * of paying that ~1s cost — and the frame drops that come with it — during the first real
     * scan. By the time the user scrolls to an actual image the detector is usually already warm.
     * A no-op if it's already been created.
     */
    private fun warmUpNsfwDetector() {
        if (nsfwDetector != null) return
        serviceScope.launch(nsfwDispatcher) {
            if (nsfwDetector == null) {
                nsfwDetector = NsfwContentDetector(applicationContext)
            }
        }
    }

    /**
     * Classifies the media of target apps currently on screen with [NsfwContentDetector], throttled to
     * at most once every [effectiveNsfwScanIntervalMs] and never overlapping a scan already in progress,
     * since feeds fire content-changed events continuously while scrolling. Events arriving while busy
     * or throttled schedule a trailing-edge scan so the settled screen is checked promptly once scrolling
     * stops. [planNsfwScan] decides what to crop; one screenshot is taken only when there's at least one
     * region.
     *
     * While a floating window or a video-like region of a target app is visible, the scan repeats every
     * [nsfwRescanMs] (if on), since videos change without accessibility events.
     */
    private fun effectiveNsfwScanIntervalMs(): Long =
        if (nsfwRescanMs in 1 until NSFW_SCAN_INTERVAL_MS.toInt()) nsfwRescanMs.toLong()
        else NSFW_SCAN_INTERVAL_MS

    private fun scheduleNsfwTrailingScanLocked(delayMs: Long) {
        if (nsfwTrailingScanJob?.isActive == true) return
        nsfwTrailingScanJob = serviceScope.launch {
            delay(delayMs)
            maybeScanForNsfwContent(bypassThrottle = true)
        }
    }

    private fun maybeScanForNsfwContent(bypassThrottle: Boolean = false) {
        if (!nsfwEnabled || !bound) return
        val now = SystemClock.elapsedRealtime()
        synchronized(nsfwStateLock) {
            val intervalMs = effectiveNsfwScanIntervalMs()
            if (nsfwScanInFlight) {
                nsfwTrailingScanPending = true
                return
            }
            if (!bypassThrottle && now - lastNsfwScanElapsedMs < intervalMs) {
                val remainingMs = (intervalMs - (now - lastNsfwScanElapsedMs)).coerceAtLeast(1L)
                scheduleNsfwTrailingScanLocked(remainingMs)
                return
            }
            nsfwTrailingScanPending = false
            nsfwTrailingScanJob?.cancel()
            nsfwTrailingScanJob = null
            nsfwRescanJob?.cancel()
            nsfwRescanJob = null

            lastNsfwScanElapsedMs = now
            nsfwScanInFlight = true
        }

        // The tree walks make many cross-process AccessibilityNodeInfo calls, too slow for the main
        // thread, so the whole scan runs in the background.
        serviceScope.launch {
            val plan = try {
                planNsfwScan()
            } catch (e: Exception) {
                Timber.e(e, "NSFW scan planning failed")
                finishNsfwScan(false)
                return@launch
            }
            if (plan.crops.isEmpty()) {
                finishNsfwScan(plan.rescan)
                return@launch
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && secureScreenOverlay.isShowing) {
                scanWindowsWithTakeScreenshotOfWindow(plan.crops, plan.rescan)
                return@launch
            }

            try {
                // Deliver the screenshot callback directly to nsfwExecutor so a busy main thread
                // (e.g. burst of Reddit accessibility events) never stalls screenshot delivery.
                takeScreenshot(Display.DEFAULT_DISPLAY, nsfwExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hardwareBitmap = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        result.hardwareBuffer.close()
                        if (hardwareBitmap == null) {
                            Timber.w("NSFW scan: failed to wrap screenshot hardware buffer")
                            finishNsfwScan(plan.rescan)
                            return
                        }
                        serviceScope.launch(nsfwDispatcher) {
                            try {
                                classifyAndAct(hardwareBitmap, plan.crops)
                            } catch (e: Exception) {
                                Timber.e(e, "NSFW scan failed")
                            } finally {
                                finishNsfwScan(plan.rescan)
                            }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Timber.w("NSFW scan: takeScreenshot failed, errorCode=$errorCode")
                        finishNsfwScan(plan.rescan)
                    }
                })
            } catch (e: Exception) {
                Timber.e(e, "NSFW scan: takeScreenshot threw")
                finishNsfwScan(plan.rescan)
            }
        }
    }

    /** Classifies [regions] of one screenshot and acts on the first hit. Runs on [nsfwDispatcher]. */
    private suspend fun classifyAndAct(hardwareBitmap: Bitmap, regions: List<NsfwScanWindows.Crop>) {
        val bitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
        hardwareBitmap.recycle()
        val hit = try {
            firstHit(bitmap, regions)
        } finally {
            bitmap.recycle()
        }
        val nowMs = SystemClock.elapsedRealtime()
        if (hit != null) {
            onNsfwHit(hit.first, hit.second, nowMs)
        } else if (nowMs - pendingNsfwViolationTimestamp > NSFW_PENDING_RESET_MS) {
            pendingNsfwViolationPkg = null
        }
    }

    /** The first region where a selected category is over its threshold: its package and what triggered it. */
    private fun firstHit(bitmap: Bitmap, regions: List<NsfwScanWindows.Crop>): Pair<String, VisualBlockingTrigger>? {
        val detector = nsfwDetector ?: NsfwContentDetector(applicationContext).also { nsfwDetector = it }
        for (region in regions) {
            val crop = cropToBitmap(bitmap, region.rect) ?: continue
            val startMs = SystemClock.elapsedRealtime()
            val scores = detector.predict(crop)
            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            // A region covering the whole screenshot comes back as the screenshot itself; keep it for the rest.
            if (crop !== bitmap) crop.recycle()

            val categories = nsfwCategories
            val global = nsfwThreshold
            val overrides = nsfwCategoryThresholds
            val scoreByCategory = NsfwContentDetector.LABELS.zip(scores.toList()).toMap()
            if (BuildConfig.DEBUG) {
                val scoresText = scoreByCategory.entries
                    .joinToString { (label, score) -> "$label=${"%.3f".format(score)}" }
                val selectedText = categories.joinToString { category ->
                    val limit = VisualBlockingSettings.effectiveThreshold(category, global, overrides)
                    "$category ${"%.3f".format(scoreByCategory[category] ?: 0f)}/${"%.2f".format(limit)}"
                }
                Timber.d(
                    "NSFW scan ${region.pkg} region=${region.rect} (${elapsedMs}ms): $scoresText, " +
                        "selected(score/threshold): $selectedText"
                )
            }
            val hit = VisualBlockingSettings.highestOverThreshold(scoreByCategory, categories, global, overrides)
            if (hit != null) {
                val threshold = VisualBlockingSettings.effectiveThreshold(hit.first, global, overrides)
                return region.pkg to VisualBlockingTrigger(hit.first, hit.second, threshold)
            }
        }
        return null
    }

    /** A first hit on [pkg] waits for a second within [NSFW_CONFIRM_WINDOW_MS]; a second one blocks. */
    private suspend fun onNsfwHit(pkg: String, trigger: VisualBlockingTrigger, nowMs: Long) {
        val confirmed = NsfwScanWindows.isConfirmed(
            pendingNsfwViolationPkg, pendingNsfwViolationTimestamp, pkg, nowMs, NSFW_CONFIRM_WINDOW_MS
        )
        if (confirmed) {
            pendingNsfwViolationPkg = null
            pendingNsfwViolationTimestamp = 0L
            Timber.d("NSFW scan: confirmed violation on $pkg ($trigger), blocking")
            // The hit app may have closed since the screenshot.
            val stillShown = hasVisibleWindow(pkg)
            withContext(Dispatchers.Main) {
                if (pkg in nsfwTargetPackages && stillShown) executeNsfwBlocking(pkg, trigger)
            }
        } else {
            pendingNsfwViolationPkg = pkg
            pendingNsfwViolationTimestamp = nowMs
            Timber.d("NSFW scan: suspected violation on $pkg ($trigger), awaiting frame confirmation")
            serviceScope.launch {
                delay(NSFW_CONFIRM_RESCAN_DELAY_MS)
                if (!hasVisibleWindow(pkg)) return@launch
                maybeScanForNsfwContent(bypassThrottle = true)
            }
        }
    }

    // Whether this instance is still bound. Per instance, unlike the companion's isRunning, which a newer
    // instance also sets.
    @Volatile
    private var bound = false

    private val nsfwUnlockScanRunnable = Runnable { if (nsfwEnabled) maybeScanForNsfwContent(bypassThrottle = true) }

    /** Ends a scan and schedules either a pending trailing scan or the next periodic rescan. */
    private fun finishNsfwScan(rescan: Boolean) {
        val now = SystemClock.elapsedRealtime()
        synchronized(nsfwStateLock) {
            nsfwScanInFlight = false
            val interactive = getSystemService(PowerManager::class.java)?.isInteractive == true
            val active = bound && nsfwEnabled && interactive
            if (active && nsfwTrailingScanPending) {
                nsfwTrailingScanPending = false
                val remainingMs = (effectiveNsfwScanIntervalMs() - (now - lastNsfwScanElapsedMs)).coerceAtLeast(50L)
                scheduleNsfwTrailingScanLocked(remainingMs)
            } else if (active && rescan && nsfwRescanMs > 0) {
                val delayMs = nsfwRescanMs.toLong()
                nsfwRescanJob?.cancel()
                nsfwRescanJob = serviceScope.launch {
                    delay(delayMs)
                    maybeScanForNsfwContent(bypassThrottle = true)
                }
            }
        }
    }

    private fun stopNsfwRescan() {
        synchronized(nsfwStateLock) {
            nsfwRescanJob?.cancel()
            nsfwRescanJob = null
            nsfwTrailingScanJob?.cancel()
            nsfwTrailingScanJob = null
            nsfwTrailingScanPending = false
        }
        handler.removeCallbacks(nsfwUnlockScanRunnable)
    }

    /**
     * Plain copies of the windows on the default display, each with the window it came from; null if they
     * can't be read. Reading a window's package is one binder call: call off the main thread.
     */
    private fun snapshotWindows(): List<Pair<NsfwScanWindows.ScanWindow, AccessibilityWindowInfo>>? = runCatching {
        windows.map { window ->
            val root = window.root
            val pkg = root?.packageName?.toString()
            root?.recycle()
            val bounds = Rect().also { window.getBoundsInScreen(it) }
            NsfwScanWindows.ScanWindow(
                window.id, window.type, pkg, bounds, window.layer, window.isInPictureInPictureMode, window.isFocused
            ) to window
        }
    }.getOrNull()

    /** Whether [pkg] still has a window on screen. Fails closed: true if the windows can't be read. */
    private fun hasVisibleWindow(pkg: String): Boolean =
        snapshotWindows()?.any { it.first.pkg == pkg } ?: true

    /** What to classify now: see [NsfwScanWindows.plan]. */
    private fun planNsfwScan(): NsfwScanWindows.Plan {
        val snapshot = snapshotWindows().orEmpty()
        val minSidePx = (NSFW_MIN_MEDIA_SIZE_DP * resources.displayMetrics.density).toInt()
        val targets = NsfwScanWindows.select(
            snapshot.map { it.first }, nsfwTargetPackages, packageName, enabledInputMethodPackages(), minSidePx
        )
        val inFront = currentPackage?.takeIf { it in nsfwTargetPackages }
        return NsfwScanWindows.plan(
            targets = targets,
            front = NsfwScanWindows.front(targets, inFront),
            regionsOf = { window ->
                snapshot.firstOrNull { it.first.id == window.id }?.second
                    ?.let { runCatching { it.root }.getOrNull() }
                    ?.let(::findNsfwMediaRegions)
            },
            fallbackPkg = inFront,
            fallback = {
                rootInActiveWindow?.let { root ->
                    if (root.packageName?.toString() == inFront) {
                        findNsfwMediaRegions(root)
                    } else {
                        root.recycle()
                        null
                    }
                }
            },
            minSidePx = minSidePx
        )
    }

    /**
     * Walks a window's accessibility tree ([root]) looking for views that are likely
     * rendering an image/gif/video, so the classifier only ever looks at the actual media
     * instead of the whole screen — the model expects its subject to fill the frame, and a
     * full-screen screenshot dilutes it with surrounding UI (text, buttons, other posts) once
     * downscaled to the model's 320×320 input.
     *
     * [NsfwScanWindows.Regions.videoLike] is true when a region's class names a video player
     * ([NSFW_VIDEO_CLASS_KEYWORDS]) or a region covers a large part of the window
     * ([NsfwScanWindows.isLargeRegion]), since many apps draw video in views with generic names.
     *
     * Tries the same signals for every app, roughly from most to least specific: class name
     * ([NSFW_MEDIA_CLASS_KEYWORDS]), accessibility text/description vocabulary ([NSFW_MEDIA_KEYWORDS]),
     * Reddit's post-card pattern ([NSFW_MEDIA_DESCRIPTION_PATTERNS]) — then, only if none of those
     * found anything on this screen, the geometric fallback (leaf node, no text at all, plausible
     * photo/video size and aspect ratio). None of these are Compose-aware, so an app like Reddit
     * that renders everything as plain `android.view.View` only gets caught via the text-based or
     * geometric signals, never the class-based one.
     *
     * Small nodes (avatars, vote icons) are filtered out via [NSFW_MIN_MEDIA_SIZE_DP].
     */
    private fun findNsfwMediaRegions(root: AccessibilityNodeInfo): NsfwScanWindows.Regions {
        val minSizePx = (NSFW_MIN_MEDIA_SIZE_DP * resources.displayMetrics.density).toInt()
        val diagMinSizePx = (NSFW_DIAG_MIN_SIZE_DP * resources.displayMetrics.density).toInt()
        val regions = mutableListOf<Rect>()
        val fallbackCandidates = mutableListOf<Rect>()
        // Debug-only breadcrumb: every sufficiently large node, matched or not, so the
        // heuristics above can be tuned against what the target app actually exposes.
        val diagnostics = mutableListOf<String>()
        var videoLike = false

        fun traverse(node: AccessibilityNodeInfo?) {
            node ?: return
            val className = node.className?.toString().orEmpty()
            val description = node.contentDescription?.toString().orEmpty()
            val text = node.text?.toString().orEmpty()
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val bigEnough = rect.width() >= minSizePx && rect.height() >= minSizePx

            val matchesClass = NSFW_MEDIA_CLASS_KEYWORDS.any { className.contains(it, ignoreCase = true) }
            val matchesDescription = description.isNotEmpty() && (
                NSFW_MEDIA_KEYWORDS.any { description.contains(it, ignoreCase = true) } ||
                    NSFW_MEDIA_DESCRIPTION_PATTERNS.any { it.containsMatchIn(description) }
                )
            val matchesText = NSFW_MEDIA_KEYWORDS.any { text.startsWith(it, ignoreCase = true) }

            val hasLongText = text.length > 50 || (!matchesClass && description.length > 100)

            if (!hasLongText && (matchesClass || matchesDescription || matchesText) && bigEnough && regions.none { it == rect }) {
                regions.add(rect)
                if (NSFW_VIDEO_CLASS_KEYWORDS.any { className.contains(it, ignoreCase = true) }) videoLike = true
            } else if (node.childCount == 0 && description.isEmpty() && text.isEmpty() && bigEnough) {
                val aspect = rect.width().toFloat() / rect.height().toFloat()
                if (aspect in NSFW_FALLBACK_MIN_ASPECT..NSFW_FALLBACK_MAX_ASPECT && fallbackCandidates.none { it == rect }) {
                    fallbackCandidates.add(rect)
                }
            }

            if (diagnostics.size < NSFW_DIAG_MAX_NODES &&
                rect.width() >= diagMinSizePx && rect.height() >= diagMinSizePx
            ) {
                diagnostics.add("class=$className bounds=$rect desc=\"${description.take(50)}\" text=\"${text.take(30)}\"")
            }

            for (i in 0 until node.childCount) traverse(node.getChild(i))
        }
        val windowBounds = Rect().also { root.getBoundsInScreen(it) }
        traverse(root)
        root.recycle()

        if (regions.size > 1) {
            // Classify tighter, more specific media crops before larger container bounds.
            regions.sortBy { it.width().toLong() * it.height() }
        }
        if (regions.isEmpty() && fallbackCandidates.isNotEmpty()) {
            val capped = fallbackCandidates
                .sortedByDescending { it.width().toLong() * it.height() }
                .take(NSFW_FALLBACK_MAX_CANDIDATES)
            Timber.d(
                "NSFW scan: no labeled media found, using ${capped.size}/${fallbackCandidates.size} " +
                    "geometric fallback candidate(s): $capped"
            )
            regions.addAll(capped)
        }

        if (regions.isEmpty()) {
            Timber.d(
                "NSFW scan: no media regions found. Large nodes on screen (>=${NSFW_DIAG_MIN_SIZE_DP}dp):\n" +
                    diagnostics.joinToString("\n")
            )
        } else {
            Timber.d("NSFW scan: found ${regions.size} candidate region(s): $regions")
        }
        if (regions.any { NsfwScanWindows.isLargeRegion(it, windowBounds) }) videoLike = true
        return NsfwScanWindows.Regions(regions, videoLike)
    }

    private fun cropToBitmap(source: Bitmap, rect: Rect): Bitmap? {
        val left = rect.left.coerceIn(0, source.width)
        val top = rect.top.coerceIn(0, source.height)
        val right = rect.right.coerceIn(left, source.width)
        val bottom = rect.bottom.coerceIn(top, source.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return null

        return try {
            Bitmap.createBitmap(source, left, top, width, height)
        } catch (e: Exception) {
            Timber.w(e, "NSFW scan: failed to crop region $rect")
            null
        }
    }

    /**
     * Reaction to the classifier flagging the screen of [pkg].
     *
     * Default behaviour — and what still happens for every block that doesn't complete a window —
     * is to suspend and immediately un-suspend the package: suspending is what force-closes the
     * app, un-suspending right after leaves the user free to reopen it.
     *
     * With the "suspend app" option on, repeated blocks escalate: once [pkg] has been blocked
     * [nsfwSuspendBlockCount] times within [nsfwSuspendWindowMinutes], the suspension is left in
     * place for [nsfwSuspendDurationMinutes] instead of being lifted straight away.
     */
    private fun executeNsfwBlocking(pkg: String, trigger: VisualBlockingTrigger) {
        // Suspending a package doesn't tear its window down instantly, and the blocked-content
        // screen belongs to us (so it never updates currentPackage) — the app therefore keeps
        // emitting content-changed events for a while after a suspension starts, and each one
        // would otherwise be counted as a fresh block *and* run the un-suspend of the default
        // path below, cutting the suspension short. Ignore everything while Android still has it
        // suspended; a suspension lifted early drops its record and blocking resumes.
        if (isServingNsfwSuspension(pkg)) {
            Timber.d("NSFW scan: $pkg is already suspended, block ignored")
            return
        }

        StatsRepository.recordBlockEvent(applicationContext, BlockEventType.VISUAL, pkg)
        if (QuarantineManager.onBlockTriggered(applicationContext, pkg)) {
            scheduleNextQuarantineExpiration()
        }
        if (nsfwShowTriggers) {
            VisualBlockingTriggerLog.record(
                applicationContext,
                VisualBlockingTriggerLog.Entry(System.currentTimeMillis(), pkg, trigger)
            )
        }
        val shownTrigger = trigger.takeIf { nsfwShowTriggers }

        if (nsfwSuspendEnabled) {
            val shouldSuspend = nsfwSuspensionTracker.registerBlock(
                pkg, nsfwSuspendBlockCount, nsfwSuspendWindowMinutes
            )
            if (shouldSuspend) {
                val until = nsfwSuspensionTracker.startSuspension(pkg, nsfwSuspendDurationMinutes)
                suspendPackage(pkg, reason = SuspensionReason.VISUAL_BLOCKING)
                scheduleNsfwSuspensionRelease(pkg, until)
                Timber.d("NSFW scan: $pkg suspended for $nsfwSuspendDurationMinutes min (until $until)")
                showNsfwBlockedActivity(nsfwSuspendDurationMinutes, shownTrigger)
                return
            }
        }

        pulseSuspension(pkg)
        showNsfwBlockedActivity(trigger = shownTrigger)
    }

    /**
     * Queues the automatic release of [pkg]'s suspension for the wall-clock instant [until].
     *
     * The timer only lives as long as this service instance; [restoreNsfwSuspensions] is what
     * covers the case where the service is recreated before it fires.
     */
    private fun scheduleNsfwSuspensionRelease(pkg: String, until: Long) {
        nsfwSuspensionReleases.remove(pkg)?.let { handler.removeCallbacks(it) }

        val release = Runnable {
            nsfwSuspensionReleases.remove(pkg)
            nsfwSuspensionTracker.endSuspension(pkg)
            if (!isHeldByOtherBlock(pkg) && !isServingBlockedWordsSuspension(pkg)) {
                suspendPackage(pkg, suspend = false)
            }
            Timber.d("NSFW scan: suspension of $pkg lifted")
        }
        nsfwSuspensionReleases[pkg] = release
        handler.postDelayed(release, (until - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    /**
     * Whether [pkg] is serving a visual-blocking suspension. A record past its deadline, or one
     * Android no longer applies, is ended along with its pending release, so blocking resumes.
     * When Android's state can't be read the suspension is kept, so its timer still lifts it.
     */
    private fun isServingNsfwSuspension(pkg: String): Boolean {
        if (nsfwSuspensionTracker.isStillSuspended(pkg) { DeviceAdmin.isPackageSuspended(pkg, ifUnreadable = true) }) {
            return true
        }
        nsfwSuspensionReleases.remove(pkg)?.let { handler.removeCallbacks(it) }
        return false
    }

    /**
     * Re-applies (or lifts) the suspensions recorded by [VisualBlockingSuspensionTracker] after
     * the service is recreated — without this, a suspension whose release timer died with the
     * previous process would never be lifted.
     */
    private fun restoreNsfwSuspensions() {
        val restore = nsfwSuspensionTracker.restore()
        restore.expired.forEach { pkg ->
            if (!isHeldByOtherBlock(pkg) && !blockedWordsSuspensionTracker.isSuspended(pkg)) {
                suspendPackage(pkg, suspend = false)
            }
        }
        restore.reapply.forEach { (pkg, until) ->
            suspendPackage(pkg, reason = SuspensionReason.VISUAL_BLOCKING)
            scheduleNsfwSuspensionRelease(pkg, until)
        }
    }

    private fun scheduleBlockedWordsSuspensionRelease(pkg: String, until: Long) {
        blockedWordsSuspensionReleases.remove(pkg)?.let { handler.removeCallbacks(it) }

        val release = Runnable {
            blockedWordsSuspensionReleases.remove(pkg)
            blockedWordsSuspensionTracker.endSuspension(pkg)
            if (!isHeldByOtherBlock(pkg) && !isServingNsfwSuspension(pkg)) {
                suspendPackage(pkg, suspend = false)
            }
            Timber.d("Active word block: suspension of $pkg lifted")
        }
        blockedWordsSuspensionReleases[pkg] = release
        handler.postDelayed(release, (until - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private fun isServingBlockedWordsSuspension(pkg: String): Boolean {
        if (blockedWordsSuspensionTracker.isStillSuspended(pkg) { DeviceAdmin.isPackageSuspended(pkg, ifUnreadable = true) }) {
            return true
        }
        blockedWordsSuspensionReleases.remove(pkg)?.let { handler.removeCallbacks(it) }
        return false
    }

    private fun restoreBlockedWordsSuspensions() {
        val restore = blockedWordsSuspensionTracker.restore()
        restore.expired.forEach { pkg ->
            if (!isHeldByOtherBlock(pkg) && !nsfwSuspensionTracker.isSuspended(pkg)) {
                suspendPackage(pkg, suspend = false)
            }
        }
        restore.reapply.forEach { (pkg, until) ->
            suspendPackage(pkg, reason = SuspensionReason.BLOCKED_WORDS)
            scheduleBlockedWordsSuspensionRelease(pkg, until)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun scanWindowsWithTakeScreenshotOfWindow(
        crops: List<NsfwScanWindows.Crop>,
        rescan: Boolean
    ) {
        try {
            val byWindow = linkedMapOf<Int, MutableList<NsfwScanWindows.Crop>>()
            for (crop in crops) {
                val wid = crop.windowId ?: continue
                byWindow.getOrPut(wid) { mutableListOf() }.add(crop)
            }
            if (byWindow.isEmpty()) return

            var hit: Pair<String, VisualBlockingTrigger>? = null
            for ((windowId, windowCrops) in byWindow) {
                val bitmap = captureWindowBitmap(windowId) ?: continue
                val localCrops = windowCrops.map { it.copy(rect = it.toWindowLocalRect()) }
                hit = withContext(nsfwDispatcher) {
                    try {
                        firstHit(bitmap, localCrops)
                    } finally {
                        bitmap.recycle()
                    }
                }
                if (hit != null) break
            }

            val nowMs = SystemClock.elapsedRealtime()
            if (hit != null) {
                onNsfwHit(hit.first, hit.second, nowMs)
            } else if (nowMs - pendingNsfwViolationTimestamp > NSFW_PENDING_RESET_MS) {
                pendingNsfwViolationPkg = null
            }
        } catch (e: Exception) {
            Timber.e(e, "NSFW window scan failed")
        } finally {
            finishNsfwScan(rescan)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun captureWindowBitmap(windowId: Int): Bitmap? =
        suspendCancellableCoroutine { cont ->
            try {
                takeScreenshotOfWindow(windowId, nsfwExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hardwareBitmap = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        result.hardwareBuffer.close()
                        if (hardwareBitmap == null) {
                            Timber.w("NSFW scan: failed to wrap window screenshot hardware buffer (windowId=$windowId)")
                            if (cont.isActive) cont.resume(null)
                            return
                        }
                        val copy = try {
                            hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (e: Exception) {
                            Timber.w(e, "NSFW scan: failed to copy window screenshot (windowId=$windowId)")
                            null
                        } finally {
                            hardwareBitmap.recycle()
                        }
                        if (cont.isActive) cont.resume(copy)
                    }

                    override fun onFailure(errorCode: Int) {
                        Timber.w("NSFW scan: takeScreenshotOfWindow failed (windowId=$windowId, errorCode=$errorCode)")
                        if (cont.isActive) cont.resume(null)
                    }
                })
            } catch (e: Exception) {
                Timber.e(e, "NSFW scan: takeScreenshotOfWindow threw (windowId=$windowId)")
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun syncVisualBlockingScreenshotRestriction() {
        val shouldShow = VisualBlockingSettings.isDisallowScreenshotsSupported() &&
            nsfwEnabled &&
            nsfwDisallowScreenshots &&
            currentPackage != null &&
            currentPackage in nsfwTargetPackages

        val apply = {
            if (shouldShow) {
                secureScreenOverlay.show()
            } else {
                secureScreenOverlay.hide()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            handler.post(apply)
        }
    }

    private fun restoreVisualBlockingScreenshotRestriction() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            secureScreenOverlay.hide()
        } else {
            handler.post { secureScreenOverlay.hide() }
        }
    }

    private fun showNsfwBlockedActivity(suspendedMinutes: Int = 0, trigger: VisualBlockingTrigger? = null) {
        startActivity(Intent(this, NsfwContentBlockedActivity::class.java).apply {
            flags = FLAG_ACTIVITY_NEW_TASK
            putExtra(NsfwContentBlockedActivity.EXTRA_SUSPENDED_MINUTES, suspendedMinutes)
            trigger?.putInto(this)
        })
    }

    /**
     * Brings the app suspensions in line with the current state of the impulse block: suspends the
     * configured list while a block is running with [SecurityManager.ImpulseAction.TIMER_AND_SUSPEND]
     * selected, and releases whatever was suspended once it isn't.
     *
     * Called both from the prefs listener (the panic button, and the block expiring) and from
     * [onServiceConnected], which is what re-applies a block that outlived this service.
     */
    private fun syncImpulseSuspension() {
        val ctx = applicationContext
        val remaining = SecurityManager.getImpulseBlockRemainingTime(ctx)
        val targets = SecurityManager.getImpulseSuspendedApps(ctx)
        val shouldSuspend = remaining > 0 &&
            SecurityManager.getImpulseAction(ctx) == SecurityManager.ImpulseAction.TIMER_AND_SUSPEND &&
            targets.isNotEmpty()

        if (!shouldSuspend) {
            releaseImpulseSuspension()
            return
        }

        // The configured list may have changed since the block started; let go of anything that
        // is no longer part of it before applying the current one.
        val alreadySuspended = SecurityManager.getActiveImpulseSuspension(ctx)
        val dropped = (alreadySuspended - targets).filterNot { FocusMode.isHolding(ctx, it) }
        if (dropped.isNotEmpty()) suspendPackages(dropped.toTypedArray(), false)

        suspendPackages(targets.toTypedArray(), true, reason = SuspensionReason.IMPULSE_LOCK)
        SecurityManager.setActiveImpulseSuspension(ctx, targets)

        impulseReleaseRunnable?.let { handler.removeCallbacks(it) }
        val release = Runnable {
            impulseReleaseRunnable = null
            releaseImpulseSuspension()
        }
        impulseReleaseRunnable = release
        handler.postDelayed(release, remaining)
        Timber.d("Impulse block: suspended ${targets.size} app(s) for ${remaining}ms")
    }

    private fun releaseImpulseSuspension() {
        impulseReleaseRunnable?.let { handler.removeCallbacks(it) }
        impulseReleaseRunnable = null

        val ctx = applicationContext
        val suspended = SecurityManager.getActiveImpulseSuspension(ctx)
        if (suspended.isEmpty()) return

        // A package can be serving a visual-blocking suspension, a blocked-words suspension,
        // or a focus period at the same time; releasing it here would cut that one short, so
        // those are left alone for their own timer to lift.
        val releasable = suspended.filterNot {
            nsfwSuspensionTracker.isSuspended(it) ||
                blockedWordsSuspensionTracker.isSuspended(it) ||
                FocusMode.isHolding(ctx, it) ||
                TrustedAppsPause.isHolding(ctx, it)
        }
        if (releasable.isNotEmpty()) suspendPackages(releasable.toTypedArray(), false)

        SecurityManager.clearActiveImpulseSuspension(ctx)
        Timber.d("Impulse block: released ${releasable.size} app(s)")
    }

    private fun isHeldByOtherBlock(pkg: String): Boolean {
        val ctx = applicationContext
        return pkg in SecurityManager.getActiveImpulseSuspension(ctx) ||
            FocusMode.isHolding(ctx, pkg) ||
            TrustedAppsPause.isHolding(ctx, pkg)
    }

    private fun syncColorFilters() {
        handler.removeCallbacks(colorFilterSyncRunnable)

        val modes = ColorFilterSettings.modesToApply(colorFilterPrefs, colorFilterForegroundPackage)
        colorFilterAppliedModes = modes
        if (modes.isNotEmpty()) {
            ColorFilterController.enforce(applicationContext, ColorFilterController.targetsFor(colorFilterPrefs, modes))
        } else {
            ColorFilterController.release(applicationContext)
        }

        val overlayNightLight = !ColorFilterController.platformNightLight && ColorFilterMode.NIGHT_LIGHT in modes
        if (overlayNightLight) {
            nightLightOverlay.show(
                ColorFilterSettings.nightLightTemperature(colorFilterPrefs),
                ColorFilterSettings.nightLightIntensity(colorFilterPrefs)
            )
        } else {
            nightLightOverlay.hide()
        }

        if (!ColorFilterSettings.isEnabled(colorFilterPrefs)) return
        val delay = ColorFilterSettings.millisUntilNextBoundary(ColorFilterSettings.scheduledWindows(colorFilterPrefs))
            ?: return
        handler.postDelayed(colorFilterSyncRunnable, delay)
    }

    // Kept apart from currentPackage, which skips Déchaîner's own screens and is cleared when an app gets blocked.
    private fun onColorFilterForegroundChanged(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        val className = event.className?.toString() ?: return
        // System UI, framework dialogs, keyboards and transient overlays are already filtered out.
        // Our own overlays (e.g. night light) aren't a screen the user switched to.
        if (pkg == packageName && !className.startsWith(packageName)) return
        // Swiping up to Recents shifts focus to the launcher; preserve the current filter state
        // so the display refresh doesn't dismiss the screenshot UI.
        if (homeScreenDetector.isRecents(event) { rootInActiveWindow }) {
            Timber.d("Preserving colour filter state during Recents from $pkg")
            return
        }
        setColorFilterForeground(pkg)
    }

    private fun setColorFilterForeground(pkg: String) {
        if (pkg == colorFilterForegroundPackage) return

        colorFilterForegroundPackage = pkg
        if (!ColorFilterSettings.dependsOnForegroundApp(colorFilterPrefs)) return
        val modes = ColorFilterSettings.modesToApply(colorFilterPrefs, pkg)
        if (modes != colorFilterAppliedModes) syncColorFilters()
    }

    private fun suspendPackages(
        packages: Array<String>,
        suspend: Boolean = true,
        reason: SuspensionReason? = null,
        details: String? = null,
        notify: Boolean = true
    ) = suspendPackages(applicationContext, packages, suspend, reason, details, notify)

    private fun suspendPackage(
        packageName: String,
        suspend: Boolean = true,
        reason: SuspensionReason? = null,
        details: String? = null,
        notify: Boolean = true
    ) = suspendPackages(
        arrayOf(packageName), suspend, reason, details, notify
    )

    /**
     * Briefly toggles suspension on [pkg] without logging so Android tears down any active
     * windows (including floating/split-screen windows) while keeping the app available on the launcher.
     */
    private fun pulseSuspension(pkg: String) {
        if (isHeldByOtherBlock(pkg) ||
            isServingNsfwSuspension(pkg) ||
            isServingBlockedWordsSuspension(pkg) ||
            AppRepository.isManuallySuspended(pkg)
        ) {
            return
        }
        suspendPackage(pkg)
        suspendPackage(pkg, suspend = false)
    }

    private fun persistControlledPackages() {
        val packages = getControlledPackages().toSet()
        securityPrefs.edit(commit = true) { putStringSet(KEY_CONTROLLED_PACKAGES, packages) }
        AccessibilityBootProtection.updateControlledPackages(applicationContext, packages)
        TrustedApps.pruneRestrictedPackages(applicationContext)
    }

    private fun getControlledPackages(): Array<String> {
        val restrictedGroupPackages = AppGroupRepository.getGroups()
            .filter { it.timeLimit.isSet || it.timeWindows.isNotEmpty() || it.sessionLimit.isSet }
            .flatMap { it.packageNames }
        val screenRulePackages = compiledScreenRules
            .mapNotNull { it.rule.packageName.takeIf { pkg -> pkg.isNotBlank() } }
        val visualBlockingPackages = if (nsfwEnabled) nsfwTargetPackages else emptySet()

        return targetPackages
            .union(visualBlockingPackages)
            .union(screenRulePackages)
            .union(limitPrefs.all.keys)
            .union(weeklyLimitPrefs.all.keys)
            .union(sessionLimitPrefs.all.keys)
            .union(weeklySessionLimitPrefs.all.keys)
            .union(reopenPrefs.all.keys)
            .union(timeWindowPrefs.all.keys)
            .union(weeklyTimeWindowPrefs.all.keys)
            .union(restrictedGroupPackages)
            .toTypedArray()
    }

    private fun checkForbiddenWord(text: String): String? {
        forbiddenPatterns.forEach { (word: String, regex: Regex) ->
            if (regex.containsMatchIn(text))
                return word
        }
        return null
    }

    private data class EditableFocusState(val hasFocus: Boolean, val text: String)

    private fun isImeWindowVisible(): Boolean {
        return try {
            windows?.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == true
        } catch (_: Exception) {
            false
        }
    }

    private fun findEditableFocus(pkg: String): EditableFocusState {
        try {
            windows?.forEach { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = window.root ?: return@forEach
                    try {
                        if (root.packageName?.toString() == pkg) {
                            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            if (focused != null) {
                                try {
                                    if (focused.isEditable) {
                                        return EditableFocusState(true, focused.text?.toString().orEmpty())
                                    }
                                } finally {
                                    focused.recycle()
                                }
                            }
                        }
                    } finally {
                        root.recycle()
                    }
                }
            }
        } catch (_: Exception) {
        }

        val root = rootInActiveWindow ?: return EditableFocusState(false, "")
        return try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                try {
                    val isEditable = focused.isEditable
                    EditableFocusState(isEditable, if (isEditable) focused.text?.toString().orEmpty() else "")
                } finally {
                    focused.recycle()
                }
            } else {
                EditableFocusState(false, "")
            }
        } finally {
            root.recycle()
        }
    }

    private fun extractTextFromTextChangedEvent(event: AccessibilityEvent): String {
        val eventText = event.text
            .mapNotNull { it?.toString() }
            .joinToString(" ")
        if (eventText.isNotBlank()) return eventText

        val source = event.source ?: return ""
        return try {
            source.text?.toString().orEmpty()
        } finally {
            source.recycle()
        }
    }

    private data class ClickedNodeInfo(val isEditableTarget: Boolean, val text: String)

    private fun extractClickedNodeInfo(event: AccessibilityEvent): ClickedNodeInfo {
        val source = event.source
        if (source != null && source.isEditable) {
            source.recycle()
            return ClickedNodeInfo(isEditableTarget = true, text = "")
        }

        val sb = StringBuilder()
        event.text.forEach { item ->
            val str = item?.toString()
            if (!str.isNullOrBlank()) sb.append(str).append(' ')
        }
        event.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
            sb.append(it).append(' ')
        }

        if (source != null) {
            var visited = 0
            fun traverse(node: AccessibilityNodeInfo, depth: Int) {
                if (visited >= MAX_CLICK_TEXT_NODES || depth > MAX_CLICK_TEXT_DEPTH) return
                visited++
                if (node.isEditable) return

                node.text?.toString()?.takeIf { it.isNotBlank() }?.let {
                    sb.append(it).append(' ')
                }
                node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                    sb.append(it).append(' ')
                }

                for (i in 0 until node.childCount) {
                    if (visited >= MAX_CLICK_TEXT_NODES) break
                    val child = node.getChild(i) ?: continue
                    try {
                        traverse(child, depth + 1)
                    } finally {
                        child.recycle()
                    }
                }
            }
            try {
                traverse(source, 0)
            } finally {
                source.recycle()
            }
        }

        return ClickedNodeInfo(isEditableTarget = false, text = sb.toString().trim())
    }

    private fun extractSubmittedQueryText(pkg: String): String {
        val sb = StringBuilder()

        fun scanRoot(root: AccessibilityNodeInfo) {
            val windowBounds = Rect()
            root.getBoundsInScreen(windowBounds)
            val topBarLimit = if (windowBounds.height() > 0) {
                windowBounds.top + (windowBounds.height() * TOP_SEARCH_BAR_HEIGHT_RATIO).toInt()
            } else {
                Int.MAX_VALUE
            }

            val nodeBounds = Rect()
            var visited = 0
            fun traverse(node: AccessibilityNodeInfo) {
                if (visited >= MAX_QUERY_SCAN_NODES) return
                visited++

                node.getBoundsInScreen(nodeBounds)
                val inTopBar = windowBounds.height() > 0 &&
                    nodeBounds.bottom > windowBounds.top &&
                    nodeBounds.bottom <= topBarLimit

                if (node.isEditable || inTopBar) {
                    node.text?.toString()?.takeIf { it.isNotBlank() }?.let {
                        sb.append(it).append(' ')
                    }
                    node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                        sb.append(it).append(' ')
                    }
                }

                for (i in 0 until node.childCount) {
                    if (visited >= MAX_QUERY_SCAN_NODES) break
                    val child = node.getChild(i) ?: continue
                    try {
                        traverse(child)
                    } finally {
                        child.recycle()
                    }
                }
            }

            traverse(root)
        }

        try {
            windows?.forEach { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = window.root ?: return@forEach
                    try {
                        if (root.packageName?.toString() == pkg) {
                            scanRoot(root)
                        }
                    } finally {
                        root.recycle()
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (sb.isEmpty()) {
            val root = rootInActiveWindow
            if (root != null) {
                try {
                    if (root.packageName?.toString() == pkg) {
                        scanRoot(root)
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        return sb.toString().trim()
    }

    private fun handleActiveBlockingEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
            ?.takeUnless { it == SYSTEM_UI_PACKAGE || it in enabledInputMethodPackages() }
            ?: currentPackage
            ?: return
        if (pkg !in targetPackages) return

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val clickedInfo = extractClickedNodeInfo(event)
            val decision = activeWordBlockTracker.onViewClicked(
                packageName = pkg,
                clickedText = clickedInfo.text,
                isEditableTarget = clickedInfo.isEditableTarget,
                nowMs = SystemClock.elapsedRealtime(),
                findForbiddenWord = ::checkForbiddenWord
            )
            if (decision != null) {
                executeActiveWordBlocking(decision.packageName, decision.forbiddenWord)
            }
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && !activeWordBlockTracker.isTracking) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastIdleActiveWordCheckElapsedMs < ACTIVE_WORD_IDLE_CONTENT_INTERVAL_MS) return
            lastIdleActiveWordCheckElapsedMs = nowMs
        }

        val focusState = findEditableFocus(pkg)
        val imeVisible = isImeWindowVisible()

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            val typedText = extractTextFromTextChangedEvent(event)
                .ifBlank { if (focusState.hasFocus) focusState.text else "" }
            activeWordBlockTracker.onTextChanged(
                packageName = pkg,
                text = typedText,
                removedCount = event.removedCount,
                addedCount = event.addedCount,
                hasEditableFocus = focusState.hasFocus,
                isImeVisible = imeVisible
            )
            return
        }

        val decision = activeWordBlockTracker.onFocusOrContentUpdate(
            packageName = pkg,
            hasEditableFocus = focusState.hasFocus,
            focusedText = focusState.text,
            isImeVisible = imeVisible,
            nowMs = SystemClock.elapsedRealtime(),
            findForbiddenWord = ::checkForbiddenWord,
            readSubmittedQuery = { extractSubmittedQueryText(pkg) }
        )
        if (decision != null) {
            executeActiveWordBlocking(decision.packageName, decision.forbiddenWord)
        }
    }

    private fun handleActiveBlockingWindowStateChanged(newPackage: String) {
        if (!activeWordBlockTracker.isTracking) return

        val focusState = if (newPackage in targetPackages) {
            findEditableFocus(newPackage)
        } else {
            EditableFocusState(false, "")
        }
        val decision = activeWordBlockTracker.onWindowStateChanged(
            newPackage = newPackage,
            hasEditableFocus = focusState.hasFocus,
            isImeVisible = isImeWindowVisible(),
            nowMs = SystemClock.elapsedRealtime(),
            findForbiddenWord = ::checkForbiddenWord,
            readSubmittedQuery = { extractSubmittedQueryText(newPackage) }
        )
        if (decision != null) {
            executeActiveWordBlocking(decision.packageName, decision.forbiddenWord)
        }
    }

    private fun executeActiveWordBlocking(pkg: String, forbiddenWord: String) {
        if (isServingBlockedWordsSuspension(pkg)) {
            Timber.d("Active word block: $pkg is already suspended, block ignored")
            return
        }

        val dpm = applicationContext.getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(packageName)) {
            if (blockedWordsSuspendEnabled) {
                val shouldSuspend = blockedWordsSuspensionTracker.registerBlock(
                    pkg, blockedWordsSuspendBlockCount, blockedWordsSuspendWindowMinutes
                )
                if (shouldSuspend) {
                    val until = blockedWordsSuspensionTracker.startSuspension(pkg, blockedWordsSuspendDurationMinutes)
                    suspendPackage(pkg, reason = SuspensionReason.BLOCKED_WORDS)
                    scheduleBlockedWordsSuspensionRelease(pkg, until)
                    Timber.d("Active word block: $pkg suspended for $blockedWordsSuspendDurationMinutes min (until $until)")
                    showBlockedActivity(forbiddenWord, pkg, suspendedMinutes = blockedWordsSuspendDurationMinutes)
                    return
                }
            }
            pulseSuspension(pkg)
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
        showBlockedActivity(forbiddenWord, pkg)
    }

    /**
     * The app's own settings plus its group's, when it belongs to one. A group does not replace
     * the app's individual limit/windows — it adds another cap alongside them, and whichever of
     * the two is more restrictive is the one that actually applies (see [startTracking]).
     * Limits that vary by weekday are resolved to today's value here.
     */
    private data class TrackingConfig(
        val group: AppGroup?,
        val appLimitMinutes: Int,
        val groupLimitMinutes: Int,
        val windows: List<TimeWindow>,
        val trackBackgroundMedia: Boolean,
        val appSessionLimit: SessionLimitConfig,
        val groupSessionLimit: SessionLimitConfig
    )

    private fun trackingConfigFor(pkg: String): TrackingConfig {
        val group = AppGroupRepository.getGroupForPackage(pkg)
        val appWindows = AppTimeWindows.read(timeWindowPrefs, weeklyTimeWindowPrefs, pkg).todayWindows()
        val appLimitMinutes = AppTimeLimits.read(limitPrefs, weeklyLimitPrefs, pkg).todayMinutes()
        val appBgMedia = AppBackgroundMediaSettings.isEnabled(backgroundMediaPrefs, pkg)
        val appSessionLimit = AppSessionLimits.read(sessionLimitPrefs, weeklySessionLimitPrefs, pkg).today()
        return if (group != null) {
            TrackingConfig(
                group = group,
                appLimitMinutes = appLimitMinutes,
                groupLimitMinutes = group.timeLimit.todayMinutes(),
                windows = TimeWindow.intersect(group.timeWindows.todayWindows(), appWindows),
                trackBackgroundMedia = appBgMedia || group.trackBackgroundMedia,
                appSessionLimit = appSessionLimit,
                groupSessionLimit = group.sessionLimit.today()
            )
        } else {
            TrackingConfig(null, appLimitMinutes, 0, appWindows, appBgMedia, appSessionLimit, SessionLimitConfig.NONE)
        }
    }

    private fun startTracking(pkg: String) {
        handler.removeCallbacks(warnTickRunnable)

        val config = trackingConfigFor(pkg)
        val nowWallMs = System.currentTimeMillis()

        if (config.windows.isNotEmpty()) {
            val nowMinute = currentMinuteOfDay()
            val activeWindow = config.windows.firstOrNull { it.contains(nowMinute) }
            if (activeWindow == null) {
                executeBlocking(outsideWindow = true)
                return
            }
            handler.postDelayed(
                windowEndRunnable,
                TimeUnit.MINUTES.toMillis(activeWindow.minutesUntilEnd(nowMinute).toLong())
            )
        }

        // Check session cooldowns first (both app and group).
        val appSessionKey = SessionLimitTracker.appKey(pkg)
        val groupSessionKey = config.group?.let { SessionLimitTracker.groupKey(it.id) }
        val appCooldownMs = sessionTracker.prepareForEnter(appSessionKey, config.appSessionLimit, nowWallMs)
        val groupCooldownMs = if (groupSessionKey != null) {
            sessionTracker.prepareForEnter(groupSessionKey, config.groupSessionLimit, nowWallMs)
        } else 0L

        if (appCooldownMs > 0L || groupCooldownMs > 0L) {
            val blockByGroup = groupCooldownMs >= appCooldownMs && config.group != null && config.groupSessionLimit.isSet
            val until = if (blockByGroup) nowWallMs + groupCooldownMs else nowWallMs + appCooldownMs
            val sessionMinutes = if (blockByGroup) config.groupSessionLimit.maxMinutes else config.appSessionLimit.maxMinutes
            executeBlocking(
                sessionCooldown = true,
                sessionMinutes = sessionMinutes,
                sessionCooldownUntilMs = until,
                sessionByGroup = blockByGroup
            )
            return
        }

        val remainingSecondsReopening = getRemainingSecondsToReopen(pkg)
        if (config.appLimitMinutes <= 0 && config.groupLimitMinutes <= 0 &&
            !config.appSessionLimit.isSet && !config.groupSessionLimit.isSet &&
            remainingSecondsReopening <= 0
        ) return

        var appRemaining: Long? = null
        var groupRemaining: Long? = null
        var appSessionRemaining: Long? = null
        var groupSessionRemaining: Long? = null
        var limitReached = false
        var sessionLimitReached = false
        var sessionReachedByGroup = false

        if (config.appLimitMinutes > 0) {
            val remaining = TimeUnit.MINUTES.toMillis(config.appLimitMinutes.toLong()) - usagePrefs.getLong(pkg, 0L)
            if (remaining <= 0) limitReached = true else appRemaining = remaining
        }

        if (config.group != null && config.groupLimitMinutes > 0) {
            val remaining = TimeUnit.MINUTES.toMillis(config.groupLimitMinutes.toLong()) -
                groupUsagePrefs.getLong(config.group.id, 0L)
            if (remaining <= 0) limitReached = true else groupRemaining = remaining
        }

        if (limitReached) {
            executeBlocking()
            return
        }

        if (config.appSessionLimit.isSet) {
            val remaining = sessionTracker.getRemainingSessionMs(appSessionKey, config.appSessionLimit, nowWallMs)
            if (remaining <= 0L) {
                sessionLimitReached = true
            } else {
                appSessionRemaining = remaining
            }
        }

        if (groupSessionKey != null && config.groupSessionLimit.isSet) {
            val remaining = sessionTracker.getRemainingSessionMs(groupSessionKey, config.groupSessionLimit, nowWallMs)
            if (remaining <= 0L) {
                sessionLimitReached = true
                sessionReachedByGroup = true
            } else {
                groupSessionRemaining = remaining
            }
        }

        if (sessionLimitReached) {
            val until = if (sessionReachedByGroup && groupSessionKey != null) {
                sessionTracker.triggerCooldown(groupSessionKey, config.groupSessionLimit, nowWallMs)
            } else {
                sessionTracker.triggerCooldown(appSessionKey, config.appSessionLimit, nowWallMs)
            }
            val sessionMinutes = if (sessionReachedByGroup) config.groupSessionLimit.maxMinutes else config.appSessionLimit.maxMinutes
            executeBlocking(
                sessionCooldown = true,
                sessionMinutes = sessionMinutes,
                sessionCooldownUntilMs = until,
                sessionByGroup = sessionReachedByGroup
            )
            return
        }

        val remainingMillis = listOfNotNull(appRemaining, groupRemaining, appSessionRemaining, groupSessionRemaining).minOrNull()
        if (remainingMillis != null) {
            handler.postDelayed(blockRunnable, remainingMillis)
        }

        scheduleUsageWarning(pkg, config, appRemaining, groupRemaining, appSessionRemaining, groupSessionRemaining)

        if (remainingSecondsReopening > 0)
            executeBlocking(reopening = true, remainingSeconds = remainingSecondsReopening)
    }

    private fun scheduleUsageWarning(
        pkg: String,
        config: TrackingConfig,
        appRemaining: Long?,
        groupRemaining: Long?,
        appSessionRemaining: Long? = null,
        groupSessionRemaining: Long? = null
    ) {
        currentWarnKey = null
        currentWarnIsSession = false
        currentWarnIsGroup = false
        activeStageId = null
        if (!usageWarningEnabled || usageWarningStages.isEmpty()) return

        data class Candidate(val key: String, val remaining: Long, val isGroup: Boolean, val isSession: Boolean)
        val candidates = buildList {
            if (appRemaining != null) add(Candidate(pkg, appRemaining, isGroup = false, isSession = false))
            if (groupRemaining != null && config.group != null) {
                add(Candidate(config.group.id, groupRemaining, isGroup = true, isSession = false))
            }
            if (appSessionRemaining != null) {
                add(Candidate(SessionLimitTracker.appKey(pkg), appSessionRemaining, isGroup = false, isSession = true))
            }
            if (groupSessionRemaining != null && config.group != null) {
                add(Candidate(SessionLimitTracker.groupKey(config.group.id), groupSessionRemaining, isGroup = true, isSession = true))
            }
        }
        val best = candidates.minByOrNull { it.remaining } ?: return

        currentWarnKey = best.key
        currentWarnIsGroup = best.isGroup
        currentWarnIsSession = best.isSession

        val farthestMillis = stageMillis(usageWarningStages.first())
        if (best.remaining > farthestMillis) {
            Timber.d("UsageWarning: schedule(${best.key}) - outside every stage, entering farthest in ${best.remaining - farthestMillis}ms")
            handler.postDelayed(warnTickRunnable, best.remaining - farthestMillis)
        } else {
            tickUsageWarning()
        }
    }

    private fun stageMillis(stage: UsageAlertStage) = (stage.minutesBefore * 60_000).toLong()

    private fun tickUsageWarning() {
        handler.removeCallbacks(warnTickRunnable)
        val pkg = currentPackage ?: return
        val key = currentWarnKey ?: return
        if (usageWarningStages.isEmpty()) return

        val config = trackingConfigFor(pkg)
        val now = SystemClock.elapsedRealtime()
        val nowWallMs = System.currentTimeMillis()
        val isGroupKey = currentWarnIsGroup
        val isSessionKey = currentWarnIsSession

        val remaining = when {
            isSessionKey && isGroupKey && config.group != null && config.groupSessionLimit.isSet -> {
                val live = synchronized(usageLock) {
                    usageTracker.liveMillisForGroup(config.group.packageNames, now)
                }
                sessionTracker.getRemainingSessionMs(key, config.groupSessionLimit, nowWallMs, live)
            }
            isSessionKey && !isGroupKey && config.appSessionLimit.isSet -> {
                val live = synchronized(usageLock) {
                    usageTracker.liveMillisForApp(pkg, now)
                }
                sessionTracker.getRemainingSessionMs(key, config.appSessionLimit, nowWallMs, live)
            }
            !isSessionKey && isGroupKey && config.group != null && config.groupLimitMinutes > 0 -> {
                val used = synchronized(usageLock) {
                    groupUsagePrefs.getLong(key, 0L) +
                        usageTracker.liveMillisForGroup(config.group.packageNames, now)
                }
                TimeUnit.MINUTES.toMillis(config.groupLimitMinutes.toLong()) - used
            }
            !isSessionKey && !isGroupKey && config.appLimitMinutes > 0 -> {
                val used = synchronized(usageLock) {
                    usagePrefs.getLong(pkg, 0L) + usageTracker.liveMillisForApp(pkg, now)
                }
                TimeUnit.MINUTES.toMillis(config.appLimitMinutes.toLong()) - used
            }
            else -> return
        }
        Timber.d("UsageWarning: tick($key) pkg=$pkg session=$isSessionKey remaining=${remaining}ms")

        if (remaining <= 0) {
            activeStageId?.let { UsageWarningNotifier.cancel(applicationContext, key, it) }
            activeStageId = null
            return
        }

        val enteredStage = usageWarningStages.lastOrNull { remaining <= stageMillis(it) }

        if (enteredStage == null) {
            activeStageId?.let { staleId ->
                UsageWarningNotifier.cancel(applicationContext, key, staleId)
                UsageWarningNotifier.reset(applicationContext, key, staleId)
            }
            activeStageId = null
            val farthestMillis = stageMillis(usageWarningStages.first())
            handler.postDelayed(warnTickRunnable, (remaining - farthestMillis).coerceAtLeast(500L))
            return
        }

        if (enteredStage.id != activeStageId) {
            activeStageId?.let { UsageWarningNotifier.cancel(applicationContext, key, it) }
            activeStageId = enteredStage.id
        }

        if (!UsageWarningNotifier.isDismissed(applicationContext, key, enteredStage.id)) {
            if (!UsageWarningNotifier.hasBeenShown(applicationContext, key, enteredStage.id)) {
                UsageWarningNotifier.markShown(applicationContext, key, enteredStage.id)
            }
            val displayName = if (isGroupKey) config.group?.name ?: key else appLabel(pkg)
            val barMillis = stageMillis(usageWarningStages.first())
            UsageWarningNotifier.showOrUpdate(
                applicationContext, key, enteredStage, displayName, remaining, barMillis,
                isSession = isSessionKey
            )
        }

        handler.postDelayed(warnTickRunnable, USAGE_WARNING_TICK_INTERVAL_MS)
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun stopTrackingAndSave(screenOff: Boolean = false) {
        handler.removeCallbacks(blockRunnable)
        handler.removeCallbacks(windowEndRunnable)
        handler.removeCallbacks(warnTickRunnable)
        val pkg = currentPackage ?: return

        if (!screenOff && reopenPrefs.getInt(pkg, 0) > 0 && getRemainingSecondsToReopen(pkg) == 0)
            pendingLeaves[pkg] = SystemClock.elapsedRealtime()

        synchronized(usageLock) {
            val delta = usageTracker.setForeground(null, SystemClock.elapsedRealtime()) { p ->
                AppGroupRepository.getGroupForPackage(p)?.id
            }
            persistUsageDelta(delta)
        }
    }

    private fun persistUsageDelta(delta: ActiveUsageTracker.UsageDelta) {
        if (delta.isEmpty) return
        val nowWallMs = System.currentTimeMillis()
        var appUsageUpdated = false
        delta.activePackages.forEach { pkg ->
            val config = trackingConfigFor(pkg)
            val hasIndividualLimit = config.appLimitMinutes > 0
            val hasGroupLimit = config.group != null && config.groupLimitMinutes > 0
            if (hasIndividualLimit || hasGroupLimit) {
                usagePrefs.edit { putLong(pkg, usagePrefs.getLong(pkg, 0L) + delta.elapsedMs) }
                appUsageUpdated = true
            }
            if (config.appSessionLimit.isSet) {
                sessionTracker.recordUsage(
                    SessionLimitTracker.appKey(pkg),
                    config.appSessionLimit,
                    delta.elapsedMs,
                    nowWallMs
                )
            }
        }
        if (appUsageUpdated) {
            StatsRepository.setLiveUsageDate(applicationContext, lastCheckDate)
            val appUsageMap = usagePrefs.all.mapNotNull { (p, v) ->
                (v as? Long)?.takeIf { it > 0L }?.let { p to it }
            }.toMap()
            StatsRepository.updateDailyUsage(
                applicationContext,
                lastCheckDate,
                appUsageMap.values.sum(),
                appUsageMap
            )
        }
        delta.activeGroupIds.forEach { groupId ->
            val group = AppGroupRepository.getGroups().firstOrNull { it.id == groupId }
            if (group != null && group.timeLimit.todayMinutes() > 0) {
                groupUsagePrefs.edit {
                    putLong(groupId, groupUsagePrefs.getLong(groupId, 0L) + delta.elapsedMs)
                }
            }
            if (group != null) {
                val sessionCfg = group.sessionLimit.today()
                if (sessionCfg.isSet) {
                    sessionTracker.recordUsage(
                        SessionLimitTracker.groupKey(groupId),
                        sessionCfg,
                        delta.elapsedMs,
                        nowWallMs
                    )
                }
            }
        }
    }

    private fun hasAnyBackgroundMediaTrackingEnabled(): Boolean {
        if (AppBackgroundMediaSettings.readAll(backgroundMediaPrefs).isNotEmpty()) return true
        return AppGroupRepository.getGroups().any { it.trackBackgroundMedia }
    }

    private fun syncBackgroundMediaMonitor() {
        val monitor = backgroundMediaMonitor ?: return
        val shouldMonitor = hasAnyBackgroundMediaTrackingEnabled() &&
            MediaSessionMonitorService.isEnabled(applicationContext)
        if (shouldMonitor) {
            if (!monitor.isStarted()) {
                monitor.start()
            } else {
                applyPlayingMediaPackages(rawPlayingMediaPackages)
            }
        } else {
            monitor.stop()
            rawPlayingMediaPackages = emptySet()
            cancelBackgroundMediaDeadline()
            synchronized(usageLock) {
                val delta = usageTracker.setBackgroundMedia(emptySet(), SystemClock.elapsedRealtime()) { p ->
                    AppGroupRepository.getGroupForPackage(p)?.id
                }
                persistUsageDelta(delta)
            }
        }
    }

    private fun applyPlayingMediaPackages(rawPlaying: Set<String>) {
        checkDateReset()
        val eligible = rawPlaying.filter { pkg ->
            val config = trackingConfigFor(pkg)
            config.trackBackgroundMedia &&
                (config.appLimitMinutes > 0 || config.groupLimitMinutes > 0 ||
                    config.appSessionLimit.isSet || config.groupSessionLimit.isSet || config.windows.isNotEmpty())
        }.toSet()

        synchronized(usageLock) {
            val delta = usageTracker.setBackgroundMedia(eligible, SystemClock.elapsedRealtime()) { p ->
                AppGroupRepository.getGroupForPackage(p)?.id
            }
            persistUsageDelta(delta)
        }
        evaluateBackgroundMedia()
    }

    private fun evaluateBackgroundMedia() {
        checkDateReset()
        cancelBackgroundMediaDeadline()

        val now = SystemClock.elapsedRealtime()
        synchronized(usageLock) {
            val delta = usageTracker.flush(now) { p ->
                AppGroupRepository.getGroupForPackage(p)?.id
            }
            persistUsageDelta(delta)
        }

        val bgOnly = synchronized(usageLock) { usageTracker.backgroundOnlyPackages() }
        if (bgOnly.isEmpty()) return

        val nowMinute = currentMinuteOfDay()
        var earliestDeadlineMs: Long? = null

        for (pkg in bgOnly) {
            val config = trackingConfigFor(pkg)
            if (!config.trackBackgroundMedia) continue

            var windowRemainingMs: Long? = null
            if (config.windows.isNotEmpty()) {
                val activeWindow = config.windows.firstOrNull { it.contains(nowMinute) }
                if (activeWindow == null) {
                    executeBackgroundMediaBlocking(pkg, outsideWindow = true)
                    continue
                }
                windowRemainingMs = TimeUnit.MINUTES.toMillis(activeWindow.minutesUntilEnd(nowMinute).toLong())
                    .coerceAtLeast(1000L)
            }

            var appRemaining: Long? = null
            var groupRemaining: Long? = null
            var appSessionRemaining: Long? = null
            var groupSessionRemaining: Long? = null
            var limitReached = false
            val nowWallMs = System.currentTimeMillis()

            if (config.appLimitMinutes > 0) {
                val remaining = TimeUnit.MINUTES.toMillis(config.appLimitMinutes.toLong()) -
                    usagePrefs.getLong(pkg, 0L)
                if (remaining <= 0L) limitReached = true else appRemaining = remaining
            }

            if (config.group != null && config.groupLimitMinutes > 0) {
                val remaining = TimeUnit.MINUTES.toMillis(config.groupLimitMinutes.toLong()) -
                    groupUsagePrefs.getLong(config.group.id, 0L)
                if (remaining <= 0L) limitReached = true else groupRemaining = remaining
            }

            if (config.appSessionLimit.isSet) {
                val key = SessionLimitTracker.appKey(pkg)
                if (sessionTracker.getRemainingCooldownMs(key, nowWallMs) > 0L) {
                    limitReached = true
                } else {
                    val remaining = sessionTracker.getRemainingSessionMs(key, config.appSessionLimit, nowWallMs)
                    if (remaining <= 0L) {
                        sessionTracker.triggerCooldown(key, config.appSessionLimit, nowWallMs)
                        limitReached = true
                    } else {
                        appSessionRemaining = remaining
                    }
                }
            }

            if (config.group != null && config.groupSessionLimit.isSet) {
                val key = SessionLimitTracker.groupKey(config.group.id)
                if (sessionTracker.getRemainingCooldownMs(key, nowWallMs) > 0L) {
                    limitReached = true
                } else {
                    val remaining = sessionTracker.getRemainingSessionMs(key, config.groupSessionLimit, nowWallMs)
                    if (remaining <= 0L) {
                        sessionTracker.triggerCooldown(key, config.groupSessionLimit, nowWallMs)
                        limitReached = true
                    } else {
                        groupSessionRemaining = remaining
                    }
                }
            }

            if (limitReached) {
                executeBackgroundMediaBlocking(pkg, outsideWindow = false)
                continue
            }

            val pkgDeadline = listOfNotNull(
                appRemaining, groupRemaining, appSessionRemaining, groupSessionRemaining, windowRemainingMs
            ).minOrNull()
            if (pkgDeadline != null) {
                earliestDeadlineMs = if (earliestDeadlineMs == null) pkgDeadline else minOf(earliestDeadlineMs, pkgDeadline)
            }
        }

        earliestDeadlineMs?.let { scheduleBackgroundMediaDeadline(it) }
    }

    private fun executeBackgroundMediaBlocking(pkg: String, outsideWindow: Boolean) {
        val config = trackingConfigFor(pkg)
        synchronized(usageLock) {
            val remaining = usageTracker.backgroundMediaPackages - pkg
            val delta = usageTracker.setBackgroundMedia(remaining, SystemClock.elapsedRealtime()) { p ->
                AppGroupRepository.getGroupForPackage(p)?.id
            }
            persistUsageDelta(delta)
        }
        backgroundMediaMonitor?.stopPlayback(pkg)
        pulseSuspension(pkg)

        if (!outsideWindow) {
            usageWarningStages.forEach { stage ->
                UsageWarningNotifier.cancel(applicationContext, pkg, stage.id)
                UsageWarningNotifier.cancel(applicationContext, SessionLimitTracker.appKey(pkg), stage.id)
                config.group?.let { group ->
                    UsageWarningNotifier.cancel(applicationContext, group.id, stage.id)
                    UsageWarningNotifier.cancel(applicationContext, SessionLimitTracker.groupKey(group.id), stage.id)
                }
            }
        }
    }

    private fun scheduleBackgroundMediaDeadline(delayMs: Long) {
        val safeDelay = delayMs.coerceAtLeast(500L)
        handler.postDelayed(bgMediaDeadlineRunnable, safeDelay)
        val alarmManager = getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = SystemClock.elapsedRealtime() + safeDelay
        val pendingIntent = bgMediaDeadlinePendingIntent()
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
        }
    }

    private fun cancelBackgroundMediaDeadline() {
        handler.removeCallbacks(bgMediaDeadlineRunnable)
        val alarmManager = getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(bgMediaDeadlinePendingIntent())
    }

    private fun bgMediaDeadlinePendingIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            applicationContext,
            BG_MEDIA_DEADLINE_REQUEST_CODE,
            Intent(applicationContext, BackgroundMediaDeadlineReceiver::class.java)
                .setAction(BackgroundMediaDeadlineReceiver.ACTION_DEADLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun executeBlocking(
        reopening: Boolean = false,
        remainingSeconds: Int = 0,
        outsideWindow: Boolean = false,
        sessionCooldown: Boolean = false,
        sessionMinutes: Int = 0,
        sessionCooldownUntilMs: Long = 0L,
        sessionByGroup: Boolean = false
    ) {
        val pkg = currentPackage ?: return
        val config = trackingConfigFor(pkg)

        stopTrackingAndSave()
        currentPackage = null

        if (!reopening) {
            synchronized(usageLock) {
                if (pkg in usageTracker.backgroundMediaPackages) {
                    val delta = usageTracker.setBackgroundMedia(
                        usageTracker.backgroundMediaPackages - pkg,
                        SystemClock.elapsedRealtime()
                    ) { p -> AppGroupRepository.getGroupForPackage(p)?.id }
                    persistUsageDelta(delta)
                }
            }
            backgroundMediaMonitor?.stopPlayback(pkg)
            pulseSuspension(pkg)
        }

        if (!reopening && !outsideWindow) {
            usageWarningStages.forEach { stage ->
                UsageWarningNotifier.cancel(applicationContext, pkg, stage.id)
                UsageWarningNotifier.cancel(applicationContext, SessionLimitTracker.appKey(pkg), stage.id)
                UsageWarningNotifier.reset(applicationContext, SessionLimitTracker.appKey(pkg), stage.id)
                config.group?.let { group ->
                    UsageWarningNotifier.cancel(applicationContext, group.id, stage.id)
                    UsageWarningNotifier.cancel(applicationContext, SessionLimitTracker.groupKey(group.id), stage.id)
                    UsageWarningNotifier.reset(applicationContext, SessionLimitTracker.groupKey(group.id), stage.id)
                }
            }
        }

        val individualAppName = appLabel(pkg)

        if (sessionCooldown) {
            val displayName = if (sessionByGroup && config.group != null) config.group.name else individualAppName
            val intent = Intent(this, SessionLimitActivity::class.java).apply {
                flags = FLAG_ACTIVITY_NEW_TASK
                putExtra(SessionLimitActivity.EXTRA_APP_NAME, displayName)
                putExtra(SessionLimitActivity.EXTRA_SESSION_MINUTES, sessionMinutes)
                putExtra(SessionLimitActivity.EXTRA_COOLDOWN_UNTIL_MS, sessionCooldownUntilMs)
            }
            startActivity(intent)
            return
        }

        // Check if blockRunnable fired because a session limit (rather than a daily limit) ran out.
        if (!reopening && !outsideWindow) {
            val nowWallMs = System.currentTimeMillis()
            val appDailyReached = config.appLimitMinutes > 0 &&
                usagePrefs.getLong(pkg, 0L) >= TimeUnit.MINUTES.toMillis(config.appLimitMinutes.toLong())
            val groupDailyReached = config.group != null && config.groupLimitMinutes > 0 &&
                groupUsagePrefs.getLong(config.group.id, 0L) >= TimeUnit.MINUTES.toMillis(config.groupLimitMinutes.toLong())
            if (!appDailyReached && !groupDailyReached) {
                val appKey = SessionLimitTracker.appKey(pkg)
                val groupKey = config.group?.let { SessionLimitTracker.groupKey(it.id) }
                val appCd = if (config.appSessionLimit.isSet) sessionTracker.getRemainingCooldownMs(appKey, nowWallMs) else 0L
                val groupCd = if (groupKey != null && config.groupSessionLimit.isSet) {
                    sessionTracker.getRemainingCooldownMs(groupKey, nowWallMs)
                } else 0L
                val appSessZero = config.appSessionLimit.isSet &&
                    sessionTracker.getRemainingSessionMs(appKey, config.appSessionLimit, nowWallMs) <= 0L
                val groupSessZero = groupKey != null && config.groupSessionLimit.isSet &&
                    sessionTracker.getRemainingSessionMs(groupKey, config.groupSessionLimit, nowWallMs) <= 0L

                if (appCd > 0L || groupCd > 0L || appSessZero || groupSessZero) {
                    val byGroup = (groupCd >= appCd && groupCd > 0L) || (groupCd == 0L && appCd == 0L && groupSessZero)
                    val until = when {
                        byGroup && groupCd > 0L -> nowWallMs + groupCd
                        byGroup && groupKey != null -> sessionTracker.triggerCooldown(groupKey, config.groupSessionLimit, nowWallMs)
                        appCd > 0L -> nowWallMs + appCd
                        else -> sessionTracker.triggerCooldown(appKey, config.appSessionLimit, nowWallMs)
                    }
                    val mins = if (byGroup) config.groupSessionLimit.maxMinutes else config.appSessionLimit.maxMinutes
                    val displayName = if (byGroup && config.group != null) config.group.name else individualAppName
                    val intent = Intent(this, SessionLimitActivity::class.java).apply {
                        flags = FLAG_ACTIVITY_NEW_TASK
                        putExtra(SessionLimitActivity.EXTRA_APP_NAME, displayName)
                        putExtra(SessionLimitActivity.EXTRA_SESSION_MINUTES, mins)
                        putExtra(SessionLimitActivity.EXTRA_COOLDOWN_UNTIL_MS, until)
                    }
                    startActivity(intent)
                    return
                }
            }
        }

        // For a plain limit block, name and blame whichever cap actually ran out: the app's own,
        // or (when both are exhausted) the shared group cap, since that's the one still binding.
        var displayName = individualAppName
        var displayLimit = config.appLimitMinutes
        if (!reopening && !outsideWindow && config.group != null && config.groupLimitMinutes > 0) {
            val groupReached = groupUsagePrefs.getLong(config.group.id, 0L) >=
                TimeUnit.MINUTES.toMillis(config.groupLimitMinutes.toLong())
            val appReached = config.appLimitMinutes > 0 &&
                usagePrefs.getLong(pkg, 0L) >= TimeUnit.MINUTES.toMillis(config.appLimitMinutes.toLong())
            if (groupReached && !appReached) {
                displayName = config.group.name
                displayLimit = config.groupLimitMinutes
            }
        }

        val activityClass = when {
            outsideWindow -> OutsideTimeWindowActivity::class.java
            reopening -> ReopeningLimitActivity::class.java
            else -> TimeUpActivity::class.java
        }

        val intent = Intent(this, activityClass).apply {
            flags = FLAG_ACTIVITY_NEW_TASK
            putExtra("appName", displayName)
        }

        if (outsideWindow) {
            intent.putStringArrayListExtra("windows", ArrayList(config.windows.map { it.formatted() }))
        } else {
            intent.putExtra("limit", if (reopening) remainingSeconds else displayLimit)
        }

        startActivity(intent)
    }

    private fun currentMinuteOfDay(): Int {
        val now = LocalTime.now()
        return now.hour * 60 + now.minute
    }
    
    
    private fun checkDateReset() {
        val today = LocalDate.now().toString()
        if (today != lastCheckDate) {
            synchronized(usageLock) {
                val delta = usageTracker.flush(SystemClock.elapsedRealtime()) { p ->
                    AppGroupRepository.getGroupForPackage(p)?.id
                }
                persistUsageDelta(delta)
            }
            val previousAppUsage = usagePrefs.all.mapNotNull { (p, v) ->
                (v as? Long)?.takeIf { it > 0L }?.let { p to it }
            }.toMap()
            val previousTotal = previousAppUsage.values.sum()
            if (previousTotal > 0L) {
                StatsRepository.updateDailyUsage(
                    applicationContext,
                    lastCheckDate,
                    previousTotal,
                    previousAppUsage
                )
            }
            usagePrefs.edit { clear() }
            groupUsagePrefs.edit { clear() }
            cancelActiveUsageWarning()
            activeStageId = null
            UsageWarningNotifier.resetAll(applicationContext)
            lastCheckDate = today
            StatsRepository.setLiveUsageDate(applicationContext, today)
            syncNonCompliantBrowsers()
        }
    }

    private fun getRemainingSecondsToReopen(pkg: String): Int {
        val reopenSeconds = reopenPrefs.getInt(pkg, 0)
        val lastClosedTime = lastClosedTimes.getOrDefault(pkg, 0L)
        if (reopenSeconds > 0 && lastClosedTime > 0) {
            val elapsed = SystemClock.elapsedRealtime() - lastClosedTime
            val elapsedSeconds = TimeUnit.MILLISECONDS.toSeconds(elapsed)
            if (elapsedSeconds <= reopenSeconds)
                return max(reopenSeconds - elapsedSeconds.toInt(), 0)
        }
        return 0
    }

}
