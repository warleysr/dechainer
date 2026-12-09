package io.github.warleysr.dechainer.utils

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DurationStringsTest {

    private fun inLocale(tag: String): Context {
        val base: Context = ApplicationProvider.getApplicationContext()
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return base.createConfigurationContext(config)
    }

    @Test
    fun `English keeps its existing unit labels`() {
        val c = inLocale("en")
        assertEquals("1h 30min", c.getString(R.string.time_hours_minutes, 1, 30))
        assertEquals("1h 30m", c.getString(R.string.time_hours_minutes_short, 1, 30))
        assertEquals("1h05", c.getString(R.string.time_hours_minutes_compact, 1, 5))
        assertEquals("45m", c.getString(R.string.time_minutes_short, 45))
    }

    @Test
    fun `Arabic uses its own units with Western digits`() {
        val c = inLocale(LocaleUtils.appLocaleTag("ar"))
        assertEquals("1 س 30 د", c.getString(R.string.time_hours_minutes, 1, 30))
        assertEquals("1 س 30 د", c.getString(R.string.time_hours_minutes_short, 1, 30))
        assertEquals("1:05", c.getString(R.string.time_hours_minutes_compact, 1, 5))
        assertEquals("45 د", c.getString(R.string.time_minutes_short, 45))
    }
}
