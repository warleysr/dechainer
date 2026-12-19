package io.github.warleysr.dechainer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.SessionLimitConfig
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek

/**
 * Per-app session limits live in two preference files: [PREFS_NAME] holds a single daily
 * [SessionLimitConfig] JSON object per package, while [WEEKLY_PREFS_NAME] holds a JSON array of
 * 7 configs (one per [DayOfWeek]) for apps with per-weekday settings. A package is in at most one
 * of the two.
 */
object AppSessionLimits {
    const val PREFS_NAME = "app_session_limits"
    const val WEEKLY_PREFS_NAME = "app_weekly_session_limits"

    fun read(daily: SharedPreferences, weekly: SharedPreferences, packageName: String): SessionLimit {
        decodeWeekly(weekly.getString(packageName, null))?.let { return SessionLimit.perDay(it) }
        val rawDaily = daily.getString(packageName, null)
        return SessionLimit(daily = decodeConfig(rawDaily) ?: SessionLimitConfig.NONE)
    }

    fun readAll(daily: SharedPreferences, weekly: SharedPreferences): Map<String, SessionLimit> {
        val result = mutableMapOf<String, SessionLimit>()
        daily.all.forEach { (pkg, value) ->
            decodeConfig(value as? String)?.takeIf { it.isSet }?.let {
                result[pkg] = SessionLimit(daily = it)
            }
        }
        weekly.all.forEach { (pkg, value) ->
            decodeWeekly(value as? String)?.let {
                result[pkg] = SessionLimit.perDay(it)
            }
        }
        return result.filterValues { it.isSet }
    }

    fun write(daily: SharedPreferences, weekly: SharedPreferences, packageName: String, limit: SessionLimit) {
        val perDay = limit.weekly?.takeIf { limit.isSet }
        // Clear the other file first so the service never sees the package in both at once.
        if (perDay != null) {
            daily.edit { remove(packageName) }
            weekly.edit { putString(packageName, encodeWeekly(perDay).toString()) }
        } else {
            weekly.edit { remove(packageName) }
            daily.edit {
                if (limit.daily.isSet) {
                    putString(packageName, encodeConfig(limit.daily).toString())
                } else {
                    remove(packageName)
                }
            }
        }
    }

    fun encodeConfig(config: SessionLimitConfig): JSONObject = JSONObject().apply {
        put("m", config.maxMinutes)
        put("c", config.cooldownMinutes)
    }

    fun decodeConfig(json: String?): SessionLimitConfig? {
        if (json.isNullOrEmpty()) return null
        return try {
            decodeConfig(JSONObject(json))
        } catch (_: Exception) {
            null
        }
    }

    fun decodeConfig(obj: JSONObject): SessionLimitConfig =
        SessionLimitConfig(
            maxMinutes = obj.optInt("m", 0).coerceAtLeast(0),
            cooldownMinutes = obj.optInt("c", 0).coerceAtLeast(0)
        )

    fun encodeWeekly(configs: List<SessionLimitConfig>): JSONArray {
        val array = JSONArray()
        configs.forEach { array.put(encodeConfig(it)) }
        return array
    }

    fun decodeWeekly(json: String?): List<SessionLimitConfig>? {
        if (json.isNullOrEmpty()) return null
        return try {
            decodeWeekly(JSONArray(json))
        } catch (_: Exception) {
            null
        }
    }

    fun decodeWeekly(array: JSONArray): List<SessionLimitConfig>? {
        if (array.length() != DayOfWeek.entries.size) return null
        return (0 until array.length()).map { i ->
            decodeConfig(array.getJSONObject(i))
        }
    }
}
