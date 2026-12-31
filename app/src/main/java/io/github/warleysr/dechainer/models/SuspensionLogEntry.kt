package io.github.warleysr.dechainer.models

import io.github.warleysr.dechainer.R

enum class SuspensionReason(val titleResId: Int) {
    UNSUPPORTED_BROWSER(R.string.suspension_reason_browser_unsupported),
    TORRENT_APP(R.string.suspension_reason_torrent),
    RATED_18_PLUS(R.string.suspension_reason_18_plus),
    CURATED_BLOCKLIST(R.string.suspension_reason_curated_blocklist),
    MISSING_REQUIRED_PATCH(R.string.suspension_reason_missing_patch),
    VISUAL_BLOCKING(R.string.suspension_reason_visual_blocking),
    BLOCKED_WORDS(R.string.suspension_reason_blocked_words),
    IMPULSE_LOCK(R.string.suspension_reason_impulse),
    FOCUS_MODE(R.string.suspension_reason_focus),
    ACCESSIBILITY_DISABLED(R.string.suspension_reason_accessibility_disabled),
    MANUAL(R.string.suspension_reason_manual);

    val isInstallationBlock: Boolean
        get() = this == UNSUPPORTED_BROWSER ||
            this == TORRENT_APP ||
            this == RATED_18_PLUS ||
            this == CURATED_BLOCKLIST

    /**
     * Reasons that suspend an app silently in the background without presenting a dedicated
     * blocking Activity, and therefore post a user-facing notification explaining why.
     */
    val shouldNotifyUser: Boolean
        get() = isInstallationBlock || this == MISSING_REQUIRED_PATCH
}

data class SuspensionLogEntry(
    val id: String = java.util.UUID.randomUUID().toString(),
    val packageName: String,
    val appName: String,
    val timestamp: Long = System.currentTimeMillis(),
    val reason: SuspensionReason,
    val details: String? = null
)
