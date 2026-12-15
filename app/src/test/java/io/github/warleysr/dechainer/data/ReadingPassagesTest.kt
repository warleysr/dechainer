package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.security.SecurityManager
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReadingPassagesTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("security_prefs", Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun `all built-in languages have identical passage counts and non-blank entries`() {
        val sources = listOf(
            SecurityManager.ReadingSource.BIBLE,
            SecurityManager.ReadingSource.QURAN,
            SecurityManager.ReadingSource.QUOTES
        )
        val fullLanguages = listOf(
            SecurityManager.ReadingLanguage.ENGLISH,
            SecurityManager.ReadingLanguage.PORTUGUESE,
            SecurityManager.ReadingLanguage.SPANISH,
            SecurityManager.ReadingLanguage.FRENCH,
            SecurityManager.ReadingLanguage.GERMAN
        )

        for (source in sources) {
            val expectedCount = ReadingLibrary.availableCount(context, source)
            assertEquals("Expected 20 passages for $source", 20, expectedCount)

            for (language in fullLanguages) {
                val list = ReadingLibrary.passages(context, source, language)
                assertEquals("Count mismatch for $source in $language", expectedCount, list.size)
                list.forEachIndexed { idx, passage ->
                    assertTrue("Blank text at $source/$language[$idx]", passage.text.isNotBlank())
                    assertTrue("Blank source at $source/$language[$idx]", passage.source.isNotBlank())
                }
            }
        }

        val quranArabic = ReadingLibrary.passages(
            context,
            SecurityManager.ReadingSource.QURAN,
            SecurityManager.ReadingLanguage.ARABIC
        )
        assertEquals(20, quranArabic.size)
        quranArabic.forEachIndexed { idx, passage ->
            assertTrue("Blank Arabic Quran text at [$idx]", passage.text.isNotBlank())
            assertTrue("Blank Arabic Quran source at [$idx]", passage.source.isNotBlank())
        }
    }

    @Test
    fun `getReadingLanguage defaults from device locale for supported languages`() {
        val original = Locale.getDefault()
        try {
            val cases = mapOf(
                "en" to SecurityManager.ReadingLanguage.ENGLISH,
                "pt" to SecurityManager.ReadingLanguage.PORTUGUESE,
                "es" to SecurityManager.ReadingLanguage.SPANISH,
                "fr" to SecurityManager.ReadingLanguage.FRENCH,
                "de" to SecurityManager.ReadingLanguage.GERMAN,
                "ar" to SecurityManager.ReadingLanguage.ARABIC,
                "ja" to SecurityManager.ReadingLanguage.ENGLISH
            )
            for ((langTag, expected) in cases) {
                Locale.setDefault(Locale.forLanguageTag(langTag))
                assertEquals(
                    "Default reading language for $langTag",
                    expected,
                    SecurityManager.getReadingLanguage(context)
                )
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `readingLanguageFor preserves es fr de on all sources and clamps Arabic on non-Quran`() {
        val latinLanguages = listOf(
            SecurityManager.ReadingLanguage.ENGLISH,
            SecurityManager.ReadingLanguage.PORTUGUESE,
            SecurityManager.ReadingLanguage.SPANISH,
            SecurityManager.ReadingLanguage.FRENCH,
            SecurityManager.ReadingLanguage.GERMAN
        )
        for (source in SecurityManager.ReadingSource.entries) {
            for (lang in latinLanguages) {
                assertEquals(lang, SecurityManager.readingLanguageFor(source, lang))
            }
        }
        assertEquals(
            SecurityManager.ReadingLanguage.ARABIC,
            SecurityManager.readingLanguageFor(
                SecurityManager.ReadingSource.QURAN,
                SecurityManager.ReadingLanguage.ARABIC
            )
        )
        assertEquals(
            SecurityManager.ReadingLanguage.ENGLISH,
            SecurityManager.readingLanguageFor(
                SecurityManager.ReadingSource.BIBLE,
                SecurityManager.ReadingLanguage.ARABIC
            )
        )
        assertEquals(
            SecurityManager.ReadingLanguage.ENGLISH,
            SecurityManager.readingLanguageFor(
                SecurityManager.ReadingSource.QUOTES,
                SecurityManager.ReadingLanguage.ARABIC
            )
        )
    }
}
