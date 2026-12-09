package io.github.warleysr.dechainer.data

import io.github.warleysr.dechainer.utils.NsfwContentDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualBlockingCategoryThresholdsTest {

    private val explicit = "FEMALE_GENITALIA_EXPOSED"
    private val covered = "FEMALE_BREAST_COVERED"
    private val global = 0.45f

    @Test
    fun `the explicit, suggestive and exposed body-part classes are selectable, each once`() {
        val selectable = VisualBlockingSettings.SELECTABLE_CATEGORIES
        assertEquals(13, selectable.size)
        assertEquals(selectable.size, selectable.toSet().size)
        assertTrue(NsfwContentDetector.LABELS.containsAll(selectable))
    }

    @Test
    fun `defaults stay explicit only`() {
        assertEquals(VisualBlockingSettings.EXPLICIT_CATEGORIES.toSet(), VisualBlockingSettings.DEFAULT_CATEGORIES)
    }

    @Test
    fun `exposed body parts can be selected`() {
        val saved = setOf("BELLY_EXPOSED", "ARMPITS_EXPOSED", "MALE_BREAST_EXPOSED", "FEET_EXPOSED")
        assertEquals(saved, VisualBlockingSettings.sanitizeCategories(saved))
        assertEquals(
            mapOf("BELLY_EXPOSED" to 0.6f),
            VisualBlockingSettings.parseCategoryThresholds(setOf("BELLY_EXPOSED=0.6"))
        )
    }

    @Test
    fun `faces and covered non-sexual classes are never selected`() {
        assertEquals(setOf(explicit), VisualBlockingSettings.sanitizeCategories(setOf(explicit, "BELLY_COVERED", "FACE_FEMALE")))
        assertEquals(
            VisualBlockingSettings.DEFAULT_CATEGORIES,
            VisualBlockingSettings.sanitizeCategories(setOf("FACE_MALE"))
        )
        assertEquals(
            emptyMap<String, Float>(),
            VisualBlockingSettings.parseCategoryThresholds(setOf("FACE_FEMALE=0.3", "BELLY_COVERED=0.3"))
        )
    }

    @Test
    fun `overrides round-trip and bad entries are dropped`() {
        val overrides = mapOf(explicit to 0.25f, covered to 0.6f)
        val encoded = VisualBlockingSettings.encodeCategoryThresholds(overrides)
        assertEquals(overrides, VisualBlockingSettings.parseCategoryThresholds(encoded))

        val junk = setOf("NOT_A_CATEGORY=0.3", "$explicit=abc", "$covered=1.5", "noequals", "")
        assertEquals(emptyMap<String, Float>(), VisualBlockingSettings.parseCategoryThresholds(junk))
        assertEquals(emptyMap<String, Float>(), VisualBlockingSettings.parseCategoryThresholds(null))
    }

    @Test
    fun `a category without an override uses the global threshold`() {
        assertEquals(global, VisualBlockingSettings.effectiveThreshold(explicit, global, emptyMap()), 0f)
        assertEquals(0.25f, VisualBlockingSettings.effectiveThreshold(explicit, global, mapOf(explicit to 0.25f)), 0f)
    }

    @Test
    fun `a lower override catches what the global threshold would miss`() {
        val scores = mapOf(explicit to 0.30f)
        assertNull(VisualBlockingSettings.highestOverThreshold(scores, setOf(explicit), global, emptyMap()))
        assertEquals(
            explicit to 0.30f,
            VisualBlockingSettings.highestOverThreshold(scores, setOf(explicit), global, mapOf(explicit to 0.25f))
        )
    }

    @Test
    fun `a higher override ignores what the global threshold would block`() {
        val scores = mapOf(covered to 0.50f)
        assertEquals(covered to 0.50f, VisualBlockingSettings.highestOverThreshold(scores, setOf(covered), global, emptyMap()))
        assertNull(VisualBlockingSettings.highestOverThreshold(scores, setOf(covered), global, mapOf(covered to 0.6f)))
    }

    @Test
    fun `disabled categories never block, whatever their score or override`() {
        val scores = mapOf(explicit to 0.99f, covered to 0.10f)
        assertNull(VisualBlockingSettings.highestOverThreshold(scores, setOf(covered), global, mapOf(explicit to 0.01f)))
    }

    @Test
    fun `the score must be strictly above the threshold`() {
        val scores = mapOf(explicit to global)
        assertNull(VisualBlockingSettings.highestOverThreshold(scores, setOf(explicit), global, emptyMap()))
    }

    @Test
    fun `the highest offending category is reported`() {
        val scores = mapOf(explicit to 0.5f, covered to 0.9f)
        assertEquals(covered to 0.9f, VisualBlockingSettings.highestOverThreshold(scores, setOf(explicit, covered), global, emptyMap()))
    }

    @Test
    fun `raising a category's effective threshold is loosening, lowering is not`() {
        val overrides = mapOf(explicit to 0.30f)
        assertTrue(VisualBlockingSettings.isLooserOverride(explicit, 0.50f, global, overrides))
        assertFalse(VisualBlockingSettings.isLooserOverride(explicit, 0.20f, global, overrides))
        assertTrue(VisualBlockingSettings.isLooserOverride(covered, 0.60f, global, overrides))
        assertFalse(VisualBlockingSettings.isLooserOverride(covered, 0.30f, global, overrides))
    }

    @Test
    fun `resetting to global is loosening only when global is higher`() {
        assertTrue(VisualBlockingSettings.isLooserOverride(explicit, null, global, mapOf(explicit to 0.30f)))
        assertFalse(VisualBlockingSettings.isLooserOverride(covered, null, global, mapOf(covered to 0.60f)))
    }
}
