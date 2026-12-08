package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VisualBlockingSuspensionTrackerTest {

    private val pkg = "com.example.feed"
    private val now = 1_000_000L
    private lateinit var tracker: VisualBlockingSuspensionTracker

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(VisualBlockingSuspensionTracker.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        tracker = VisualBlockingSuspensionTracker(context)
    }

    @Test
    fun `a suspension Android still applies stays in place`() {
        tracker.startSuspension(pkg, durationMinutes = 30, now = now)
        assertTrue(tracker.isStillSuspended(pkg, now = now + 1) { true })
        assertTrue(tracker.isSuspended(pkg, now = now + 1))
    }

    @Test
    fun `a suspension lifted early is dropped so blocking resumes`() {
        tracker.startSuspension(pkg, durationMinutes = 30, now = now)
        assertFalse(tracker.isStillSuspended(pkg, now = now + 1) { false })
        assertFalse(tracker.isSuspended(pkg, now = now + 1))
        assertTrue(tracker.activeSuspensions().isEmpty())
    }

    @Test
    fun `without a recorded suspension, Android isn't asked`() {
        assertFalse(tracker.isStillSuspended(pkg, now = now) { error("Android was asked") })
        assertFalse(tracker.isSuspended(pkg, now = now))
    }

    @Test
    fun `an expired suspension isn't still suspended and its record is cleared`() {
        tracker.startSuspension(pkg, durationMinutes = 1, now = now)
        assertFalse(tracker.isStillSuspended(pkg, now = now + 61_000) { error("Android was asked") })
        assertTrue(tracker.activeSuspensions().isEmpty())
    }

    @Test
    fun `ending a suspension clears its record and block counter`() {
        tracker.startSuspension(pkg, durationMinutes = 30, now = now)
        tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 10, now = now + 1)
        tracker.endSuspension(pkg)
        assertTrue(tracker.activeSuspensions().isEmpty())
        // a full new window is needed: two more blocks don't reach three
        assertFalse(tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 10, now = now + 2))
        assertFalse(tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 10, now = now + 3))
    }

    @Test
    fun `on restore, expired records are lifted and live ones re-applied`() {
        tracker.startSuspension("com.example.expired", durationMinutes = 1, now = now)
        val live = tracker.startSuspension("com.example.live", durationMinutes = 30, now = now)

        val restore = tracker.restore(now = now + 61_000)

        assertEquals(listOf("com.example.expired"), restore.expired)
        assertEquals(mapOf("com.example.live" to live), restore.reapply)
        assertEquals(mapOf("com.example.live" to live), tracker.activeSuspensions())
    }
}
