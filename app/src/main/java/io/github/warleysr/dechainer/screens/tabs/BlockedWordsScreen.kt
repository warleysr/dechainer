package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Timer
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
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.screens.common.AppPickerDialog
import io.github.warleysr.dechainer.screens.common.NumberSettingField
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.viewmodels.BlockedWordsViewModel

@Composable
fun BlockedWordsScreen(
    viewModel: BlockedWordsViewModel = viewModel()
) {
    var showAppSelectionDialog by remember { mutableStateOf(false) }
    var showActiveEdit by remember { mutableStateOf(false) }
    var activeExpanded by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BLOCKED_WORDS)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_BLOCKED_WORDS)

    LazyColumn(
        modifier = Modifier.fillMaxSize()
    ) {
        if (isPermanent) {
            item {
                PermanentRestrictionBanner()
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.active_blocking),
                description = stringResource(R.string.active_blocking_tooltip),
                isExpanded = activeExpanded,
                onToggle = { activeExpanded = !activeExpanded }
            )
        }

        item {
            AnimatedVisibility(visible = activeExpanded) {
                Column {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.apply_to_apps)) },
                        supportingContent = {
                            val count = viewModel.targetPackages.size
                            Text(if (count == 0) stringResource(R.string.no_apps) else stringResource(R.string.group_apps_count, count))
                        },
                        trailingContent = {
                            Button(onClick = {
                                viewModel.loadApps()
                                showAppSelectionDialog = true
                            }) {
                                Text(stringResource(R.string.select_apps))
                            }
                        }
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.blocked_words_list),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        TextButton(
                            onClick = { showActiveEdit = true },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(18.dp))
                        }
                    }

                    OutlinedTextField(
                        value = viewModel.blockedWordsText,
                        onValueChange = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 256.dp, max = 256.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        placeholder = { Text(stringResource(R.string.word_hint)) },
                        supportingText = { Text(stringResource(R.string.one_word_per_line)) },
                        readOnly = true
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

                    val toggleSuspend = {
                        val target = !viewModel.suspendEnabled
                        recoveryGate.change(loosening = !target) {
                            viewModel.updateSuspendEnabled(target)
                        }
                    }
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.visual_blocking_suspend)) },
                        supportingContent = { Text(stringResource(R.string.blocked_words_suspend_desc)) },
                        leadingContent = { Icon(Icons.Outlined.Timer, null) },
                        trailingContent = {
                            Checkbox(
                                checked = viewModel.suspendEnabled,
                                onCheckedChange = { toggleSuspend() }
                            )
                        },
                        modifier = Modifier.clickable { toggleSuspend() }
                    )

                    if (viewModel.suspendEnabled) {
                        NumberSettingField(
                            label = stringResource(R.string.visual_blocking_suspend_count),
                            supportingText = stringResource(R.string.visual_blocking_suspend_count_desc),
                            value = viewModel.suspendBlockCount,
                            onValueCommit = { newValue, onCancel ->
                                val loosening = newValue > viewModel.suspendBlockCount
                                recoveryGate.change(loosening, onCancel) {
                                    viewModel.updateSuspendBlockCount(newValue)
                                }
                            }
                        )
                        NumberSettingField(
                            label = stringResource(R.string.visual_blocking_suspend_window),
                            supportingText = stringResource(R.string.visual_blocking_suspend_window_desc),
                            value = viewModel.suspendWindowMinutes,
                            onValueCommit = { newValue, onCancel ->
                                val loosening = newValue < viewModel.suspendWindowMinutes
                                recoveryGate.change(loosening, onCancel) {
                                    viewModel.updateSuspendWindowMinutes(newValue)
                                }
                            }
                        )
                        NumberSettingField(
                            label = stringResource(R.string.visual_blocking_suspend_duration),
                            supportingText = stringResource(R.string.visual_blocking_suspend_duration_desc),
                            value = viewModel.suspendDurationMinutes,
                            onValueCommit = { newValue, onCancel ->
                                val loosening = newValue < viewModel.suspendDurationMinutes
                                recoveryGate.change(loosening, onCancel) {
                                    viewModel.updateSuspendDurationMinutes(newValue)
                                }
                            }
                        )
                        Text(
                            stringResource(
                                R.string.visual_blocking_suspend_summary,
                                viewModel.suspendBlockCount,
                                viewModel.suspendWindowMinutes,
                                viewModel.suspendDurationMinutes
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (showAppSelectionDialog) {
        var selectedPackages by remember(showAppSelectionDialog) { mutableStateOf(viewModel.targetPackages) }
        AppPickerDialog(
            apps = viewModel.apps,
            isLoading = viewModel.isLoadingApps,
            isSelected = { it in selectedPackages },
            onToggle = { pkg ->
                selectedPackages = if (pkg in selectedPackages) {
                    selectedPackages - pkg
                } else {
                    selectedPackages + pkg
                }
            },
            onDismiss = { showAppSelectionDialog = false },
            onConfirm = {
                val loosening = !selectedPackages.containsAll(viewModel.targetPackages)
                recoveryGate.change(loosening) {
                    viewModel.updateTargetPackages(selectedPackages)
                }
                showAppSelectionDialog = false
            }
        )
    }

    if (showActiveEdit) {
        var words by remember { mutableStateOf(viewModel.blockedWordsText) }
        AlertDialog(
            onDismissRequest = { showActiveEdit = false },
            title = { Text(stringResource(R.string.blocked_words_list)) },
            text = {
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
                    placeholder = { Text(stringResource(R.string.word_hint)) },
                    supportingText = { Text(stringResource(R.string.one_word_per_line)) }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val loosening = !wordSet(words).containsAll(wordSet(viewModel.blockedWordsText))
                    recoveryGate.change(loosening) { viewModel.updateWords(words) }
                    showActiveEdit = false
                }) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showActiveEdit = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
fun SectionHeader(
    title: String,
    description: String,
    isExpanded: Boolean,
    onToggle: () -> Unit
) {
    var showInfo by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(
            if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null
        )
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = { showInfo = true }) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(title) },
            text = { Text(description) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }
}

private fun wordSet(text: String) = text.lines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
