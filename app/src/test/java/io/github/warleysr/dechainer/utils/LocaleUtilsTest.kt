package io.github.warleysr.dechainer.utils

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LocaleUtilsTest {

    @Test
    fun `Arabic picked in the app formats numbers with Western digits`() {
        val tag = LocaleUtils.appLocaleTag("ar")
        assertEquals("ar", Locale.forLanguageTag(tag).language)
        assertEquals("12", String.format(Locale.forLanguageTag(tag), "%d", 12))
    }

    @Test
    fun `other languages are passed through`() {
        assertEquals("en", LocaleUtils.appLocaleTag("en"))
        assertEquals("pt", LocaleUtils.appLocaleTag("pt"))
        assertEquals("es", LocaleUtils.appLocaleTag("es"))
        assertEquals("fr", LocaleUtils.appLocaleTag("fr"))
        assertEquals("de", LocaleUtils.appLocaleTag("de"))
        assertEquals("si", LocaleUtils.appLocaleTag("si"))
    }

    @Test
    fun `only Arabic saved without a numbering system is moved to Western digits`() {
        assertEquals(true, LocaleUtils.needsWesternDigits("ar"))
        assertEquals(true, LocaleUtils.needsWesternDigits("ar-EG"))
        assertEquals(false, LocaleUtils.needsWesternDigits("ar-u-nu-latn"))
        assertEquals(false, LocaleUtils.needsWesternDigits(""))
        assertEquals(false, LocaleUtils.needsWesternDigits("en"))
        assertEquals(false, LocaleUtils.needsWesternDigits("es"))
        assertEquals(false, LocaleUtils.needsWesternDigits("fr"))
        assertEquals(false, LocaleUtils.needsWesternDigits("de"))
        assertEquals(false, LocaleUtils.needsWesternDigits("si"))
        assertEquals(false, LocaleUtils.needsWesternDigits("arc"))
    }

    @Test
    fun `typed Arabic-Indic and Persian digits become Western`() {
        assertEquals("1234567890", "١٢٣٤٥٦٧٨٩٠".westernDigits())
        assertEquals("1234567890", "۱۲۳۴۵۶۷۸۹۰".westernDigits())
        assertEquals("2.5", "٢٫٥".westernDigits())
        assertEquals("12 abc", "12 abc".westernDigits())
    }
}
