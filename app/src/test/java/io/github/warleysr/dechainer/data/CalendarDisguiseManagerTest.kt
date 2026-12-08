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

    @Test
    fun `disguise is disabled by default`() {
        assertFalse(CalendarDisguiseManager.isEnabled(context))
    }

    @Test
    fun `enabling disguise with English locale activates Calendar EN alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "en")

        assertTrue(CalendarDisguiseManager.isEnabled(context))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            componentState(CalendarDisguiseManager.CALENDAR_EN_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_PT_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_AR_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.DEFAULT_ALIAS)
        )
    }

    @Test
    fun `enabling disguise with Portuguese locale activates Calendar PT alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "pt-BR")

        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            componentState(CalendarDisguiseManager.CALENDAR_PT_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_EN_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_AR_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.DEFAULT_ALIAS)
        )
    }

    @Test
    fun `enabling disguise with Arabic locale activates Calendar AR alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "ar")

        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            componentState(CalendarDisguiseManager.CALENDAR_AR_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_EN_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_PT_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.DEFAULT_ALIAS)
        )
    }

    @Test
    fun `disabling disguise restores Default launcher alias`() {
        CalendarDisguiseManager.setEnabled(context, true)
        CalendarDisguiseManager.syncLauncherAlias(context, "pt")
        CalendarDisguiseManager.setEnabled(context, false)

        assertFalse(CalendarDisguiseManager.isEnabled(context))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            componentState(CalendarDisguiseManager.DEFAULT_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_EN_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_PT_ALIAS)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            componentState(CalendarDisguiseManager.CALENDAR_AR_ALIAS)
        )
    }
}
