package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BlockedWordsSuspensionTrackerTest {

    private val pkg = "com.example.browser"
    private val now = 1_000_000L
    private lateinit var context: Context
    private lateinit var tracker: BlockedWordsSuspensionTracker

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(BlockedWordsSuspensionTracker.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(VisualBlockingSuspensionTracker.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        tracker = BlockedWordsSuspensionTracker(context)
    }

    @Test
    fun `triggers suspension when required hits occur within window`() {
        assertFalse(tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 5, now = now))
        assertFalse(tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 5, now = now + 60_000))
        assertTrue(tracker.registerBlock(pkg, requiredHits = 3, windowMinutes = 5, now = now + 120_000))
    }

    @Test
    fun `drops hits outside the sliding window`() {
        assertFalse(tracker.registerBlock(pkg, requiredHits = 2, windowMinutes = 5, now = now))
        assertFalse(tracker.registerBlock(pkg, requiredHits = 2, windowMinutes = 5, now = now + 301_000))
        assertTrue(tracker.registerBlock(pkg, requiredHits = 2, windowMinutes = 5, now = now + 302_000))
    }

    @Test
    fun `storage is isolated from visual blocking suspension tracker`() {
        val visualTracker = VisualBlockingSuspensionTracker(context)
        tracker.startSuspension(pkg, durationMinutes = 30, now = now)
        assertTrue(tracker.isSuspended(pkg, now = now + 1))
        assertFalse(visualTracker.isSuspended(pkg, now = now + 1))
    }
}
