package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Manages Quarantine Mode for newly installed apps that were not suspended by other protections.
 *
 * When enabled, eligible newly installed apps (non-games, rated 14+, with at least one of
 * Impacting Content / Inappropriate Language / Users Interact descriptors) are automatically
 * added to Visual Blocking and Active Word Blocking for 48 hours:
 * - If a visual or word block triggers during the 48-hour window, the app is confirmed unsafe,
 *   leaves quarantine, and remains permanently in both blocking features.
 * - If no block triggers within 48 hours, the app leaves quarantine and is removed from the
 *   features it was added to by quarantine.
 */
object QuarantineManager {

    internal const val PREFS_NAME = "quarantine_prefs"
    private const val KEY_ENABLED = "quarantine_mode_enabled"
    private const val KEY_ENTRIES = "quarantine_entries"
    private const val KEY_HISTORY = "quarantine_history"

    const val QUARANTINE_DURATION_MS = 48L * 60L * 60L * 1000L
    private const val MAX_HISTORY_ENTRIES = 200

    enum class QuarantineStatus {
        PENDING,
        CONFIRMED,
        RELEASED
    }

    data class QuarantineEntry(
        val packageName: String,
        val startedAtMs: Long,
        val expiresAtMs: Long,
        val addedToVisual: Boolean,
        val addedToBlockedWords: Boolean,
        val accumulatedMs: Long = 0L,
        val lastElapsedMs: Long = -1L
    )

    data class QuarantineHistoryEntry(
        val packageName: String,
        val appName: String,
        val status: QuarantineStatus,
        val startedAtMs: Long,
        val updatedAtMs: Long,
        val expiresAtMs: Long? = null
    )

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun isQuarantined(context: Context, packageName: String): Boolean {
        return getEntries(context).any { it.packageName == packageName }
    }

