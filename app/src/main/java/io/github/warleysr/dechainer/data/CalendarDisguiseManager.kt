package io.github.warleysr.dechainer.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.warleysr.dechainer.utils.LocaleUtils

object CalendarDisguiseManager {

    private const val PREFS_NAME = "calendar_disguise_prefs"
    private const val KEY_ENABLED = "enabled"

    const val DEFAULT_ALIAS = "io.github.warleysr.dechainer.activities.DefaultLauncherAlias"
    const val CALENDAR_EN_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherEnAlias"
    const val CALENDAR_PT_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherPtAlias"
    const val CALENDAR_ES_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherEsAlias"
    const val CALENDAR_FR_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherFrAlias"
    const val CALENDAR_DE_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherDeAlias"
    const val CALENDAR_AR_ALIAS = "io.github.warleysr.dechainer.activities.CalendarLauncherArAlias"

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putBoolean(KEY_ENABLED, enabled) }
        syncLauncherAlias(context)
    }

    /**
     * Enables the launcher activity-alias matching the current disguise and language state,
     * and disables the others. Always enables the target alias before disabling the rest so
     * launchers never lose the app entry mid-transition.
     */
    fun syncLauncherAlias(context: Context, languageCode: String = LocaleUtils.getLocale(context)) {
        val enabled = isEnabled(context)
        val activeAlias = when {
            !enabled -> DEFAULT_ALIAS
            languageCode.startsWith("pt", ignoreCase = true) -> CALENDAR_PT_ALIAS
            languageCode.startsWith("es", ignoreCase = true) -> CALENDAR_ES_ALIAS
            languageCode.startsWith("fr", ignoreCase = true) -> CALENDAR_FR_ALIAS
            languageCode.startsWith("de", ignoreCase = true) -> CALENDAR_DE_ALIAS
            languageCode.startsWith("ar", ignoreCase = true) -> CALENDAR_AR_ALIAS
            else -> CALENDAR_EN_ALIAS
        }

        val pm = context.packageManager
        val allAliases = listOf(
            DEFAULT_ALIAS,
            CALENDAR_EN_ALIAS,
            CALENDAR_PT_ALIAS,
            CALENDAR_ES_ALIAS,
            CALENDAR_FR_ALIAS,
            CALENDAR_DE_ALIAS,
            CALENDAR_AR_ALIAS
        )

        setAliasState(pm, ComponentName(context.packageName, activeAlias), enable = true)
        allAliases
            .filter { it != activeAlias }
            .forEach { alias ->
                setAliasState(pm, ComponentName(context.packageName, alias), enable = false)
            }
    }

    private fun setAliasState(pm: PackageManager, component: ComponentName, enable: Boolean) {
        val desired = if (enable) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (pm.getComponentEnabledSetting(component) != desired) {
            pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
        }
    }
}
