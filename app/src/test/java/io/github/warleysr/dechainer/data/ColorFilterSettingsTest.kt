package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.models.ColorFilterMode
import io.github.warleysr.dechainer.models.ColorFilterScope
import io.github.warleysr.dechainer.models.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ColorFilterSettingsTest {

    private lateinit var prefs: SharedPreferences
    private val instagram = "com.instagram.android"
    private val otherApp = "com.example.other"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit(commit = true) { clear() }
    }

    @Test
    fun globalScheduleAndAlwaysOnAppsCombineWithOrLogic() {
        // 23:00-06:00 whole device + Instagram always-on
        prefs.edit(commit = true) {
            putBoolean(ColorFilterSettings.KEY_ENABLED, true)
            putStringSet(ColorFilterSettings.KEY_MODES, ColorFilterSettings.encodeModes(setOf(ColorFilterMode.GRAYSCALE)))
            putString(
                ColorFilterSettings.windowsKey(ColorFilterMode.GRAYSCALE),
                AppTimeWindows.encode(listOf(TimeWindow(23 * 60, 6 * 60)))
            )
            putString(ColorFilterSettings.scopeKey(ColorFilterMode.GRAYSCALE), ColorFilterScope.DEVICE.name)
            putStringSet(ColorFilterSettings.alwaysOnAppsKey(ColorFilterMode.GRAYSCALE), setOf(instagram))
        }

        // Daytime (14:00): only Instagram gets grayscale
        assertEquals(setOf(ColorFilterMode.GRAYSCALE), ColorFilterSettings.modesToApply(prefs, instagram, 14 * 60))
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, otherApp, 14 * 60))
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, null, 14 * 60))

        // Overlap (23:30): exiting Instagram leaves grayscale ON because schedule is active
        assertEquals(setOf(ColorFilterMode.GRAYSCALE), ColorFilterSettings.modesToApply(prefs, instagram, 23 * 60 + 30))
        assertEquals(setOf(ColorFilterMode.GRAYSCALE), ColorFilterSettings.modesToApply(prefs, otherApp, 23 * 60 + 30))

        // Schedule end (06:00): staying in Instagram keeps grayscale ON until exit
        assertEquals(setOf(ColorFilterMode.GRAYSCALE), ColorFilterSettings.modesToApply(prefs, instagram, 6 * 60))
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, otherApp, 6 * 60))
    }

    @Test
    fun alwaysOnAppsWorkWithoutAnyScheduledWindows() {
        prefs.edit(commit = true) {
            putBoolean(ColorFilterSettings.KEY_ENABLED, true)
            putStringSet(ColorFilterSettings.KEY_MODES, ColorFilterSettings.encodeModes(setOf(ColorFilterMode.GRAYSCALE)))
            putStringSet(ColorFilterSettings.alwaysOnAppsKey(ColorFilterMode.GRAYSCALE), setOf(instagram))
        }

        assertEquals(setOf(ColorFilterMode.GRAYSCALE), ColorFilterSettings.modesToApply(prefs, instagram, 12 * 60))
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, otherApp, 12 * 60))
        assertTrue(ColorFilterSettings.dependsOnForegroundApp(prefs))
    }

    @Test
    fun dependsOnForegroundAppIsTrueForDeviceScopeWithAlwaysOnApps() {
        prefs.edit(commit = true) {
            putBoolean(ColorFilterSettings.KEY_ENABLED, true)
            putStringSet(ColorFilterSettings.KEY_MODES, ColorFilterSettings.encodeModes(setOf(ColorFilterMode.GRAYSCALE)))
            putString(ColorFilterSettings.scopeKey(ColorFilterMode.GRAYSCALE), ColorFilterScope.DEVICE.name)
        }
        assertFalse(ColorFilterSettings.dependsOnForegroundApp(prefs))

        prefs.edit(commit = true) {
            putStringSet(ColorFilterSettings.alwaysOnAppsKey(ColorFilterMode.GRAYSCALE), setOf(instagram))
        }
        assertTrue(ColorFilterSettings.dependsOnForegroundApp(prefs))
    }

    @Test
    fun alwaysOnAppsRespectDisabledFlagAndModeSelection() {
        prefs.edit(commit = true) {
            putBoolean(ColorFilterSettings.KEY_ENABLED, false)
            putStringSet(ColorFilterSettings.KEY_MODES, ColorFilterSettings.encodeModes(setOf(ColorFilterMode.GRAYSCALE)))
            putStringSet(ColorFilterSettings.alwaysOnAppsKey(ColorFilterMode.GRAYSCALE), setOf(instagram))
        }
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, instagram, 12 * 60))
        assertFalse(ColorFilterSettings.dependsOnForegroundApp(prefs))

        prefs.edit(commit = true) {
            putBoolean(ColorFilterSettings.KEY_ENABLED, true)
            putStringSet(ColorFilterSettings.KEY_MODES, emptySet())
        }
        assertEquals(emptySet<ColorFilterMode>(), ColorFilterSettings.modesToApply(prefs, instagram, 12 * 60))
        assertFalse(ColorFilterSettings.dependsOnForegroundApp(prefs))
    }

    @Test
    fun isLooseningAlwaysOnDetectsRemovalsOnly() {
        val initial = setOf("a", "b")
        assertFalse(ColorFilterSettings.isLooseningAlwaysOn(initial, setOf("a", "b")))
        assertFalse(ColorFilterSettings.isLooseningAlwaysOn(initial, setOf("a", "b", "c")))
        assertTrue(ColorFilterSettings.isLooseningAlwaysOn(initial, setOf("a")))
        assertTrue(ColorFilterSettings.isLooseningAlwaysOn(initial, emptySet()))
    }
}
