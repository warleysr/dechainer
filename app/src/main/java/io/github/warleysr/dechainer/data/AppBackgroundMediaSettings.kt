package io.github.warleysr.dechainer.data

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Per-app opt-in flag controlling whether active local background media playback
 * (detected via MediaSessionManager) counts toward time limits and stops on limit/window expiry.
 * Disabled by default for every app.
 */
object AppBackgroundMediaSettings {
    const val PREFS_NAME = "app_background_media"

    fun isEnabled(prefs: SharedPreferences, packageName: String): Boolean =
        prefs.getBoolean(packageName, false)

    fun setEnabled(prefs: SharedPreferences, packageName: String, enabled: Boolean) {
        prefs.edit {
            if (enabled) putBoolean(packageName, true) else remove(packageName)
        }
    }

    fun readAll(prefs: SharedPreferences): Set<String> =
        prefs.all.mapNotNull { (pkg, value) ->
            if (value == true) pkg else null
        }.toSet()
}
