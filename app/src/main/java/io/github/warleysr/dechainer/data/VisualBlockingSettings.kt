package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import io.github.warleysr.dechainer.utils.NsfwContentDetector

/**
 * Shared source of truth for the "Visual blocking" (NSFW / Nudity image monitoring) preferences —
 * read by both the settings screen (writer) and [io.github.warleysr.dechainer.DechainerAccessibilityService]
 * (reader), so the keys and defaults can't drift between the two.
 */
object VisualBlockingSettings {
    const val PREFS_NAME = "visual_blocking_prefs"
    const val KEY_ENABLED = "enabled"
    const val KEY_TARGET_PACKAGES = "target_packages"
    const val KEY_CATEGORIES = "categories"
    const val KEY_THRESHOLD = "threshold"

    // Rescans while a monitored app shows a video or a floating player, which often change without
    // any accessibility event. Stored in milliseconds (0 turns it off).
    const val KEY_RESCAN_MS = "rescan_ms"
    // Legacy key (seconds); migrated transparently on read when KEY_RESCAN_MS is absent.
    const val KEY_RESCAN_SECONDS = "rescan_seconds"
    const val DEFAULT_RESCAN_MS = 1000
    const val MIN_RESCAN_MS = 250
    const val MAX_RESCAN_MS = 60_000

    fun getRescanMs(prefs: SharedPreferences): Int {
        if (prefs.contains(KEY_RESCAN_MS)) {
            return sanitizeRescanMs(prefs.getInt(KEY_RESCAN_MS, DEFAULT_RESCAN_MS))
        }
        if (prefs.contains(KEY_RESCAN_SECONDS)) {
            val legacySeconds = prefs.getInt(KEY_RESCAN_SECONDS, DEFAULT_RESCAN_MS / 1000)
            return sanitizeRescanMs(legacySeconds * 1000)
        }
        return DEFAULT_RESCAN_MS
    }

    fun sanitizeRescanMs(ms: Int): Int = if (ms <= 0) 0 else ms.coerceIn(MIN_RESCAN_MS, MAX_RESCAN_MS)

    // Per-category threshold overrides, stored as "CATEGORY=0.30" entries. A category without an
    // entry uses KEY_THRESHOLD (the global threshold) as its fallback.
    const val KEY_CATEGORY_THRESHOLDS = "category_thresholds"

    // Escalation: instead of only kicking the user out of the app on every detection, suspend the
    // app entirely once it has been blocked KEY_SUSPEND_BLOCK_COUNT times within
    // KEY_SUSPEND_WINDOW_MINUTES, for KEY_SUSPEND_DURATION_MINUTES. Off by default, so the
    // behaviour without it stays exactly what it was.
    const val KEY_SUSPEND_ENABLED = "suspend_enabled"

    /**
     * Show the category and score behind each block (hidden until tapped) and keep a short log of
     * recent blocks. Off by default; turning it on reveals detail a user may not want in a weak
     * moment, so it counts as loosening. Turning it off clears the history.
     */
    const val KEY_SHOW_TRIGGERS = "show_triggers"
    const val KEY_SUSPEND_BLOCK_COUNT = "suspend_block_count"
    const val KEY_SUSPEND_WINDOW_MINUTES = "suspend_window_minutes"
    const val KEY_SUSPEND_DURATION_MINUTES = "suspend_duration_minutes"

    // When enabled (Android 14+), shows an invisible FLAG_SECURE accessibility overlay while a
    // monitored app is in the foreground so user screenshots/recordings are blocked while
    // takeScreenshotOfWindow still captures the underlying app cleanly. Off by default.
    const val KEY_DISALLOW_SCREENSHOTS = "disallow_screenshots"

    fun isDisallowScreenshotsSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    val DEFAULT_TARGET_PACKAGES: Set<String> = setOf("com.reddit.frontpage")

    const val DEFAULT_THRESHOLD = 0.45f
    const val DEFAULT_SUSPEND_BLOCK_COUNT = 5
    const val DEFAULT_SUSPEND_WINDOW_MINUTES = 15
    const val DEFAULT_SUSPEND_DURATION_MINUTES = 30

    val EXPLICIT_CATEGORIES: List<String> = listOf(
        "FEMALE_GENITALIA_EXPOSED",
        "MALE_GENITALIA_EXPOSED",
        "ANUS_EXPOSED",
        "FEMALE_BREAST_EXPOSED",
        "BUTTOCKS_EXPOSED"
    )

