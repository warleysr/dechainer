package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.warleysr.dechainer.models.SessionLimitConfig
import java.util.concurrent.TimeUnit

/**
 * Tracks continuous session usage and mandatory cooldowns for apps and groups.
 *
 * Anti-bypass rules:
 * - Leaving an app does NOT reset its session timer immediately.
 * - The session counter resets to 0 only after the app (or every app in the group) has stayed
 *   closed for the full configured cooldown duration.
 * - Once continuous usage hits [SessionLimitConfig.maxMinutes], cooldown begins immediately and
 *   blocks reopening until [SessionState.cooldownUntilMs] has passed.
 * - Uses wall-clock milliseconds so active cooldowns and accumulated session time survive app
 *   switches, screen offs, and service restarts.
 */
class SessionLimitTracker(private val store: Store) {

    data class SessionState(
        val accumulatedMs: Long = 0L,
        val lastActiveMs: Long = 0L,
        val cooldownUntilMs: Long = 0L
    )

    interface Store {
        fun get(key: String): SessionState
        fun put(key: String, state: SessionState)
        fun remove(key: String)
        fun clear()
    }

    class PrefsStore(private val prefs: SharedPreferences) : Store {
        override fun get(key: String): SessionState = SessionState(
            accumulatedMs = prefs.getLong("${key}_acc", 0L),
            lastActiveMs = prefs.getLong("${key}_last", 0L),
            cooldownUntilMs = prefs.getLong("${key}_cd", 0L)
        )

        override fun put(key: String, state: SessionState) {
            prefs.edit {
                putLong("${key}_acc", state.accumulatedMs)
                putLong("${key}_last", state.lastActiveMs)
                putLong("${key}_cd", state.cooldownUntilMs)
            }
        }

        override fun remove(key: String) {
            prefs.edit {
                remove("${key}_acc")
                remove("${key}_last")
                remove("${key}_cd")
            }
        }

        override fun clear() {
            prefs.edit { clear() }
        }
    }

    companion object {
        const val PREFS_NAME = "session_limit_state"

        fun appKey(packageName: String) = "app:$packageName"
        fun groupKey(groupId: String) = "group:$groupId"

        fun fromContext(context: Context): SessionLimitTracker =
            SessionLimitTracker(PrefsStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)))
    }

    /**
     * Returns remaining cooldown in ms, or 0 if not currently in cooldown.
     * Clears expired cooldown state automatically.
     */
    fun getRemainingCooldownMs(key: String, nowMs: Long): Long {
        val state = store.get(key)
        if (state.cooldownUntilMs <= 0L) return 0L
        val remaining = state.cooldownUntilMs - nowMs
        if (remaining <= 0L) {
            store.remove(key)
            return 0L
        }
        return remaining
    }

    /**
     * Returns the wall-clock timestamp when cooldown expires, or 0 if not in cooldown.
     */
    fun getCooldownUntilMs(key: String, nowMs: Long): Long {
        val remaining = getRemainingCooldownMs(key, nowMs)
        return if (remaining > 0L) nowMs + remaining else 0L
    }

    /**
     * Called when an app (or group member) enters the foreground.
     *
     * @return remaining cooldown ms (> 0 if blocked), or 0 if allowed to continue.
     */
    fun prepareForEnter(key: String, config: SessionLimitConfig, nowMs: Long): Long {
        val remainingCooldown = getRemainingCooldownMs(key, nowMs)
        if (remainingCooldown > 0L) return remainingCooldown
        if (!config.isSet) return 0L

        val state = store.get(key)
        if (state.lastActiveMs > 0L) {
            val gap = (nowMs - state.lastActiveMs).coerceAtLeast(0L)
            val cooldownMs = TimeUnit.MINUTES.toMillis(config.cooldownMinutes.toLong())
            if (cooldownMs == 0L || gap >= cooldownMs) {
                store.remove(key)
            }
        }
        return 0L
    }

    /**
     * Returns remaining continuous session time in ms before [config.maxMinutes] is hit.
     */
    fun getRemainingSessionMs(
        key: String,
        config: SessionLimitConfig,
        nowMs: Long,
        liveElapsedMs: Long = 0L
    ): Long {
        if (!config.isSet) return Long.MAX_VALUE
        val state = store.get(key)
        val cooldownMs = TimeUnit.MINUTES.toMillis(config.cooldownMinutes.toLong())
        val shouldReset = liveElapsedMs == 0L && state.lastActiveMs > 0L &&
            (cooldownMs == 0L || (nowMs - state.lastActiveMs).coerceAtLeast(0L) >= cooldownMs)
        val effectiveAccumulated = if (shouldReset) 0L else state.accumulatedMs
        val maxMs = TimeUnit.MINUTES.toMillis(config.maxMinutes.toLong())
        return maxMs - (effectiveAccumulated + liveElapsedMs)
    }

    /**
     * Records [elapsedMs] of active foreground/media usage and updates [lastActiveMs] to [nowMs].
     * If the accumulated usage reaches [config.maxMinutes], starts cooldown immediately.
     *
     * @return true if the session limit was reached and cooldown was triggered.
     */
    fun recordUsage(key: String, config: SessionLimitConfig, elapsedMs: Long, nowMs: Long): Boolean {
        if (!config.isSet) return false
        val state = store.get(key)
        if (state.cooldownUntilMs > nowMs) return true

        val cooldownMs = TimeUnit.MINUTES.toMillis(config.cooldownMinutes.toLong())
        val newAccumulated = (state.accumulatedMs + elapsedMs.coerceAtLeast(0L))
        val maxMs = TimeUnit.MINUTES.toMillis(config.maxMinutes.toLong())

        return if (newAccumulated >= maxMs) {
            triggerCooldown(key, config, nowMs)
            true
        } else {
            store.put(
                key,
                SessionState(
                    accumulatedMs = newAccumulated,
                    lastActiveMs = nowMs,
                    cooldownUntilMs = 0L
                )
            )
            false
        }
    }

    /**
     * Immediately ends the current session and starts cooldown for [config.cooldownMinutes].
     *
     * @return the wall-clock timestamp when cooldown expires (0 if cooldownMinutes == 0).
     */
    fun triggerCooldown(key: String, config: SessionLimitConfig, nowMs: Long): Long {
        val cooldownMs = TimeUnit.MINUTES.toMillis(config.cooldownMinutes.toLong())
        val until = if (cooldownMs > 0L) nowMs + cooldownMs else 0L
        if (until > 0L) {
            store.put(
                key,
                SessionState(
                    accumulatedMs = 0L,
                    lastActiveMs = 0L,
                    cooldownUntilMs = until
                )
            )
        } else {
            store.remove(key)
        }
        return until
    }

    /**
     * Removes stored state for a single key (e.g. when a group is deleted).
     */
    fun remove(key: String) {
        store.remove(key)
    }

    /**
     * Formats remaining milliseconds as MM:SS or HH:MM:SS for display in the blocking screen.
     */
    fun formatCountdown(remainingMs: Long): String {
        val totalSeconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }
}
