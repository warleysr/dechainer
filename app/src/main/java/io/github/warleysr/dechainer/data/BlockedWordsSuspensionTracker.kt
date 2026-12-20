package io.github.warleysr.dechainer.data

import android.content.Context

/**
 * Bookkeeping for the "suspend app" escalation of active word blocking (see [BlockedWordsSettings]):
 * counts how many times each package has triggered active word blocking inside the configured
 * sliding window, and remembers until when a package is currently suspended.
 */
class BlockedWordsSuspensionTracker(context: Context) :
    VisualBlockingSuspensionTracker(context, PREFS_NAME) {

    companion object {
        const val PREFS_NAME = "blocked_words_suspensions"
    }
}
