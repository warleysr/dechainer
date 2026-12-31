package io.github.warleysr.dechainer.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class SecurityManagerSessionTest {

    @After
    fun tearDown() {
        SecurityManager.endSession()
    }

    @Test
    fun `session expires via monotonic clock and clears sessionEndTime`() {
        SecurityManager.startSession()
        assertTrue(SecurityManager.isSessionActive())
        assertTrue(SecurityManager.getSessionRemainingMillis() > 0L)

        // Advance monotonic clock past the 10-minute session duration
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11))

        assertFalse(SecurityManager.isSessionActive())
        assertEquals(0L, SecurityManager.sessionEndTime)
        assertEquals(0L, SecurityManager.getSessionRemainingMillis())
    }

    @Test
    fun `impulse lock survives reboot without trusting wall clock`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SecurityManager.setImpulseDurationMinutes(context, 60)
        SecurityManager.startImpulseBlock(context, nowElapsed = 1_000_000L)

        // 10 minutes pass before reboot
        val beforeReboot = SecurityManager.getImpulseBlockRemainingTime(
            context,
            nowElapsed = 1_000_000L + 10 * 60_000L
        )
        assertEquals(50 * 60_000L, beforeReboot)

        // Simulate reboot (elapsedRealtime resets to 2 minutes after boot)
        val afterReboot = SecurityManager.getImpulseBlockRemainingTime(
            context,
            nowElapsed = 2 * 60_000L
        )
        assertEquals(48 * 60_000L, afterReboot)

        // After remaining 48 minutes elapse, lock expires
        val expired = SecurityManager.getImpulseBlockRemainingTime(
            context,
            nowElapsed = 50 * 60_000L
        )
        assertEquals(-1L, expired)
    }
}