    val DEFAULT_CATEGORIES: Set<String> = EXPLICIT_CATEGORIES.toSet()

    // Covered / suggestive (swimwear, lingerie, underwear).
    val SUGGESTIVE_CATEGORIES: List<String> = listOf(
        "FEMALE_BREAST_COVERED",
        "BUTTOCKS_COVERED",
        "FEMALE_GENITALIA_COVERED",
        "ANUS_COVERED"
    )

    // Exposed body parts that aren't sexual on their own, for stricter personal standards.
    val BODY_PART_CATEGORIES: List<String> = listOf(
        "BELLY_EXPOSED",
        "ARMPITS_EXPOSED",
        "MALE_BREAST_EXPOSED",
        "FEET_EXPOSED"
    )

    // In the groups the settings screen shows. The model's other classes (faces, and covered belly,
    // armpits and feet) are left out: they match ordinary photos of people.
    val SELECTABLE_CATEGORIES: List<String> = EXPLICIT_CATEGORIES + SUGGESTIVE_CATEGORIES + BODY_PART_CATEGORIES

    /** Reads stored overrides, dropping unknown categories and unparsable or out-of-range values. */
    fun parseCategoryThresholds(saved: Set<String>?): Map<String, Float> =
        saved.orEmpty().mapNotNull { entry ->
            val category = entry.substringBefore('=', "")
            val value = entry.substringAfter('=', "").toFloatOrNull()
            if (category in SELECTABLE_CATEGORIES && value != null && value in 0f..1f) category to value else null
        }.toMap()

    fun encodeCategoryThresholds(thresholds: Map<String, Float>): Set<String> =
        thresholds.mapTo(mutableSetOf()) { (category, value) -> "$category=$value" }

    fun effectiveThreshold(category: String, global: Float, overrides: Map<String, Float>): Float =
        overrides[category] ?: global

    /**
     * The enabled category with the highest score above its effective threshold (its override, or the
     * global threshold), paired with that score; null when nothing should block.
     */
    fun highestOverThreshold(
        scores: Map<String, Float>,
        enabled: Set<String>,
        global: Float,
        overrides: Map<String, Float>
    ): Pair<String, Float>? = enabled
        .mapNotNull { category -> scores[category]?.let { category to it } }
        .filter { (category, score) -> score > effectiveThreshold(category, global, overrides) }
        .maxByOrNull { it.second }

    /**
     * Whether changing [category]'s override from what's stored to [newOverride] (null = use the
     * global threshold) loosens protection, i.e. raises its effective threshold.
     */
    fun isLooserOverride(category: String, newOverride: Float?, global: Float, overrides: Map<String, Float>): Boolean =
        (newOverride ?: global) > effectiveThreshold(category, global, overrides)

    /**
     * Sanitizes and migrates categories: converts legacy GantMan categories ("porn", "hentai", "sexy", "drawings")
     * to the corresponding NudeNet v3 categories, and ensures valid selections.
     */
    fun sanitizeCategories(saved: Set<String>?): Set<String> {
        if (saved.isNullOrEmpty()) return DEFAULT_CATEGORIES

        val hasLegacyExplicit = "porn" in saved || "hentai" in saved
        val hasLegacySuggestive = "sexy" in saved

        if (hasLegacyExplicit || hasLegacySuggestive) {
            val migrated = mutableSetOf<String>()
            if (hasLegacyExplicit) {
                migrated.addAll(DEFAULT_CATEGORIES)
            }
            if (hasLegacySuggestive) {
                migrated.add("FEMALE_BREAST_COVERED")
                migrated.add("BUTTOCKS_COVERED")
                migrated.add("FEMALE_GENITALIA_COVERED")
            }
            return migrated
        }

        val valid = saved.filter { it in SELECTABLE_CATEGORIES }.toSet()
        return if (valid.isEmpty()) DEFAULT_CATEGORIES else valid
    }

    /** Whether Visual Blocking is currently enabled in shared preferences. */
    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    /** Turning the rescan off, or making it less frequent, weakens protection. */
    fun isLooserRescan(new: Int, current: Int): Boolean =
        current != 0 && (new == 0 || new > current)
}
