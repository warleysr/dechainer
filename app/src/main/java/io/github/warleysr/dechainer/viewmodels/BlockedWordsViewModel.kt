package io.github.warleysr.dechainer.viewmodels

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.edit
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.BlockedWordsSettings
import io.github.warleysr.dechainer.models.AppItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BlockedWordsViewModel : ViewModel() {
    private val context = DechainerApplication.getInstance()
    private val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)

    var blockedWordsText by mutableStateOf(prefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet())?.joinToString("\n") ?: "")
        private set

    var targetPackages by mutableStateOf(
        prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet())?.toSet() ?: emptySet()
    )
        private set

    var suspendEnabled by mutableStateOf(
        prefs.getBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, false)
    )
        private set

    var suspendBlockCount by mutableIntStateOf(
        prefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT,
            BlockedWordsSettings.DEFAULT_SUSPEND_BLOCK_COUNT
        )
    )
        private set

    var suspendWindowMinutes by mutableIntStateOf(
        prefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES,
            BlockedWordsSettings.DEFAULT_SUSPEND_WINDOW_MINUTES
        )
    )
        private set

    var suspendDurationMinutes by mutableIntStateOf(
        prefs.getInt(
            BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES,
            BlockedWordsSettings.DEFAULT_SUSPEND_DURATION_MINUTES
        )
    )
        private set

    var apps by mutableStateOf<List<AppItem>>(emptyList())
        private set

    var isLoadingApps by mutableStateOf(false)
        private set

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            BlockedWordsSettings.KEY_TARGET_PACKAGES -> {
                val updated = prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet())
                    ?.toSet() ?: emptySet()
                if (updated != targetPackages) {
                    targetPackages = updated
                }
            }
            BlockedWordsSettings.KEY_WORDS -> {
                val updated = prefs.getStringSet(BlockedWordsSettings.KEY_WORDS, emptySet())
                    ?.joinToString("\n") ?: ""
                if (updated != blockedWordsText) {
                    blockedWordsText = updated
                }
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        loadApps()
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onCleared()
    }

    fun updateWords(text: String) {
        blockedWordsText = text
        val wordsSet = text.split("\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

        prefs.edit {
            putStringSet(BlockedWordsSettings.KEY_WORDS, wordsSet)
        }
    }

    fun updateTargetPackages(packages: Set<String>) {
        targetPackages = packages
        prefs.edit {
            putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, targetPackages)
        }
    }

    fun updateSuspendEnabled(value: Boolean) {
        suspendEnabled = value
        prefs.edit { putBoolean(BlockedWordsSettings.KEY_SUSPEND_ENABLED, value) }
    }

    fun updateSuspendBlockCount(value: Int) {
        suspendBlockCount = value
        if (value >= 1) prefs.edit { putInt(BlockedWordsSettings.KEY_SUSPEND_BLOCK_COUNT, value) }
    }

    fun updateSuspendWindowMinutes(value: Int) {
        suspendWindowMinutes = value
        if (value >= 1) prefs.edit { putInt(BlockedWordsSettings.KEY_SUSPEND_WINDOW_MINUTES, value) }
    }

    fun updateSuspendDurationMinutes(value: Int) {
        suspendDurationMinutes = value
        if (value >= 1) prefs.edit { putInt(BlockedWordsSettings.KEY_SUSPEND_DURATION_MINUTES, value) }
    }

    fun loadApps() {
        viewModelScope.launch {
            isLoadingApps = true
            val loadedApps = withContext(Dispatchers.IO) {
                AppRepository.getApps()
            }
            apps = loadedApps
            if (loadedApps.isNotEmpty()) {
                val installedSet = loadedApps.mapTo(HashSet()) { it.packageName }
                val synced = targetPackages.filterTo(HashSet()) { it in installedSet }
                if (synced != targetPackages) {
                    targetPackages = synced
                    prefs.edit { putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, synced) }
                }
            }
            isLoadingApps = false
        }
    }
}
