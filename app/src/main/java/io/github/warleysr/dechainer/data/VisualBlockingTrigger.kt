package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import io.github.warleysr.dechainer.utils.NsfwContentDetector
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * What made visual blocking fire: the category over its threshold, its score and that threshold (0–1), and
 * the model that scored it.
 */
data class VisualBlockingTrigger(
    val category: String,
    val score: Float,
    val threshold: Float,
    val model: String = NsfwContentDetector.MODEL_ID
) {

    fun putInto(intent: Intent): Intent = intent
        .putExtra(EXTRA_CATEGORY, category)
        .putExtra(EXTRA_SCORE, score)
        .putExtra(EXTRA_THRESHOLD, threshold)
        .putExtra(EXTRA_MODEL, model)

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
        private const val EXTRA_MODEL = "triggerModel"

        fun from(intent: Intent): VisualBlockingTrigger? {
            val category = intent.getStringExtra(EXTRA_CATEGORY) ?: return null
            return VisualBlockingTrigger(
                category, intent.getFloatExtra(EXTRA_SCORE, 0f), intent.getFloatExtra(EXTRA_THRESHOLD, 0f),
                intent.getStringExtra(EXTRA_MODEL) ?: NsfwContentDetector.MODEL_ID
            )
        }
    }
}

/**
 * What a wrongly blocked one actually showed, as the user sees it, most frequent first. The [code] is
 * shared as is in every language, so answers can be counted together. Each points at a different fix:
 * [CLOTHED_PERSON] and [NO_PERSON] at the model being wrong (hard negatives, fine-tuning), [BARE_SKIN] and
 * [SWIMWEAR_UNDERWEAR] at thresholds or defaults stricter than wanted, [DRAWING_GAME] at content that isn't
 * a photo, and [ART_MEDICAL] at real nudity the user is fine with (not a hard negative). Deliberately no
 * bucket for children. If [OTHER] is often picked, the list is missing a bucket.
 */
enum class FeedbackReason(val code: String) {
    CLOTHED_PERSON("clothed_person"),
    NO_PERSON("no_person"),
    BARE_SKIN("bare_skin"),
    SWIMWEAR_UNDERWEAR("swimwear_underwear"),
    DRAWING_GAME("drawing_game"),
    ART_MEDICAL("art_medical"),
    OTHER("other");

    companion object {
        fun fromCode(code: String?): FeedbackReason? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Visual blocks with what triggered them, newest first, on this device only (no image or screen text).
 * While [VisualBlockingSettings.KEY_SHOW_TRIGGERS] is on the last [MAX_RECENT] blocks are kept; a block
 * the user marks as wrongly blocked (by saying what it was) is kept until cleared, with no limit,
 * and only those can be shared. Turning the switch off keeps those, hidden until it's turned on again.
 */
object VisualBlockingTriggerLog {
    const val MAX_RECENT = 100
    private const val PREFS_NAME = "visual_blocking_triggers"
    private const val KEY_ENTRIES = "entries"

    data class Entry(
        val timeMillis: Long,
        val packageName: String,
        val trigger: VisualBlockingTrigger,
        /** What the block showed, when the user marked it as wrongly blocked. */
        val reason: FeedbackReason? = null
    ) {
        val wronglyBlocked: Boolean get() = reason != null
    }

    /** [entries] with [entry] added first, keeping the newest [MAX_RECENT] recent ones and every wrongly blocked one. */
    fun appended(entries: List<Entry>, entry: Entry): List<Entry> = trimmed(listOf(entry) + entries)

    /**
     * [entries] with [block] (matched by time and package) marked as wrongly blocked with [reason], or back to a
     * recent block when [reason] is null; a block not listed yet is added.
     */
    fun withReason(entries: List<Entry>, block: Entry, reason: FeedbackReason?): List<Entry> {
        val same = { e: Entry -> e.timeMillis == block.timeMillis && e.packageName == block.packageName }
        val updated = if (entries.any(same)) entries.map { if (same(it)) it.copy(reason = reason) else it }
        else (entries + block.copy(reason = reason)).sortedByDescending { it.timeMillis }
        return trimmed(updated)
    }

    /** Only the wrongly blocked ones, for when the user turns the detail off. */
    fun onlyWronglyBlocked(entries: List<Entry>): List<Entry> = entries.filter { it.wronglyBlocked }

    private fun trimmed(entries: List<Entry>): List<Entry> {
        // ponytail: no cap on wrongly blocked ones; they're ~200 bytes each, add one if someone marks thousands
        var recent = 0
        return entries.filter { it.wronglyBlocked || ++recent <= MAX_RECENT }
    }

    /** The format version of [feedbackJson]; bump it when a field changes meaning. */
    const val FEEDBACK_FORMAT_VERSION = 1

    /**
     * The wrongly blocked ones as JSON, for developers: raw scores and thresholds (0–1), the fixed
     * answer codes, the model that scored each one, ISO-8601 times with offset, and the app and Android versions. No images and
     * nothing that identifies the device or the user.
     */
    fun feedbackJson(entries: List<Entry>, appVersion: String, androidSdk: Int, nowMillis: Long, zone: java.util.TimeZone): String {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).apply { timeZone = zone }
        val feedback = JSONArray()
        entries.filter { it.wronglyBlocked }.forEach { e ->
            feedback.put(
                JSONObject()
                    .put("time", format.format(java.util.Date(e.timeMillis)))
                    .put("app", e.packageName)
                    .put("category", e.trigger.category)
                    .put("score", roundTo3(e.trigger.score))
                    .put("threshold", roundTo3(e.trigger.threshold))
                    .put("model", e.trigger.model)
                    .put("reason", e.reason?.code)
            )
        }
        return JSONObject()
            .put("format", "dechainer-visual-feedback")
            .put("version", FEEDBACK_FORMAT_VERSION)
            .put("app_version", appVersion)
            .put("android_sdk", androidSdk)
            .put("exported_at", format.format(java.util.Date(nowMillis)))
            .put("feedback", feedback)
            .toString(2)
    }

    private fun roundTo3(value: Float): Double = (value * 1000).roundToInt() / 1000.0

    fun entries(context: Context): List<Entry> {
        val raw = prefs(context).getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Entry(
                    o.getLong("time"), o.getString("pkg"),
                    VisualBlockingTrigger(
                        o.getString("category"), o.getDouble("score").toFloat(), o.getDouble("threshold").toFloat(),
                        o.optString("model").ifEmpty { NsfwContentDetector.MODEL_ID }
                    ),
                    FeedbackReason.fromCode(o.optString("reason").takeIf { it.isNotEmpty() })
                )
            }
        }.getOrDefault(emptyList())
    }

    fun record(context: Context, entry: Entry) = save(context, appended(entries(context), entry))

    fun setReason(context: Context, block: Entry, reason: FeedbackReason?) =
        save(context, withReason(entries(context), block, reason))

    fun keepOnlyWronglyBlocked(context: Context) = save(context, onlyWronglyBlocked(entries(context)))

    fun clear(context: Context) = prefs(context).edit { remove(KEY_ENTRIES) }

    private fun save(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject().put("time", e.timeMillis).put("pkg", e.packageName).put("category", e.trigger.category)
                    .put("score", e.trigger.score.toDouble()).put("threshold", e.trigger.threshold.toDouble())
                    .put("model", e.trigger.model)
                    .apply { e.reason?.let { put("reason", it.code) } }
            )
        }
        prefs(context).edit { putString(KEY_ENTRIES, array.toString()) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
