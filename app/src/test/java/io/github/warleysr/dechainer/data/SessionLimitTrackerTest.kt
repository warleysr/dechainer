package io.github.warleysr.dechainer.data

import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.SessionLimitConfig
import io.github.warleysr.dechainer.screens.common.isLooserSessionLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.util.concurrent.TimeUnit

class SessionLimitTrackerTest {

    private class InMemoryStore : SessionLimitTracker.Store {
        private val map = mutableMapOf<String, SessionLimitTracker.SessionState>()
        override fun get(key: String) = map[key] ?: SessionLimitTracker.SessionState()
        override fun put(key: String, state: SessionLimitTracker.SessionState) { map[key] = state }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
    }

    private fun min(m: Long) = TimeUnit.MINUTES.toMillis(m)

    @Test
    fun `does not reset session timer if reopened before full cooldown`() {
        val tracker = SessionLimitTracker(InMemoryStore())
        val key = SessionLimitTracker.appKey("com.example.app")
        val cfg = SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10)
        val t0 = 1_000_000L

        assertEquals(0L, tracker.prepareForEnter(key, cfg, t0))
        // Used 14 minutes then closed.
        assertFalse(tracker.recordUsage(key, cfg, min(14), t0 + min(14)))

        // Reopened after only 5 minutes (< 10 min cooldown): MUST keep accumulated 14 min!
        val reopenAt = t0 + min(14) + min(5)
        assertEquals(0L, tracker.prepareForEnter(key, cfg, reopenAt))
        assertEquals(min(1), tracker.getRemainingSessionMs(key, cfg, reopenAt))
    }

    @Test
    fun `resets session timer after staying closed for full cooldown`() {
        val tracker = SessionLimitTracker(InMemoryStore())
        val key = SessionLimitTracker.appKey("com.example.app")
        val cfg = SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10)
        val t0 = 1_000_000L

        tracker.recordUsage(key, cfg, min(14), t0)
        // Stay closed for full 10 minutes.
        val reopenAt = t0 + min(10)
        assertEquals(0L, tracker.prepareForEnter(key, cfg, reopenAt))
        assertEquals(min(15), tracker.getRemainingSessionMs(key, cfg, reopenAt))
    }

    @Test
    fun `triggers cooldown when max session duration is reached and expires after cooldown`() {
        val tracker = SessionLimitTracker(InMemoryStore())
        val key = SessionLimitTracker.appKey("com.example.app")
        val cfg = SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10)
        val t0 = 1_000_000L

        assertFalse(tracker.recordUsage(key, cfg, min(10), t0 + min(10)))
        assertTrue(tracker.recordUsage(key, cfg, min(5), t0 + min(15)))

        // Immediately blocked with 10 min cooldown.
        assertEquals(min(10), tracker.getRemainingCooldownMs(key, t0 + min(15)))
        assertEquals(min(4), tracker.prepareForEnter(key, cfg, t0 + min(21)))

        // Cooldown expired after 10 minutes -> allowed with fresh 15 min session.
        assertEquals(0L, tracker.prepareForEnter(key, cfg, t0 + min(25)))
        assertEquals(min(15), tracker.getRemainingSessionMs(key, cfg, t0 + min(25)))
    }

    @Test
    fun `group session key is shared and independent of app keys`() {
        val tracker = SessionLimitTracker(InMemoryStore())
        val groupKey = SessionLimitTracker.groupKey("social")
        val cfg = SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10)
        val t0 = 1_000_000L

        // 8 min in app A, switch immediately to app B for 7 min -> hits 15 min shared cap!
        assertFalse(tracker.recordUsage(groupKey, cfg, min(8), t0 + min(8)))
        assertEquals(min(7), tracker.getRemainingSessionMs(groupKey, cfg, t0 + min(8)))
        assertTrue(tracker.recordUsage(groupKey, cfg, min(7), t0 + min(15)))

        // Shared cooldown blocks reopening any app in the group.
        assertEquals(min(10), tracker.getRemainingCooldownMs(groupKey, t0 + min(15)))
    }

    @Test
    fun `session limit model supports per-day configs`() {
        val days = DayOfWeek.entries.map { day ->
            if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
                SessionLimitConfig(maxMinutes = 30, cooldownMinutes = 15)
            } else {
                SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10)
            }
        }
        val limit = SessionLimit.perDay(days)
        assertTrue(limit.isPerDay)
        assertTrue(limit.isSet)
        assertEquals(15, limit.forDay(DayOfWeek.MONDAY).maxMinutes)
        assertEquals(10, limit.forDay(DayOfWeek.MONDAY).cooldownMinutes)
        assertEquals(30, limit.forDay(DayOfWeek.SUNDAY).maxMinutes)
        assertEquals(15, limit.forDay(DayOfWeek.SUNDAY).cooldownMinutes)
    }

    @Test
    fun `isLooserSessionLimit enforces tightening vs weakening rules`() {
        val base = SessionLimit.daily(maxMinutes = 15, cooldownMinutes = 10)

        // Enabling is tightening (free).
        assertFalse(isLooserSessionLimit(SessionLimit.NONE, base))
        // Shortening session is tightening (free).
        assertFalse(isLooserSessionLimit(base, SessionLimit.daily(10, 10)))
        // Lengthening cooldown is tightening (free).
        assertFalse(isLooserSessionLimit(base, SessionLimit.daily(15, 20)))
        // Unchanged is free.
        assertFalse(isLooserSessionLimit(base, SessionLimit.daily(15, 10)))

        // Disabling is loosening (protected).
        assertTrue(isLooserSessionLimit(base, SessionLimit.NONE))
        // Lengthening session is loosening (protected).
        assertTrue(isLooserSessionLimit(base, SessionLimit.daily(20, 10)))
        // Shortening cooldown is loosening (protected).
        assertTrue(isLooserSessionLimit(base, SessionLimit.daily(15, 5)))
    }

    @Test
    fun `formatCountdown formats mm_ss and hh_mm_ss`() {
        val tracker = SessionLimitTracker(InMemoryStore())
        assertEquals("0:05", tracker.formatCountdown(4_100L))
        assertEquals("10:00", tracker.formatCountdown(min(10)))
        assertEquals("1:05:30", tracker.formatCountdown(min(65) + 30_000L))
    }
}
