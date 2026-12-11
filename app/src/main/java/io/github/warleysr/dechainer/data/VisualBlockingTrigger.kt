package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * What made visual blocking fire: the category over its threshold, its score and that threshold (0–1).
 */
data class VisualBlockingTrigger(
    val category: String,
    val score: Float,
    val threshold: Float
) {

    fun putInto(intent: Intent): Intent = intent
        .putExtra(EXTRA_CATEGORY, category)
        .putExtra(EXTRA_SCORE, score)
        .putExtra(EXTRA_THRESHOLD, threshold)

    /**
     * Score and threshold as percentages: whole numbers, or one decimal for both when whole numbers
     * wouldn't show the score is over the threshold (thresholds are continuous sliders).
     */
    fun percents(): Pair<String, String> {
        val score = floor(score * 100).toInt()
        val threshold = (threshold * 100).roundToInt()
        if (score > threshold) return score.toString() to threshold.toString()
        // Rounded to one decimal, the threshold capped at the score so it never reads higher (at worst equal).
        val scoreTenths = (this.score * 1000).roundToInt()
        val thresholdTenths = minOf((this.threshold * 1000).roundToInt(), scoreTenths)
        return oneDecimal(scoreTenths / 10.0) to oneDecimal(thresholdTenths / 10.0)
    }

    private fun oneDecimal(value: Double) = String.format(Locale.ROOT, "%.1f", value)

    override fun toString() = "$category=${String.format(Locale.ROOT, "%.3f", score)}"

    companion object {
        private const val EXTRA_CATEGORY = "triggerCategory"
        private const val EXTRA_SCORE = "triggerScore"
        private const val EXTRA_THRESHOLD = "triggerThreshold"

        fun from(intent: Intent): VisualBlockingTrigger? {
            val category = intent.getStringExtra(EXTRA_CATEGORY) ?: return null
            return VisualBlockingTrigger(
                category,
                intent.getFloatExtra(EXTRA_SCORE, 0f),
                intent.getFloatExtra(EXTRA_THRESHOLD, 0f)
            )
        }
    }
}

/**
 * Recent visual blocks with what triggered them, newest first, on this device only (no image or screen text).
 * While [VisualBlockingSettings.KEY_SHOW_TRIGGERS] is on, the last [MAX_RECENT] blocks are kept;
 * turning the switch off clears the history.
 */
object VisualBlockingTriggerLog {
    const val MAX_RECENT = 100
    private const val PREFS_NAME = "visual_blocking_triggers"
    private const val KEY_ENTRIES = "entries"

    data class Entry(
        val timeMillis: Long,
        val packageName: String,
        val trigger: VisualBlockingTrigger
    )

    /** [entries] with [entry] added first, keeping the newest [MAX_RECENT] entries. */
    fun appended(entries: List<Entry>, entry: Entry): List<Entry> = (listOf(entry) + entries).take(MAX_RECENT)

    fun entries(context: Context): List<Entry> {
        val raw = prefs(context).getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Entry(
                    o.getLong("time"),
                    o.getString("pkg"),
                    VisualBlockingTrigger(
                        o.getString("category"),
                        o.getDouble("score").toFloat(),
                        o.getDouble("threshold").toFloat()
                    )
                )
            }
        }.getOrDefault(emptyList())
    }

    fun record(context: Context, entry: Entry) = save(context, appended(entries(context), entry))

    fun clear(context: Context) = prefs(context).edit { remove(KEY_ENTRIES) }

    private fun save(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("time", e.timeMillis)
                    .put("pkg", e.packageName)
                    .put("category", e.trigger.category)
                    .put("score", e.trigger.score.toDouble())
                    .put("threshold", e.trigger.threshold.toDouble())
            )
        }
        prefs(context).edit { putString(KEY_ENTRIES, array.toString()) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
