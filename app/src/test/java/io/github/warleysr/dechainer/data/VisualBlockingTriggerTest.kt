package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.activities.NsfwContentBlockedActivity
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog.Entry
import io.github.warleysr.dechainer.utils.NsfwContentDetector
import org.json.JSONObject
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun block(time: Long, reason: FeedbackReason? = null) = Entry(time, "com.example.app$time", trigger, reason)

    @Before
    fun setUp() = VisualBlockingTriggerLog.clear(context)

    @Test
    fun `the block reaches the block screen intact, with or without its detail`() {
        val intent = Intent()
        NsfwContentBlockedActivity.putBlock(intent, block(7L), showDetail = false)
        assertEquals(block(7L), NsfwContentBlockedActivity.blockFrom(intent))
        assertFalse(NsfwContentBlockedActivity.showsDetail(intent))

        NsfwContentBlockedActivity.putBlock(intent, block(7L), showDetail = true)
        assertTrue(NsfwContentBlockedActivity.showsDetail(intent))
    }

    @Test
    fun `a block screen opened without a block offers nothing to save`() {
        assertNull(NsfwContentBlockedActivity.blockFrom(Intent()))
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
    fun `wrongly blocked ones stay when newer blocks push recent ones out`() {
        var entries = VisualBlockingTriggerLog.appended(emptyList(), block(1L))
        entries = VisualBlockingTriggerLog.withReason(entries, block(1L), FeedbackReason.OTHER)
        entries = (2L..120L).fold(entries) { acc, t -> VisualBlockingTriggerLog.appended(acc, block(t)) }
        assertTrue(entries.any { it.timeMillis == 1L && it.wronglyBlocked })
        assertEquals(VisualBlockingTriggerLog.MAX_RECENT, entries.count { !it.wronglyBlocked })
    }

    @Test
    fun `wrongly blocked ones are never dropped`() {
        val entries = (1L..300L).fold(emptyList<Entry>()) { acc, t -> VisualBlockingTriggerLog.withReason(acc, block(t), FeedbackReason.OTHER) }
        assertEquals(300, entries.size)
        assertEquals(300L, entries.first().timeMillis)
    }

    @Test
    fun `undoing turns it back into a recent block`() {
        val saved = VisualBlockingTriggerLog.withReason(listOf(block(1L)), block(1L), FeedbackReason.OTHER)
        assertEquals(listOf(block(1L)), VisualBlockingTriggerLog.withReason(saved, block(1L), null))
    }

    @Test
    fun `unreadable saved history reads as empty instead of crashing`() {
        context.getSharedPreferences("visual_blocking_triggers", Context.MODE_PRIVATE).edit()
            .putString("entries", "{not json").commit()
        assertTrue(VisualBlockingTriggerLog.entries(context).isEmpty())
    }

    @Test
    fun `marking a block that wasn't recorded adds it`() {
        val entries = VisualBlockingTriggerLog.withReason(emptyList(), block(5L), FeedbackReason.OTHER)
        assertEquals(listOf(block(5L, FeedbackReason.OTHER)), entries)
    }

    @Test
    fun `turning the detail off keeps only the wrongly blocked ones`() {
        val entries = listOf(block(3L), block(2L, FeedbackReason.OTHER), block(1L))
        assertEquals(listOf(block(2L, FeedbackReason.OTHER)), VisualBlockingTriggerLog.onlyWronglyBlocked(entries))
    }

    private fun json(entries: List<Entry>) = JSONObject(
        VisualBlockingTriggerLog.feedbackJson(entries, "1.18.0", 34, 0L, TimeZone.getTimeZone("UTC"))
    )

    @Test
    fun `the shared JSON has the documented shape`() {
        val root = json(listOf(block(60_000L, FeedbackReason.OTHER)))
        assertEquals("dechainer-visual-feedback", root.getString("format"))
        assertEquals(VisualBlockingTriggerLog.FEEDBACK_FORMAT_VERSION, root.getInt("version"))
        assertEquals("1.18.0", root.getString("app_version"))
        assertFalse(root.has("model"))
        assertEquals(34, root.getInt("android_sdk"))
        assertEquals("1970-01-01T00:00:00Z", root.getString("exported_at"))
        val item = root.getJSONArray("feedback").getJSONObject(0)
        assertEquals("1970-01-01T00:01:00Z", item.getString("time"))
        assertEquals(NsfwContentDetector.MODEL_ID, item.getString("model"))
        assertEquals("com.example.app60000", item.getString("app"))
        assertEquals("FEMALE_BREAST_COVERED", item.getString("category"))
        assertEquals(0.344, item.getDouble("score"), 1e-9)
        assertEquals(0.3, item.getDouble("threshold"), 1e-9)
        assertEquals("other", item.getString("reason"))
    }

    @Test
    fun `sharing includes only the wrongly blocked ones`() {
        val feedback = json(listOf(block(2L, FeedbackReason.OTHER), block(1L))).getJSONArray("feedback")
        assertEquals(1, feedback.length())
        assertEquals("com.example.app2", feedback.getJSONObject(0).getString("app"))
    }

    @Test
    fun `the history survives a restart and clearing removes everything`() {
        VisualBlockingTriggerLog.record(context, block(1_000L))
        VisualBlockingTriggerLog.setReason(context, block(1_000L), FeedbackReason.OTHER)
        assertEquals(listOf(block(1_000L, FeedbackReason.OTHER)), VisualBlockingTriggerLog.entries(context))

        VisualBlockingTriggerLog.clear(context)
        assertTrue(VisualBlockingTriggerLog.entries(context).isEmpty())
    }

    @Test
    fun `answering what it was marks the block as wrongly blocked`() {
        val entries = VisualBlockingTriggerLog.withReason(listOf(block(1L)), block(1L), FeedbackReason.CLOTHED_PERSON)
        assertEquals(listOf(block(1L, FeedbackReason.CLOTHED_PERSON)), entries)
    }

    @Test
    fun `undoing drops the answer and the mark`() {
        val answered = VisualBlockingTriggerLog.withReason(emptyList(), block(1L), FeedbackReason.DRAWING_GAME)
        assertNull(VisualBlockingTriggerLog.withReason(answered, block(1L), null).single().reason)
    }

    @Test
    fun `the answer is shared as a code that reads the same in every language`() {
        val entries = VisualBlockingTriggerLog.withReason(emptyList(), block(2L), FeedbackReason.BARE_SKIN)
        assertEquals("bare_skin", json(entries).getJSONArray("feedback").getJSONObject(0).getString("reason"))
    }

    @Test
    fun `each record keeps the model that scored it`() {
        val older = block(1L).copy(trigger = trigger.copy(model = "nudenet-v3-640m"))
        VisualBlockingTriggerLog.setReason(context, older, FeedbackReason.OTHER)
        assertEquals("nudenet-v3-640m", VisualBlockingTriggerLog.entries(context).single().trigger.model)
        val item = json(VisualBlockingTriggerLog.entries(context)).getJSONArray("feedback").getJSONObject(0)
        assertEquals("nudenet-v3-640m", item.getString("model"))
        val intent = Intent()
        older.trigger.putInto(intent)
        assertEquals("nudenet-v3-640m", VisualBlockingTrigger.from(intent)?.model)
    }

    @Test
    fun `the answer survives a restart`() {
        VisualBlockingTriggerLog.setReason(context, block(3L), FeedbackReason.SWIMWEAR_UNDERWEAR)
        assertEquals(FeedbackReason.SWIMWEAR_UNDERWEAR, VisualBlockingTriggerLog.entries(context).single().reason)
    }
}
