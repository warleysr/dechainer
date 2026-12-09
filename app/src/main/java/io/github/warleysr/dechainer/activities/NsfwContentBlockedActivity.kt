package io.github.warleysr.dechainer.activities

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NoAdultContent
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.FeedbackReason
import io.github.warleysr.dechainer.data.VisualBlockingTrigger
import io.github.warleysr.dechainer.data.VisualBlockingTriggerLog
import io.github.warleysr.dechainer.screens.common.FeedbackReasonOptions
import io.github.warleysr.dechainer.screens.common.TriggerReveal
import io.github.warleysr.dechainer.screens.common.feedbackReasonLabel
import io.github.warleysr.dechainer.ui.theme.DechainerTheme

class NsfwContentBlockedActivity : ComponentActivity() {

    companion object {
        /** How long the app was suspended for, in minutes; 0 when it wasn't suspended at all. */
        const val EXTRA_SUSPENDED_MINUTES = "suspendedMinutes"
        private const val EXTRA_BLOCK_TIME = "blockTime"
        private const val EXTRA_BLOCK_PACKAGE = "blockPackage"
        private const val EXTRA_SHOW_DETAIL = "showDetail"

        /** Hands the block to the screen so its detail can be shown and it can be marked as wrongly blocked, when the user opted in. */
        fun putBlock(intent: Intent, block: VisualBlockingTriggerLog.Entry, showDetail: Boolean) {
            block.trigger.putInto(intent)
            intent.putExtra(EXTRA_BLOCK_TIME, block.timeMillis)
                .putExtra(EXTRA_BLOCK_PACKAGE, block.packageName)
                .putExtra(EXTRA_SHOW_DETAIL, showDetail)
        }

        fun blockFrom(intent: Intent): VisualBlockingTriggerLog.Entry? {
            val trigger = VisualBlockingTrigger.from(intent) ?: return null
            val pkg = intent.getStringExtra(EXTRA_BLOCK_PACKAGE) ?: return null
            return VisualBlockingTriggerLog.Entry(intent.getLongExtra(EXTRA_BLOCK_TIME, 0L), pkg, trigger)
        }

        fun showsDetail(intent: Intent) = intent.getBooleanExtra(EXTRA_SHOW_DETAIL, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val suspendedMinutes = intent.getIntExtra(EXTRA_SUSPENDED_MINUTES, 0)
        val block = blockFrom(intent)
        val showDetail = showsDetail(intent)

        // Marking it as wrongly blocked belongs to the detail, so it's offered only when the user opted in to see it.
        val detailBlock = block?.takeIf { showDetail }
        setContent {
            DechainerTheme {
                NsfwContentBlockedScreen(
                    suspendedMinutes = suspendedMinutes,
                    trigger = detailBlock?.trigger,
                    onReason = detailBlock?.let { b ->
                        { reason: FeedbackReason? -> VisualBlockingTriggerLog.setReason(applicationContext, b, reason) }
                    },
                    onClose = { finishAfterTransition() }
                )
            }
        }
    }
}

/**
 * The visual-blocking block screen: what happened, optionally what triggered it (tap to show) and
 * "Wrongly blocked?", where picking what it was marks it (with Change and Undo), and Close pinned at the
 * bottom so it's always last.
 */
@Composable
fun NsfwContentBlockedScreen(
    suspendedMinutes: Int = 0,
    trigger: VisualBlockingTrigger? = null,
    onReason: ((FeedbackReason?) -> Unit)? = null,
    onClose: () -> Unit
) {
    var revealed by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var reasonCode by rememberSaveable { mutableStateOf<String?>(null) }
    val reason = FeedbackReason.fromCode(reasonCode)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp)) {
            BoxWithConstraints(Modifier.weight(1f)) {
            val visibleHeight = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = visibleHeight).padding(vertical = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.NoAdultContent, contentDescription = null, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.nsfw_content_blocked),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center
                )
                Text(
                    if (suspendedMinutes > 0) stringResource(R.string.nsfw_content_blocked_suspended, suspendedMinutes)
                    else stringResource(R.string.nsfw_content_blocked_description),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge
                )
                if (trigger != null) {
                    Spacer(Modifier.height(24.dp))
                    TriggerReveal(trigger, revealed, onToggle = { revealed = !revealed })
                }
                if (onReason != null) {
                    Spacer(Modifier.height(24.dp))
                    when {
                        choosing -> Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.feedback_reason_question), style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(8.dp))
                            // Marking only keeps the block for sharing; it never unblocks or loosens anything.
                            FeedbackReasonOptions(
                                selected = reason,
                                onSelect = { picked -> onReason(picked); reasonCode = picked.code; choosing = false }
                            )
                            TextButton(onClick = { choosing = false }, modifier = Modifier.align(Alignment.End)) {
                                Text(stringResource(R.string.cancel))
                            }
                        }
                        reason != null -> WronglyBlockedBanner(
                            reason,
                            onChange = { choosing = true },
                            onUndo = { onReason(null); reasonCode = null }
                        )
                        else -> OutlinedButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.visual_blocking_wrongly_blocked_ask))
                        }
                    }
                }
            }
            }
            }
            Button(onClick = onClose, modifier = Modifier.padding(bottom = 16.dp).fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.close))
            }
        }
    }
}

/** "Wrongly blocked · <what it was>" with where to share it, Change and Undo. */
@Composable
private fun WronglyBlockedBanner(reason: FeedbackReason, onChange: () -> Unit, onUndo: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.visual_blocking_wrongly_blocked, feedbackReasonLabel(reason)),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        stringResource(R.string.visual_blocking_marked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onChange) { Text(stringResource(R.string.change)) }
                TextButton(onClick = onUndo) { Text(stringResource(R.string.undo)) }
            }
        }
    }
}
