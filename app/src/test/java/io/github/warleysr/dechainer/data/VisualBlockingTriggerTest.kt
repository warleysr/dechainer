package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VisualBlockingTriggerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val trigger = VisualBlockingTrigger("FEMALE_BREAST_COVERED", 0.344f, 0.30f)

    private fun block(time: Long) = Entry(time, "com.example.app$time", trigger)

    @Before
    fun setUp() = VisualBlockingTriggerLog.clear(context)

    @Test
    fun `the trigger survives the hand-off through an intent`() {
        val intent = trigger.putInto(Intent())
        assertEquals(trigger, VisualBlockingTrigger.from(intent))
    }

    @Test
    fun `an intent without a trigger reads as null`() {
        assertNull(VisualBlockingTrigger.from(Intent()))
    }

    @Test
    fun `score and threshold read as whole percentages`() {
        assertEquals("34" to "30", trigger.percents())
    }

    @Test
    fun `a score just over its threshold keeps a decimal so it reads as over`() {
        assertEquals("30.5" to "30.0", VisualBlockingTrigger("BUTTOCKS_EXPOSED", 0.3049f, 0.30f).percents())
    }

    @Test
    fun `a score never reads as below a threshold the slider left between whole numbers`() {
        // threshold 34.6% would round to 35%, under which a 34.9% score would look like it shouldn't block
        assertEquals("34.9" to "34.6", VisualBlockingTrigger("BUTTOCKS_EXPOSED", 0.349f, 0.346f).percents())
    }

    @Test
    fun `the history keeps the newest 100 recent blocks, newest first`() {
        val entries = (1L..110L).fold(emptyList<Entry>()) { acc, t -> VisualBlockingTriggerLog.appended(acc, block(t)) }
        assertEquals(VisualBlockingTriggerLog.MAX_RECENT, entries.size)
        assertEquals(110L, entries.first().timeMillis)
        assertEquals(11L, entries.last().timeMillis)
    }

    @Test
    fun `unreadable saved history reads as empty instead of crashing`() {
        context.getSharedPreferences("visual_blocking_triggers", Context.MODE_PRIVATE).edit()
            .putString("entries", "{not json").commit()
        assertTrue(VisualBlockingTriggerLog.entries(context).isEmpty())
    }

    @Test
    fun `the history survives a restart and clearing removes everything`() {
        VisualBlockingTriggerLog.record(context, block(1_000L))
        assertEquals(listOf(block(1_000L)), VisualBlockingTriggerLog.entries(context))

        VisualBlockingTriggerLog.clear(context)
        assertTrue(VisualBlockingTriggerLog.entries(context).isEmpty())
    }
}
