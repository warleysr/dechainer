package io.github.warleysr.dechainer.data

/**
 * Shared source of truth for active blocked-words preferences — read by both
 * [io.github.warleysr.dechainer.viewmodels.BlockedWordsViewModel] and
 * [io.github.warleysr.dechainer.DechainerAccessibilityService].
 */
object BlockedWordsSettings {
    const val PREFS_NAME = "blocked_words_prefs"
    const val KEY_WORDS = "blocked_words"
    const val KEY_TARGET_PACKAGES = "target_packages"

    // Escalation: suspend the app once active word blocking triggers KEY_SUSPEND_BLOCK_COUNT times
    // within KEY_SUSPEND_WINDOW_MINUTES, for KEY_SUSPEND_DURATION_MINUTES. Off by default.
    const val KEY_SUSPEND_ENABLED = "active_word_suspend_enabled"
    const val KEY_SUSPEND_BLOCK_COUNT = "active_word_suspend_block_count"
    const val KEY_SUSPEND_WINDOW_MINUTES = "active_word_suspend_window_minutes"
    const val KEY_SUSPEND_DURATION_MINUTES = "active_word_suspend_duration_minutes"

    const val DEFAULT_SUSPEND_BLOCK_COUNT = 3
    const val DEFAULT_SUSPEND_WINDOW_MINUTES = 15
    const val DEFAULT_SUSPEND_DURATION_MINUTES = 15
}