    fun getEntries(context: Context): List<QuarantineEntry> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, null)
            ?: return emptyList()
        return parseEntries(raw)
    }

    fun getNextExpirationTime(context: Context): Long? {
        return getEntries(context).minOfOrNull { it.expiresAtMs }
    }

    fun isLocalGame(context: Context, packageName: String): Boolean {
        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
        }.getOrNull() ?: return false
        return isGameAppInfo(appInfo)
    }

    internal fun isGameAppInfo(appInfo: ApplicationInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            appInfo.category == ApplicationInfo.CATEGORY_GAME
        ) {
            return true
        }
        @Suppress("DEPRECATION")
        return (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
    }

    fun isEligible(
        info: AppRatingInfo,
        isLocalGame: Boolean
    ): Boolean {
        if (info.isGame || isLocalGame) return false
        if (!info.isRated14Plus) return false
        if (!info.hasQuarantineDescriptor) return false
        return true
    }

    /**
     * Evaluates [info] and, if Quarantine Mode is enabled and the app matches all criteria,
     * places [packageName] in 48-hour quarantine and adds it to Visual Blocking and Active Word
     * Blocking. Returns true if the app entered quarantine.
     */
    fun quarantineIfEligible(
        context: Context,
        packageName: String,
        info: AppRatingInfo,
        nowMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (!isEnabled(context)) return false
        if (packageName == context.packageName) return false
        if (!isEligible(info, isLocalGame(context, packageName))) return false
        return startQuarantine(context, packageName, nowMs, nowElapsedMs)
    }

    @Synchronized
    fun startQuarantine(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val entries = getEntries(context).toMutableList()
        if (entries.any { it.packageName == packageName }) return false

        val addedToVisual = addToVisualBlocking(context, packageName)
        val addedToBlockedWords = addToBlockedWords(context, packageName)

        entries.add(
            QuarantineEntry(
                packageName = packageName,
                startedAtMs = nowMs,
                expiresAtMs = nowMs + QUARANTINE_DURATION_MS,
                addedToVisual = addedToVisual,
                addedToBlockedWords = addedToBlockedWords,
                accumulatedMs = 0L,
                lastElapsedMs = nowElapsedMs
            )
        )
        saveEntries(context, entries)
        recordHistory(
            context = context,
            packageName = packageName,
            status = QuarantineStatus.PENDING,
            startedAtMs = nowMs,
            updatedAtMs = nowMs,
            expiresAtMs = nowMs + QUARANTINE_DURATION_MS
        )
        Timber.d("Quarantine: added $packageName (visual=$addedToVisual, words=$addedToBlockedWords)")
        return true
    }

    /**
     * Places [packageName] directly into confirmed quarantine when Quarantine Mode is enabled
     * (e.g., when the app is automatically suspended): adds it to Visual Blocking and Active
     * Word Blocking without a 48-hour auto-release timer, and removes any pending quarantine
     * entry so it will never be automatically removed from those features.
     */
    @Synchronized
    fun confirmQuarantine(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isEnabled(context)) return false
        if (packageName == context.packageName) return false

        val entries = getEntries(context).toMutableList()
        val existingPending = entries.firstOrNull { it.packageName == packageName }
        if (entries.removeAll { it.packageName == packageName }) {
            saveEntries(context, entries)
        }

        val addedToVisual = addToVisualBlocking(context, packageName)
        val addedToBlockedWords = addToBlockedWords(context, packageName)
        recordHistory(
            context = context,
            packageName = packageName,
            status = QuarantineStatus.CONFIRMED,
            startedAtMs = existingPending?.startedAtMs ?: nowMs,
            updatedAtMs = nowMs,
            expiresAtMs = null
        )
        Timber.d(
            "Quarantine: confirmed $packageName from automatic suspension " +
                "(visual=$addedToVisual, words=$addedToBlockedWords)"
        )
        return true
    }

    /**
     * Called when a visual block or word block triggers on [packageName].
     * If the app is currently quarantined, it is confirmed unsafe: it leaves quarantine while
     * remaining in Visual Blocking and Active Word Blocking.
     * Returns true if the app was quarantined and has now been confirmed unsafe.
     */
    @Synchronized
    fun onBlockTriggered(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val entries = getEntries(context).toMutableList()
        val entry = entries.firstOrNull { it.packageName == packageName } ?: return false
        entries.removeAll { it.packageName == packageName }

        saveEntries(context, entries)
        recordHistory(
            context = context,
            packageName = packageName,
            status = QuarantineStatus.CONFIRMED,
            startedAtMs = entry.startedAtMs,
            updatedAtMs = nowMs,
            expiresAtMs = null
        )
        Timber.d("Quarantine: $packageName confirmed unsafe, leaving quarantine and staying protected")
        return true
    }

    /**
     * Releases any quarantined apps whose 48-hour window elapsed without any block, removing them
     * from the blocking features that quarantine added them to.
     * Returns the package names that were released cleanly.
     */
    @Synchronized
    fun expireDueQuarantines(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): List<String> {
        val entries = getEntries(context)
        if (entries.isEmpty()) return emptyList()

        val remaining = mutableListOf<QuarantineEntry>()
        val expired = mutableListOf<QuarantineEntry>()
        var progressChanged = false
        for (entry in entries) {
            val diff = when {
                entry.lastElapsedMs < 0L -> 0L
                nowElapsedMs >= entry.lastElapsedMs -> nowElapsedMs - entry.lastElapsedMs
                else -> nowElapsedMs // Reboot detected: only count uptime since boot
            }
            val updatedAccumulated = entry.accumulatedMs + diff
            if (updatedAccumulated >= QUARANTINE_DURATION_MS) {
                expired.add(entry)
            } else {
                val remainingDuration = (QUARANTINE_DURATION_MS - updatedAccumulated).coerceAtLeast(0L)
                val updatedEntry = entry.copy(
                    expiresAtMs = nowMs + remainingDuration,
                    accumulatedMs = updatedAccumulated,
                    lastElapsedMs = nowElapsedMs
                )
                if (updatedEntry != entry) progressChanged = true
                remaining.add(updatedEntry)
            }
        }
        if (expired.isEmpty()) {
            if (progressChanged) saveEntries(context, remaining)
            return emptyList()
        }

        for (entry in expired) {
            if (entry.addedToVisual) {
                removeFromVisualBlocking(context, entry.packageName)
            }
            if (entry.addedToBlockedWords) {
                removeFromBlockedWords(context, entry.packageName)
            }
            recordHistory(
                context = context,
                packageName = entry.packageName,
                status = QuarantineStatus.RELEASED,
                startedAtMs = entry.startedAtMs,
                updatedAtMs = nowMs,
                expiresAtMs = entry.expiresAtMs
            )
            Timber.d("Quarantine: ${entry.packageName} passed 48h cleanly, removed from features")
        }
        saveEntries(context, remaining)
        return expired.map { it.packageName }
    }

    /**
     * Cleans up a quarantine record when an app is uninstalled.
     */
    @Synchronized
    fun removeQuarantine(context: Context, packageName: String) {
        val entries = getEntries(context).toMutableList()
        val entry = entries.firstOrNull { it.packageName == packageName } ?: return
        entries.removeAll { it.packageName == packageName }
        if (entry.addedToVisual) {
            removeFromVisualBlocking(context, packageName)
        }
        if (entry.addedToBlockedWords) {
            removeFromBlockedWords(context, packageName)
        }
        saveEntries(context, entries)
    }

    private fun addToVisualBlocking(context: Context, packageName: String): Boolean {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES,
            VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        if (packageName in current) return false
        val updated = current.toMutableSet().apply { add(packageName) }
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, updated) }
        return true
    }

    private fun removeFromVisualBlocking(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(
            VisualBlockingSettings.KEY_TARGET_PACKAGES,
            VisualBlockingSettings.DEFAULT_TARGET_PACKAGES
        ) ?: return
        if (packageName !in current) return
        val updated = current.toMutableSet().apply { remove(packageName) }
        prefs.edit { putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, updated) }
    }

    private fun addToBlockedWords(context: Context, packageName: String): Boolean {
        val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet())
            ?: emptySet()
        if (packageName in current) return false
        val updated = current.toMutableSet().apply { add(packageName) }
        prefs.edit { putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, updated) }
        return true
    }

    private fun removeFromBlockedWords(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet())
            ?: return
        if (packageName !in current) return
        val updated = current.toMutableSet().apply { remove(packageName) }
        prefs.edit { putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, updated) }
    }

    fun getHistory(context: Context): List<QuarantineHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY, null)
            ?: return emptyList()
        return parseHistory(raw).sortedByDescending { it.updatedAtMs }
    }

    @Synchronized
    fun clearHistory(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { remove(KEY_HISTORY) }
    }

    private fun recordHistory(
        context: Context,
        packageName: String,
        status: QuarantineStatus,
        startedAtMs: Long,
        updatedAtMs: Long,
        expiresAtMs: Long?
    ) {
        val history = getHistory(context).toMutableList()
        val existing = history.firstOrNull { it.packageName == packageName }
        history.removeAll { it.packageName == packageName }

        val resolvedName = resolveAppName(context, packageName) ?: existing?.appName ?: packageName
        history.add(
            0,
            QuarantineHistoryEntry(
                packageName = packageName,
                appName = resolvedName,
                status = status,
                startedAtMs = existing?.startedAtMs ?: startedAtMs,
                updatedAtMs = updatedAtMs,
                expiresAtMs = expiresAtMs
            )
        )
        val trimmed = if (history.size > MAX_HISTORY_ENTRIES) {
            history.take(MAX_HISTORY_ENTRIES)
        } else {
            history
        }
        saveHistory(context, trimmed)
    }

    private fun resolveAppName(context: Context, packageName: String): String? {
        return runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun saveHistory(context: Context, entries: List<QuarantineHistoryEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject().apply {
                    put("packageName", entry.packageName)
                    put("appName", entry.appName)
                    put("status", entry.status.name)
                    put("startedAtMs", entry.startedAtMs)
                    put("updatedAtMs", entry.updatedAtMs)
                    if (entry.expiresAtMs != null) {
                        put("expiresAtMs", entry.expiresAtMs)
                    }
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_HISTORY, array.toString()) }
    }

    private fun parseHistory(raw: String): List<QuarantineHistoryEntry> {
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<QuarantineHistoryEntry>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val pkg = obj.optString("packageName").trim()
                if (pkg.isEmpty()) continue
                val statusName = obj.optString("status").trim()
                val status = runCatching { QuarantineStatus.valueOf(statusName) }.getOrNull() ?: continue
                val appName = obj.optString("appName").trim().ifEmpty { pkg }
                val startedAt = obj.optLong("startedAtMs", 0L)
                val updatedAt = obj.optLong("updatedAtMs", startedAt)
                val expiresAt = if (obj.has("expiresAtMs")) obj.optLong("expiresAtMs", 0L).takeIf { it > 0L } else null
                result.add(
                    QuarantineHistoryEntry(
                        packageName = pkg,
                        appName = appName,
                        status = status,
                        startedAtMs = startedAt,
                        updatedAtMs = updatedAt,
                        expiresAtMs = expiresAt
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveEntries(context: Context, entries: List<QuarantineEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject().apply {
                    put("packageName", entry.packageName)
                    put("startedAtMs", entry.startedAtMs)
                    put("expiresAtMs", entry.expiresAtMs)
                    put("addedToVisual", entry.addedToVisual)
                    put("addedToBlockedWords", entry.addedToBlockedWords)
                    put("accumulatedMs", entry.accumulatedMs)
                    put("lastElapsedMs", entry.lastElapsedMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_ENTRIES, array.toString()) }
    }

    private fun parseEntries(raw: String): List<QuarantineEntry> {
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<QuarantineEntry>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val pkg = obj.optString("packageName").trim()
                if (pkg.isEmpty()) continue
                val startedAt = obj.optLong("startedAtMs", 0L)
                val expiresAt = obj.optLong("expiresAtMs", 0L)
                if (expiresAt <= 0L) continue
                result.add(
                    QuarantineEntry(
                        packageName = pkg,
                        startedAtMs = startedAt,
                        expiresAtMs = expiresAt,
                        addedToVisual = obj.optBoolean("addedToVisual", true),
                        addedToBlockedWords = obj.optBoolean("addedToBlockedWords", true),
                        accumulatedMs = obj.optLong("accumulatedMs", 0L).coerceAtLeast(0L),
                        lastElapsedMs = obj.optLong("lastElapsedMs", -1L)
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }
}
