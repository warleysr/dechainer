package io.github.warleysr.dechainer.viewmodels

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.FeedbackReason
import io.github.warleysr.dechainer.data.VisualBlockingSettings
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog
import io.github.warleysr.dechainer.models.AppItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VisualBlockingViewModel : ViewModel() {
    private val context = DechainerApplication.getInstance()
    private val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)

    var enabled by mutableStateOf(prefs.getBoolean(VisualBlockingSettings.KEY_ENABLED, false))
        private set

    var targetPackages by mutableStateOf(
        prefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, VisualBlockingSettings.DEFAULT_TARGET_PACKAGES)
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

    var rescanSeconds by mutableIntStateOf(
        prefs.getInt(VisualBlockingSettings.KEY_RESCAN_SECONDS, VisualBlockingSettings.DEFAULT_RESCAN_SECONDS)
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

    var apps by mutableStateOf<List<AppItem>>(emptyList())
        private set

    var isLoadingApps by mutableStateOf(false)
        private set

    init {
        val rawCategories = prefs.getStringSet(VisualBlockingSettings.KEY_CATEGORIES, null)
        if (rawCategories != selectedCategories) {
            prefs.edit { putStringSet(VisualBlockingSettings.KEY_CATEGORIES, selectedCategories) }
        }
        loadApps()
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_ENABLED, value) }
    }

    fun updateTargetPackages(packages: Set<String>) {
        targetPackages = packages
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, packages) }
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

    fun updateRescanSeconds(value: Int) {
        rescanSeconds = value
        prefs.edit { putInt(VisualBlockingSettings.KEY_RESCAN_SECONDS, value) }
    }

    var showTriggers by mutableStateOf(
        prefs.getBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, false)
    )
        private set

    fun updateShowTriggers(value: Boolean) {
        showTriggers = value
        prefs.edit { putBoolean(VisualBlockingSettings.KEY_SHOW_TRIGGERS, value) }
        if (!value) VisualBlockingTriggerLog.keepOnlyWronglyBlocked(context)
        refreshBlockHistory()
    }

    /** The block history, newest first; read again whenever it's shown, since blocks arrive from the service. */
    var blockHistory by mutableStateOf(VisualBlockingTriggerLog.entries(context))
        private set

    fun refreshBlockHistory() {
        blockHistory = VisualBlockingTriggerLog.entries(context)
    }

    /** Marks [entry] as wrongly blocked with what it was, or unmarks it when [reason] is null. */
    fun setFeedbackReason(entry: VisualBlockingTriggerLog.Entry, reason: FeedbackReason?) {
        VisualBlockingTriggerLog.setReason(context, entry, reason)
        refreshBlockHistory()
    }

    fun clearBlockHistory() {
        VisualBlockingTriggerLog.clear(context)
        refreshBlockHistory()
    }

    /**
     * The share sheet with the wrongly blocked ones attached as a JSON file (with a one-line summary for
     * apps that only take text), or null when the file can't be written.
     */
    fun feedbackShareIntent(chooserTitle: String, summary: String): Intent? = runCatching {
        val json = VisualBlockingTriggerLog.feedbackJson(
            blockHistory, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, System.currentTimeMillis(), TimeZone.getDefault()
        )
        val name = "dechainer-feedback-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".json"
        val dir = File(context.cacheDir, FEEDBACK_EXPORT_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, name).apply { writeText(json) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .putExtra(Intent.EXTRA_TEXT, summary)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        Intent.createChooser(send, chooserTitle)
    }.getOrNull()

    private companion object {
        const val FEEDBACK_EXPORT_DIR = "feedback_exports"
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

    fun loadApps() {
        viewModelScope.launch {
            isLoadingApps = true
            apps = withContext(Dispatchers.IO) { AppRepository.getApps() }
            isLoadingApps = false
        }
    }
}
