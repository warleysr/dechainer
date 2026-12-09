package io.github.warleysr.dechainer.screens.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.FeedbackReason

/** A [FeedbackReason]'s label in the app's language. */
@Composable
fun feedbackReasonLabel(reason: FeedbackReason): String = stringResource(
    when (reason) {
        FeedbackReason.CLOTHED_PERSON -> R.string.feedback_reason_clothed_person
        FeedbackReason.NO_PERSON -> R.string.feedback_reason_no_person
        FeedbackReason.BARE_SKIN -> R.string.feedback_reason_bare_skin
        FeedbackReason.SWIMWEAR_UNDERWEAR -> R.string.feedback_reason_swimwear_underwear
        FeedbackReason.DRAWING_GAME -> R.string.feedback_reason_drawing_game
        FeedbackReason.ART_MEDICAL -> R.string.feedback_reason_art_medical
        FeedbackReason.OTHER -> R.string.feedback_reason_other
    }
)

/**
 * "What was it?" as a single-choice list, one answer per row: it can't go ragged in any language, the
 * choice is plain to see and can be changed, and screen readers announce it as radio buttons.
 */
@Composable
fun FeedbackReasonOptions(selected: FeedbackReason?, onSelect: (FeedbackReason) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.selectableGroup()) {
        FeedbackReason.entries.forEach { reason ->
            val isSelected = reason == selected
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(reason) })
                    .padding(horizontal = 8.dp)
            ) {
                RadioButton(selected = isSelected, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(
                    feedbackReasonLabel(reason),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
