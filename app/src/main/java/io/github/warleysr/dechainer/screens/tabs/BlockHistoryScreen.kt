package io.github.warleysr.dechainer.screens.tabs

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog
import io.github.warleysr.dechainer.screens.common.FeedbackReasonOptions
import io.github.warleysr.dechainer.screens.common.HiddenDetail
import io.github.warleysr.dechainer.screens.common.TriggerDetail
import io.github.warleysr.dechainer.screens.common.feedbackReasonLabel
import io.github.warleysr.dechainer.utils.labelOrPackage
import io.github.warleysr.dechainer.viewmodels.VisualBlockingViewModel
import java.text.DateFormat
import java.util.Date

/**
 * Visual blocking's block history: recent blocks and the wrongly blocked ones, with what triggered them
 * hidden until "Show details". Any block can be marked as wrongly blocked by saying what it was, and only
 * those can be shared.
 */
@Composable
fun BlockHistoryScreen(viewModel: VisualBlockingViewModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refreshBlockHistory() }
    val entries = viewModel.blockHistory
    var revealed by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var askReasonFor by remember { mutableStateOf<VisualBlockingTriggerLog.Entry?>(null) }
    val timeFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val feedbackCount = entries.count { it.wronglyBlocked }
    val shareChooserTitle = stringResource(R.string.visual_blocking_share_feedback_chooser)
    val shareSummary = stringResource(R.string.visual_blocking_share_feedback_summary)
    val shareFailed = stringResource(R.string.visual_blocking_share_feedback_failed)

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.visual_blocking_recent_triggers), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.visual_blocking_recent_triggers_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                if (entries.isNotEmpty()) {
                    OutlinedButton(onClick = { revealed = !revealed }, modifier = Modifier.padding(top = 12.dp)) {
                        Icon(if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(if (revealed) R.string.visual_blocking_hide_details else R.string.visual_blocking_show_details),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
            HorizontalDivider()
        }

        if (entries.isEmpty()) {
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp)
                ) {
                    Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.visual_blocking_recent_triggers_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        items(entries, key = { "${it.timeMillis}/${it.packageName}" }) { entry ->
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        context.packageManager.labelOrPackage(entry.packageName),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        timeFormat.format(Date(entry.timeMillis)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HiddenDetail(revealed, Modifier.fillMaxWidth().padding(top = 4.dp)) { TriggerDetail(entry.trigger, showBar = revealed) }
                // "Wrongly blocked?", or "Wrongly blocked · <what it was>" once marked; either opens the answers.
                FilterChip(
                    selected = entry.wronglyBlocked,
                    onClick = { askReasonFor = entry },
                    label = {
                        Text(
                            entry.reason?.let { stringResource(R.string.visual_blocking_wrongly_blocked, feedbackReasonLabel(it)) }
                                ?: stringResource(R.string.visual_blocking_wrongly_blocked_ask)
                        )
                    },
                    leadingIcon = if (entry.wronglyBlocked) {
                        { Icon(Icons.Outlined.Check, null, modifier = Modifier.size(18.dp)) }
                    } else null,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            HorizontalDivider()
        }

        if (entries.isNotEmpty()) {
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.visual_blocking_feedback_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = feedbackCount > 0,
                        onClick = {
                            val intent = viewModel.feedbackShareIntent(shareChooserTitle, shareSummary)
                            if (intent != null) context.startActivity(intent)
                            else Toast.makeText(context, shareFailed, Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Share, null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.visual_blocking_share_feedback, feedbackCount), modifier = Modifier.padding(start = 8.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = { confirmClear = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text(stringResource(R.string.visual_blocking_clear_history)) }
                }
            }
        }
    }

    askReasonFor?.let { entry ->
        AlertDialog(
            onDismissRequest = { askReasonFor = null },
            title = { Text(stringResource(R.string.feedback_reason_question)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    // Picking an answer is what marks it.
                    FeedbackReasonOptions(
                        selected = entry.reason,
                        onSelect = { reason -> viewModel.setFeedbackReason(entry, reason); askReasonFor = null }
                    )
                }
            },
            confirmButton = { TextButton(onClick = { askReasonFor = null }) { Text(stringResource(R.string.cancel)) } },
            dismissButton = if (entry.wronglyBlocked) {
                {
                    TextButton(
                        onClick = { viewModel.setFeedbackReason(entry, null); askReasonFor = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text(stringResource(R.string.remove)) }
                }
            } else null
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.visual_blocking_clear_history_title)) },
            text = { Text(stringResource(R.string.visual_blocking_clear_history_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearBlockHistory(); confirmClear = false }) {
                    Text(stringResource(R.string.clear))
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}
