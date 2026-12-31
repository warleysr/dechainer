package io.github.warleysr.dechainer.security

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
}
