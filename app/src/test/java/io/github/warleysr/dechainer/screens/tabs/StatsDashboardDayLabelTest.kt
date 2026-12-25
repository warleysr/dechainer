package io.github.warleysr.dechainer.screens.tabs

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StatsDashboardDayLabelTest {

    @Test
    fun `English and Latin locales return short weekday without trailing dot`() {
        assertEquals("Mon", dayLabel("2026-12-21", Locale.ENGLISH))
        assertEquals("seg", dayLabel("2026-12-21", Locale.forLanguageTag("pt")))
        assertEquals("Mo", dayLabel("2026-12-21", Locale.GERMAN))
    }

    @Test
    fun `Sinhala weekday labels are not truncated mid-grapheme`() {
        val sinhala = Locale.forLanguageTag("si")
        // 2026-12-21 (Mon) through 2026-12-27 (Sun)
        val dates = (21..27).map { "2026-12-$it" }
        dates.forEach { iso ->
            val expected = LocalDate.parse(iso).dayOfWeek
                .getDisplayName(TextStyle.SHORT, sinhala)
                .replace(".", "")
            val actual = dayLabel(iso, sinhala)
            assertEquals(expected, actual)
            assertFalse("Label must not end with trailing ZWJ", actual.endsWith("\u200d"))
        }
    }

    @Test
    fun `Arabic weekday labels remain distinct`() {
        val arabic = Locale.forLanguageTag("ar")
        val wednesday = dayLabel("2026-12-23", arabic)
        val sunday = dayLabel("2026-12-27", arabic)
        assertNotEquals(wednesday, sunday)
        assertEquals(
            DayOfWeek.WEDNESDAY.getDisplayName(TextStyle.SHORT, arabic).replace(".", ""),
            wednesday
        )
    }

    @Test
    fun `invalid date falls back to last two characters`() {
        assertEquals("99", dayLabel("2026-99-99", Locale.ENGLISH))
    }
}
