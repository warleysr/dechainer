package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeSettingsTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(ThemeSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        ThemeSettings.resetForTest()
    }

    @Test
    fun defaultsToSystemModeDefaultPresetAndNoPureBlack() {
        val loaded = ThemeSettings.load(context)
        loaded.mode shouldBe ThemeMode.SYSTEM
        loaded.preset shouldBe AppThemePreset.DEFAULT
        loaded.pureBlack shouldBe false
    }

    @Test
    fun persistsModePresetAndPureBlackAcrossReloads() {
        ThemeSettings.setMode(context, ThemeMode.DARK)
        ThemeSettings.setPreset(context, AppThemePreset.LIQUID_GLASS)
        ThemeSettings.setPureBlack(context, true)

        ThemeSettings.config.value shouldBe ThemeConfig(
            mode = ThemeMode.DARK,
            preset = AppThemePreset.LIQUID_GLASS,
            pureBlack = true
        )

        ThemeSettings.resetForTest()
        val reloaded = ThemeSettings.load(context)
        reloaded shouldBe ThemeConfig(
            mode = ThemeMode.DARK,
            preset = AppThemePreset.LIQUID_GLASS,
            pureBlack = true
        )
    }

    @Test
    fun supportsMaterialYouOnAndroid12Plus() {
        ThemeSettings.isDynamicColorSupported() shouldBe true
        ThemeSettings.setPreset(context, AppThemePreset.MATERIAL_YOU)
        ThemeSettings.config.value.preset shouldBe AppThemePreset.MATERIAL_YOU
    }

    @Test
    @Config(sdk = [30])
    fun fallsBackToDefaultWhenMaterialYouUnsupportedOnAndroid11() {
        ThemeSettings.isDynamicColorSupported() shouldBe false
        ThemeSettings.setPreset(context, AppThemePreset.MATERIAL_YOU)
        ThemeSettings.config.value.preset shouldBe AppThemePreset.DEFAULT
    }
}
