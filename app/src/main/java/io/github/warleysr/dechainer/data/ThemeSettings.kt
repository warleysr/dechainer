package io.github.warleysr.dechainer.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class AppThemePreset(val id: String) {
    DEFAULT("default"),
    MATERIAL_YOU("material_you"),
    LIQUID_GLASS("liquid_glass"),
    SLATE("slate"),
    TERRACOTTA("terracotta");

    companion object {
        fun fromId(id: String?): AppThemePreset = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

data class ThemeConfig(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val preset: AppThemePreset = AppThemePreset.DEFAULT,
    val pureBlack: Boolean = false
)

object ThemeSettings {
    const val PREFS_NAME = "theme_settings_prefs"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_PRESET = "theme_preset"
    private const val KEY_PURE_BLACK = "pure_black"

    private val _config = MutableStateFlow(ThemeConfig())
    val config: StateFlow<ThemeConfig> = _config.asStateFlow()

    @Volatile
    private var loaded = false

    fun isDynamicColorSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun load(context: Context): ThemeConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawPreset = AppThemePreset.fromId(prefs.getString(KEY_PRESET, AppThemePreset.DEFAULT.id))
        val effectivePreset = if (rawPreset == AppThemePreset.MATERIAL_YOU && !isDynamicColorSupported()) {
            AppThemePreset.DEFAULT
        } else {
            rawPreset
        }
        val loadedConfig = ThemeConfig(
            mode = ThemeMode.fromId(prefs.getString(KEY_MODE, ThemeMode.SYSTEM.id)),
            preset = effectivePreset,
            pureBlack = prefs.getBoolean(KEY_PURE_BLACK, false)
        )
        _config.value = loadedConfig
        loaded = true
        return loadedConfig
    }

    fun ensureLoaded(context: Context): ThemeConfig {
        return if (loaded) _config.value else load(context)
    }

    fun setMode(context: Context, mode: ThemeMode) {
        val updated = ensureLoaded(context).copy(mode = mode)
        save(context, updated)
    }

    fun setPreset(context: Context, preset: AppThemePreset) {
        val effectivePreset = if (preset == AppThemePreset.MATERIAL_YOU && !isDynamicColorSupported()) {
            AppThemePreset.DEFAULT
        } else {
            preset
        }
        val updated = ensureLoaded(context).copy(preset = effectivePreset)
        save(context, updated)
    }

    fun setPureBlack(context: Context, pureBlack: Boolean) {
        val updated = ensureLoaded(context).copy(pureBlack = pureBlack)
        save(context, updated)
    }

    private fun save(context: Context, config: ThemeConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, config.mode.id)
            .putString(KEY_PRESET, config.preset.id)
            .putBoolean(KEY_PURE_BLACK, config.pureBlack)
            .apply()
        _config.value = config
        loaded = true
    }

    /** Test helper to reset cached in-memory state between Robolectric tests. */
    internal fun resetForTest() {
        loaded = false
        _config.value = ThemeConfig()
    }
}
