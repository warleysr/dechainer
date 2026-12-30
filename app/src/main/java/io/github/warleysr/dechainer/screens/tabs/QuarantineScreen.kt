package io.github.warleysr.dechainer.screens.tabs

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.HistoryToggleOff
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.QuarantineManager
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun QuarantineScreen() {
    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_QUARANTINE_MODE)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_QUARANTINE_MODE)
    val advancedBlocking = DechainerAccessibilityService.isRunning
    val playStoreRatingCheck = SecurityManager.isPlayStoreRatingCheckEnabled(context)

    var enabled by remember { mutableStateOf(QuarantineManager.isEnabled(context)) }
    var history by remember { mutableStateOf(QuarantineManager.getHistory(context)) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showClearDialog by remember { mutableStateOf(false) }

    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

    val hasPending = remember(history) {
        history.any { it.status == QuarantineManager.QuarantineStatus.PENDING }
    }

    LaunchedEffect(hasPending) {
        while (hasPending) {
            delay(30_000L)
            val current = System.currentTimeMillis()
            val expired = QuarantineManager.expireDueQuarantines(context, current)
            if (expired.isNotEmpty()) {
                history = QuarantineManager.getHistory(context)
            }
            nowMs = current
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (isPermanent) {
            item {
                PermanentRestrictionBanner()
            }
        }

        item {
            Text(
                text = stringResource(R.string.quarantine_mode_explanation),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.quarantine_mode_enable)) },
                supportingContent = {
                    if (!advancedBlocking && !enabled) {
                        Text(
                            text = stringResource(R.string.advanced_blocking_required),
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (!playStoreRatingCheck && !enabled) {
                        Text(
                            text = stringResource(R.string.play_store_rating_check_required),
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(stringResource(R.string.quarantine_mode_desc))
                    }
                },
                leadingContent = { Icon(Icons.Outlined.Shield, contentDescription = null) },
                trailingContent = {
                    Switch(
                        checked = enabled,
                        enabled = enabled || (advancedBlocking && playStoreRatingCheck),
                        onCheckedChange = { checked ->
                            recoveryGate.change(loosening = !checked) {
                                enabled = checked
                                QuarantineManager.setEnabled(context, checked)
                            }
                        }
                    )
                }
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.quarantine_history),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(
                    onClick = { showClearDialog = true },
                    enabled = history.isNotEmpty()
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.quarantine_history_clear)
                    )
                }
            }
        }

        if (history.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.HistoryToggleOff,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.quarantine_history_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(history, key = { it.packageName }) { entry ->
                QuarantineHistoryRow(
                    entry = entry,
                    nowMs = nowMs,
                    dateFormat = dateFormat
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.quarantine_history_clear)) },
            text = { Text(stringResource(R.string.quarantine_history_clear_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        QuarantineManager.clearHistory(context)
                        history = emptyList()
                        showClearDialog = false
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
private fun QuarantineHistoryRow(
    entry: QuarantineManager.QuarantineHistoryEntry,
    nowMs: Long,
    dateFormat: SimpleDateFormat
) {
    val context = LocalContext.current
    val appIcon: Drawable? = remember(entry.packageName) {
        runCatching { context.packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
    }
    val bitmap = remember(entry.packageName, appIcon) {
        appIcon?.let { runCatching { it.toBitmap().asImageBitmap() }.getOrNull() }
    }

    val (statusLabel, containerColor, contentColor) = when (entry.status) {
        QuarantineManager.QuarantineStatus.PENDING -> Triple(
            stringResource(R.string.quarantine_status_pending),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        QuarantineManager.QuarantineStatus.CONFIRMED -> Triple(
            stringResource(R.string.quarantine_status_confirmed),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        QuarantineManager.QuarantineStatus.RELEASED -> Triple(
            stringResource(R.string.quarantine_status_released),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
    }

    ListItem(
        leadingContent = {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = entry.appName,
                    modifier = Modifier.size(40.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Android,
                    contentDescription = entry.appName,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        headlineContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.appName,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = containerColor
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (entry.status == QuarantineManager.QuarantineStatus.PENDING && entry.expiresAtMs != null) {
                    val remainingMs = (entry.expiresAtMs - nowMs).coerceAtLeast(0L)
                    val remainingFormatted = formatRemainingQuarantineTime(remainingMs)
                    Text(
                        text = stringResource(R.string.quarantine_remaining_time, remainingFormatted),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Text(
                    text = dateFormat.format(Date(entry.updatedAtMs)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

private fun formatRemainingQuarantineTime(remainingMs: Long): String {
    val totalMinutes = remainingMs / 60_000L
    if (totalMinutes < 1L) return "< 1m"
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) {
        "${hours}h ${minutes}m"
    } else {
        "${minutes}m"
    }
}
