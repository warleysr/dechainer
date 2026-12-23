package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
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

    const val QUARANTINE_DURATION_MS = 48L * 60L * 60L * 1000L

    data class QuarantineEntry(
        val packageName: String,
        val startedAtMs: Long,
        val expiresAtMs: Long,
        val addedToVisual: Boolean,
        val addedToBlockedWords: Boolean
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
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isEnabled(context)) return false
        if (packageName == context.packageName) return false
        if (!isEligible(info, isLocalGame(context, packageName))) return false
        return startQuarantine(context, packageName, nowMs)
    }

    @Synchronized
    fun startQuarantine(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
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
                addedToBlockedWords = addedToBlockedWords
            )
        )
        saveEntries(context, entries)
        Timber.d("Quarantine: added $packageName (visual=$addedToVisual, words=$addedToBlockedWords)")
        return true
    }

    /**
     * Called when a visual block or word block triggers on [packageName].
     * If the app is currently quarantined, it is confirmed unsafe: it leaves quarantine while
     * remaining in Visual Blocking and Active Word Blocking.
     * Returns true if the app was quarantined and has now been confirmed unsafe.
     */
    @Synchronized
    fun onBlockTriggered(context: Context, packageName: String): Boolean {
        val entries = getEntries(context).toMutableList()
        val removed = entries.removeAll { it.packageName == packageName }
        if (!removed) return false

        saveEntries(context, entries)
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
        nowMs: Long = System.currentTimeMillis()
    ): List<String> {
        val entries = getEntries(context)
        if (entries.isEmpty()) return emptyList()

        val remaining = mutableListOf<QuarantineEntry>()
        val expired = mutableListOf<QuarantineEntry>()
        for (entry in entries) {
            if (nowMs >= entry.expiresAtMs) {
                expired.add(entry)
            } else {
                remaining.add(entry)
            }
        }
        if (expired.isEmpty()) return emptyList()

        for (entry in expired) {
            if (entry.addedToVisual) {
                removeFromVisualBlocking(context, entry.packageName)
            }
            if (entry.addedToBlockedWords) {
                removeFromBlockedWords(context, entry.packageName)
            }
            Timber.d("Quarantine: $entry.packageName passed 48h cleanly, removed from features")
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
                        addedToBlockedWords = obj.optBoolean("addedToBlockedWords", true)
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }
}
