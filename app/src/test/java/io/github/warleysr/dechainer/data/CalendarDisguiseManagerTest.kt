package io.github.warleysr.dechainer.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CalendarDisguiseManagerTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("calendar_disguise_prefs", Context.MODE_PRIVATE).edit { clear() }
    }

    private fun componentState(alias: String): Int =
        context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, alias))

    private val allAliases = listOf(
        CalendarDisguiseManager.DEFAULT_ALIAS,
        CalendarDisguiseManager.CALENDAR_EN_ALIAS,
        CalendarDisguiseManager.CALENDAR_PT_ALIAS,
        CalendarDisguiseManager.CALENDAR_ES_ALIAS,
        CalendarDisguiseManager.CALENDAR_FR_ALIAS,
        CalendarDisguiseManager.CALENDAR_DE_ALIAS,
        CalendarDisguiseManager.CALENDAR_AR_ALIAS
    )

    private fun assertOnlyEnabled(expectedAlias: String) {
        for (alias in allAliases) {
            val expectedState = if (alias == expectedAlias) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            assertEquals("Unexpected state for $alias", expectedState, componentState(alias))
        }
    }

    @Test
    fun `disguise is disabled by default`() {
        assertFalse(CalendarDisguiseManager.isEnabled(context))
    }

    @Test
    fun `enabling disguise with English locale activates Calendar EN alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "en")

        assertTrue(CalendarDisguiseManager.isEnabled(context))
        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_EN_ALIAS)
    }

    @Test
    fun `enabling disguise with Portuguese locale activates Calendar PT alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "pt-BR")

        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_PT_ALIAS)
    }

    @Test
    fun `enabling disguise with Spanish locale activates Calendar ES alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "es-MX")

        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_ES_ALIAS)
    }

    @Test
    fun `enabling disguise with French locale activates Calendar FR alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "fr-CA")

        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_FR_ALIAS)
    }

    @Test
    fun `enabling disguise with German locale activates Calendar DE alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "de-AT")

        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_DE_ALIAS)
    }

    @Test
    fun `enabling disguise with Arabic locale activates Calendar AR alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "ar")

        assertOnlyEnabled(CalendarDisguiseManager.CALENDAR_AR_ALIAS)
    }

    @Test
    fun `disabling disguise restores Default launcher alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "pt")
        CalendarDisguiseManager.setEnabled(context, false)

        assertFalse(CalendarDisguiseManager.isEnabled(context))
        assertOnlyEnabled(CalendarDisguiseManager.DEFAULT_ALIAS)
    }
}
