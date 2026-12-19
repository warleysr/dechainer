package io.github.warleysr.dechainer.models

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Configuration for a single day's continuous session limit.
 * [maxMinutes] == 0 means no session limit is active for that day.
 * [cooldownMinutes] is the mandatory break after reaching [maxMinutes] AND the minimum time
 * the app (or entire group) must remain closed before the session timer resets to 0.
 */
data class SessionLimitConfig(
    val maxMinutes: Int = 0,
    val cooldownMinutes: Int = 0
) {
    val isSet: Boolean get() = maxMinutes > 0

    companion object {
        val NONE = SessionLimitConfig()
    }
}

/**
 * Continuous usage (session) limit with mandatory cooldown. By default [daily] applies every day;
 * when [weekly] is set, the limit varies by weekday instead (indexed by [DayOfWeek.ordinal],
 * Monday = 0).
 */
data class SessionLimit(
    val daily: SessionLimitConfig = SessionLimitConfig.NONE,
    val weekly: List<SessionLimitConfig>? = null
) {
    val isPerDay: Boolean get() = weekly != null

    val isSet: Boolean get() = weekly?.any { it.isSet } ?: daily.isSet

    fun forDay(day: DayOfWeek): SessionLimitConfig = weekly?.getOrNull(day.ordinal) ?: daily

    fun today(): SessionLimitConfig = forDay(LocalDate.now().dayOfWeek)

    companion object {
        val NONE = SessionLimit()

        fun daily(maxMinutes: Int, cooldownMinutes: Int = 0) =
            SessionLimit(daily = SessionLimitConfig(maxMinutes.coerceAtLeast(0), cooldownMinutes.coerceAtLeast(0)))

        fun perDay(configs: List<SessionLimitConfig>): SessionLimit {
            require(configs.size == DayOfWeek.entries.size) {
                "weekly must contain exactly ${DayOfWeek.entries.size} days"
            }
            return SessionLimit(weekly = configs)
        }
    }
}
