package io.github.warleysr.dechainer.screens.common

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.VisualBlockingTrigger

/** A visual-blocking category's translated name, or the raw label for an unknown one. */
@Composable
fun nsfwCategoryLabel(category: String): String = when (category) {
    "FEMALE_GENITALIA_EXPOSED" -> stringResource(R.string.nudenet_category_female_genitalia_exposed)
    "MALE_GENITALIA_EXPOSED" -> stringResource(R.string.nudenet_category_male_genitalia_exposed)
    "ANUS_EXPOSED" -> stringResource(R.string.nudenet_category_anus_exposed)
    "FEMALE_BREAST_EXPOSED" -> stringResource(R.string.nudenet_category_female_breast_exposed)
    "BUTTOCKS_EXPOSED" -> stringResource(R.string.nudenet_category_buttocks_exposed)
    "FEMALE_BREAST_COVERED" -> stringResource(R.string.nudenet_category_female_breast_covered)
    "BUTTOCKS_COVERED" -> stringResource(R.string.nudenet_category_buttocks_covered)
    "FEMALE_GENITALIA_COVERED" -> stringResource(R.string.nudenet_category_female_genitalia_covered)
    "ANUS_COVERED" -> stringResource(R.string.nudenet_category_anus_covered)
    "BELLY_EXPOSED" -> stringResource(R.string.nudenet_category_belly_exposed)
    "ARMPITS_EXPOSED" -> stringResource(R.string.nudenet_category_armpits_exposed)
    "MALE_BREAST_EXPOSED" -> stringResource(R.string.nudenet_category_male_breast_exposed)
    "FEET_EXPOSED" -> stringResource(R.string.nudenet_category_feet_exposed)
    "drawings" -> stringResource(R.string.nsfw_category_drawings)
    "hentai" -> stringResource(R.string.nsfw_category_hentai)
    "porn" -> stringResource(R.string.nsfw_category_porn)
    "sexy" -> stringResource(R.string.nsfw_category_sexy)
    else -> category
}

/**
 * What triggered a block: the category on its own line, then "Detected" and "Blocks above" as labelled
 * values in one column, and a bar with a tick at the threshold. Same on the block screen and in history.
 */
@Composable
fun TriggerDetail(trigger: VisualBlockingTrigger, modifier: Modifier = Modifier, showBar: Boolean = true) {
    val (score, threshold) = trigger.percents()
    Column(modifier) {
        Text(nsfwCategoryLabel(trigger.category), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        DetailRow(stringResource(R.string.visual_blocking_detected), stringResource(R.string.visual_blocking_percent, score))
        DetailRow(stringResource(R.string.visual_blocking_blocks_above), stringResource(R.string.visual_blocking_percent, threshold))
        // Left out while blurred: the bar's length would hint at the score through the blur.
        if (showBar) {
            Spacer(Modifier.height(8.dp))
            ScoreBar(trigger.score, trigger.threshold)
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"))
    }
}

/** The score as a bar with a tick at the threshold; decorative, so it has no semantics of its own. */
@Composable
private fun ScoreBar(score: Float, threshold: Float) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { }) {
        LinearProgressIndicator(
            progress = { score.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.CenterStart),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
            drawStopIndicator = {}
        )
        Box(
            Modifier.padding(start = (maxWidth - 2.dp) * threshold.coerceIn(0f, 1f)).width(2.dp).fillMaxHeight()
                .background(MaterialTheme.colorScheme.onSurface)
        )
    }
}

/**
 * [content] hidden until [revealed]: blurred where Android supports it (12+), neutral bars on Android 11,
 * and silent for screen readers either way.
 */
@Composable
fun HiddenDetail(revealed: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    when {
        revealed -> Box(modifier) { content() }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            // Strong enough that short labels like a category name can't be read through it.
            Box(modifier.blur(16.dp).clearAndSetSemantics { }) { content() }
        else -> Column(modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ponytail: Android 11 has no blur, so neutral bars stand in for the text
            listOf(0.8f, 0.5f, 0.5f).forEach {
                Box(
                    Modifier.fillMaxWidth(it).height(14.dp).clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }
        }
    }
}

/**
 * The block screen's reveal box: "Tap to show what triggered it" until tapped, then [TriggerDetail] with a
 * labelled "Hide details". The whole box is the button. The detail isn't composed until revealed.
 */
@Composable
fun TriggerReveal(trigger: VisualBlockingTrigger, revealed: Boolean, onToggle: () -> Unit) {
    Surface(
        onClick = onToggle,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (revealed) {
            Column(Modifier.padding(16.dp)) {
                TriggerDetail(trigger)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.End).padding(top = 8.dp)
                ) {
                    Icon(Icons.Outlined.VisibilityOff, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.visual_blocking_hide_details),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Icon(Icons.Outlined.Visibility, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.visual_blocking_tap_to_show),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
