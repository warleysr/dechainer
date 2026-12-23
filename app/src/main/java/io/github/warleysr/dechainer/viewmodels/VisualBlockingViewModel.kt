package io.github.warleysr.dechainer.viewmodels

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.BrowserRestrictionsManager
import io.github.warleysr.dechainer.data.VisualBlockingSettings
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog
import io.github.warleysr.dechainer.models.AppItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VisualBlockingViewModel : ViewModel() {
    private val context = DechainerApplication.getInstance()
    private val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
    private val browserRestrictionsManager = BrowserRestrictionsManager(context)

    var enabled by mutableStateOf(prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false))
        private set

    var targetPackages by mutableStateOf(
        prefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, VisualBlockingSettings.DEFAULT_TARGET_PACKAGES)
            ?.toSet()
            ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
    )
        private set

    var selectedCategories by mutableStateOf(
        VisualBlockingSettings.sanitizeCategories(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, VisualBlockingSettings.DEFAULT_CATEGORIES)
        )
    )
        private set

    var threshold by mutableFloatStateOf(
        prefs.getFloat(VisualBlockingSettings.KEY_THRESHOLD, VisualBlockingSettings.DEFAULT_THRESHOLD)
    )
        private set

    var categoryThresholds by mutableStateOf(
        VisualBlockingSettings.parseCategoryThresholds(
            prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS, null)
        )
    )
        private set

    var rescanMs by mutableIntStateOf(
        VisualBlockingSettings.getRescanMs(prefs)
    )
        private set

    var suspendEnabled by mutableStateOf(
        prefs.getBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, false)
    )
        private set

    var suspendBlockCount by mutableIntStateOf(
        prefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT,
            VisualBlockingSettings.DEFAULT_SUSPEND_BLOCK_COUNT
        )
    )
        private set

    var suspendWindowMinutes by mutableIntStateOf(
        prefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES,
            VisualBlockingSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
        )
    )
        private set

    var suspendDurationMinutes by mutableIntStateOf(
        prefs.getInt(
            VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES,
            VisualBlockingSettings.DEFAULT_SUSPEND_DURATION_MINUTES
        )
    )
        private set

    var disallowScreenshots by mutableStateOf(
        prefs.getBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, false)
    )
        private set

    var apps by mutableStateOf<List<AppItem>>(emptyList())
        private set

    var unsupportedIncognitoBrowsers by mutableStateOf<List<AppItem>>(emptyList())
        private set

    var isLoadingApps by mutableStateOf(false)
        private set

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            VisualBlockingSettings.KEY_ENABLED -> {
                enabled = prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false)
            }
            VisualBlockingSettings.KEY_TARGET_PACKAGES -> {
                val updated = prefs.getStringSet(
                    VisualBlockingSettings.KEY_TARGET_PACKAGES,
                    VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
                )?.toSet() ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
                if (updated != targetPackages) {
                    targetPackages = updated
                    viewModelScope.launch(Dispatchers.IO) {
                        val updatedUnsupported = findUnsupportedIncognitoBrowsers(apps, updated)
                        withContext(Dispatchers.Main) {
                            unsupportedIncognitoBrowsers = updatedUnsupported
                        }
                    }
                }
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        val rawCategories = prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, null)
        if (rawCategories != selectedCategories) {
            prefs.edit { putStringSet(VisualBlockingSettings.KEY_CATEGORIES, selectedCategories) }
        }
        loadApps()
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onCleared()
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_ENABLED, value) }
        if (value) {
            viewModelScope.launch(Dispatchers.IO) {
                browserRestrictionsManager.applyIncognitoRestriction()
            }
        }
    }

    fun updateTargetPackages(packages: Set<String>) {
        val added = packages - targetPackages
        targetPackages = packages
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, packages) }
        viewModelScope.launch(Dispatchers.IO) {
            if (enabled && added.isNotEmpty()) {
                browserRestrictionsManager.applyIncognitoRestriction(added)
            }
            val updatedUnsupported = findUnsupportedIncognitoBrowsers(apps, packages)
            withContext(Dispatchers.Main) {
                unsupportedIncognitoBrowsers = updatedUnsupported
            }
        }
    }

    fun toggleAppSelection(packageName: String) {
        val newSet = targetPackages.toMutableSet()
        if (!newSet.remove(packageName)) newSet.add(packageName)
        targetPackages = newSet
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, targetPackages) }
    }

    fun setCategoryEnabled(category: String, enabled: Boolean) {
        selectedCategories = if (enabled) selectedCategories + category else selectedCategories - category
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_CATEGORIES, selectedCategories) }
    }

    fun updateThreshold(value: Float) {
        threshold = value
        prefs.edit { putFloat(VisualBlockingSettings.KEY_THRESHOLD, value) }
    }

    /** Sets [category]'s own threshold, or clears it (null) so it falls back to the global one. */
    fun setCategoryThreshold(category: String, value: Float?) {
        categoryThresholds = if (value == null) categoryThresholds - category else categoryThresholds + (category to value)
        prefs.edit {
            putStringSet(
                VisualBlockingSettings.KEY_CATEGORY_THRESHOLDS,
                VisualBlockingSettings.encodeCategoryThresholds(categoryThresholds)
            )
        }
    }

    fun updateRescanMs(value: Int) {
        val sanitized = VisualBlockingSettings.sanitizeRescanMs(value)
        rescanMs = sanitized
        prefs.edit { putInt(VisualBlockingSettings.KEY_RESCAN_MS, sanitized) }
    }

    var showTriggers by mutableStateOf(
        prefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false)
    )
        private set

    fun updateShowTriggers(value: Boolean) {
        showTriggers = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, value) }
        if (!value) VisualBlockingTriggerLog.clear(context)
        refreshBlockHistory()
    }

    /** The block history, newest first; read again whenever it's shown, since blocks arrive from the service. */
    var blockHistory by mutableStateOf(VisualBlockingTriggerLog.entries(context))
        private set

    fun refreshBlockHistory() {
        blockHistory = VisualBlockingTriggerLog.entries(context)
    }

    fun clearBlockHistory() {
        VisualBlockingTriggerLog.clear(context)
        refreshBlockHistory()
    }

    fun updateSuspendEnabled(value: Boolean) {
        suspendEnabled = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_SUSPEND_ENABLED, value) }
    }

    /**
     * The three settings below accept 0 while the user is clearing the field to type a new
     * number, so they're only persisted once they hold a usable value — the service falls back to
     * the stored one until then.
     */
    fun updateSuspendBlockCount(value: Int) {
        suspendBlockCount = value
        if (value >= 1) prefs.edit { putInt(VisualBlockingSettings.KEY_SUSPEND_BLOCK_COUNT, value) }
    }

    fun updateSuspendWindowMinutes(value: Int) {
        suspendWindowMinutes = value
        if (value >= 1) prefs.edit { putInt(VisualBlockingSettings.KEY_SUSPEND_WINDOW_MINUTES, value) }
    }

    fun updateSuspendDurationMinutes(value: Int) {
        suspendDurationMinutes = value
        if (value >= 1) prefs.edit { putInt(VisualBlockingSettings.KEY_SUSPEND_DURATION_MINUTES, value) }
    }

    fun updateDisallowScreenshots(value: Boolean) {
        disallowScreenshots = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_DISALLOW_SCREENSHOTS, value) }
    }

    fun loadApps() {
        viewModelScope.launch {
            isLoadingApps = true
            val loadedApps = withContext(Dispatchers.IO) {
                AppRepository.getApps()
            }
            apps = loadedApps
            val currentTargets = if (loadedApps.isNotEmpty()) {
                val installedSet = loadedApps.mapTo(HashSet()) { it.packageName }
                val synced = targetPackages.filterTo(HashSet()) { it in installedSet }
                if (synced != targetPackages) {
                    targetPackages = synced
                    prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, synced) }
                }
                synced
            } else {
                targetPackages
            }
            val unsupportedBrowsers = withContext(Dispatchers.IO) {
                findUnsupportedIncognitoBrowsers(loadedApps, currentTargets)
            }
            unsupportedIncognitoBrowsers = unsupportedBrowsers
            isLoadingApps = false
        }
    }

    private fun findUnsupportedIncognitoBrowsers(
        allApps: List<AppItem>,
        monitoredPackages: Set<String>
    ): List<AppItem> {
        val browserPackages = browserRestrictionsManager.getPossibleBrowsers()
            .map { it.activityInfo.packageName }
            .toSet()

        return allApps.filter { app ->
            app.packageName in browserPackages &&
                (!app.isHidden && !app.isQuickHidden && !app.isSuspended || app.packageName in monitoredPackages) &&
                !browserRestrictionsManager.supportsIncognitoRestriction(app.packageName)
        }
    }
}
