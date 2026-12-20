package io.github.warleysr.dechainer.screens.tabs

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NoPhotography
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.VisualBlockingSettings
import io.github.warleysr.dechainer.screens.common.AppPickerDialog
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.isLooserSet
import io.github.warleysr.dechainer.screens.common.nsfwCategoryLabel
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.utils.westernDigits
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import io.github.warleysr.dechainer.viewmodels.VisualBlockingViewModel
import kotlin.math.roundToInt

@Composable
fun VisualBlockingScreen(
    viewModel: VisualBlockingViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    var showAppSelectionDialog by remember { mutableStateOf(false) }
    var showRescanDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_VISUAL_BLOCKING)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_VISUAL_BLOCKING)

    val accessibilityActive = DechainerAccessibilityService.isRunning
    var editingThresholdCategory by remember { mutableStateOf<String?>(null) }
    var pendingPermanentBodyPartCategory by remember { mutableStateOf<String?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (isPermanent) {
            item {
                PermanentRestrictionBanner()
            }
        }
        item {
            Text(
                stringResource(R.string.visual_blocking_explanation),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_enable)) },
                supportingContent = {
                    if (!accessibilityActive) {
                        Text(
                            stringResource(R.string.visual_blocking_requires_accessibility),
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(stringResource(R.string.visual_blocking_incognito_policy_note))
                    }
                },
                leadingContent = { Icon(Icons.Outlined.ImageSearch, null) },
                trailingContent = {
                    Switch(
                        checked = viewModel.enabled,
                        enabled = viewModel.enabled || accessibilityActive,
                        onCheckedChange = { checked ->
                            recoveryGate.change(loosening = !checked) {
                                viewModel.updateEnabled(checked)
                            }
                        }
                    )
                }
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        if (viewModel.unsupportedIncognitoBrowsers.isNotEmpty()) {
            item {
                val browserNames = viewModel.unsupportedIncognitoBrowsers.joinToString(", ") { it.name }
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.visual_blocking_unsupported_browsers_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.visual_blocking_unsupported_browsers_warning, browserNames),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(
                            onClick = { navViewModel.navigateTo("browser_restrictions") },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.visual_blocking_manage_browsers),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_apps_section)) },
                supportingContent = {
                    val count = viewModel.targetPackages.size
                    Text(
                        if (count == 0) stringResource(R.string.no_apps)
                        else stringResource(R.string.visual_blocking_apps_selected, count)
                    )
                },
                trailingContent = {
                    Button(
                        onClick = { showAppSelectionDialog = true }
                    ) {
                        Text(stringResource(R.string.select_apps))
                    }
                }
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        item {
            Text(
                stringResource(R.string.visual_blocking_categories_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Text(
                stringResource(R.string.visual_blocking_categories_desc),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        CATEGORY_GROUPS.forEach { group ->
            item(key = "group_${group.titleRes}") {
                CategoryGroupHeader(group)
            }
            items(group.categories, key = { it }) { category ->
                val isSelected = category in viewModel.selectedCategories
                CategoryRow(
                    category = category,
                    selected = isSelected,
                    override = viewModel.categoryThresholds[category],
                    onToggle = {
                        if (!isSelected && isPermanent && category in VisualBlockingSettings.BODY_PART_CATEGORIES) {
                            pendingPermanentBodyPartCategory = category
                        } else {
                            recoveryGate.change(loosening = isSelected) {
                                viewModel.setCategoryEnabled(category, !isSelected)
                            }
                        }
                    },
                    onEditThreshold = { editingThresholdCategory = category }
                )
            }
        }

        item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

        item {
            Text(
                stringResource(R.string.visual_blocking_threshold_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Text(
                stringResource(R.string.visual_blocking_threshold_desc),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            var draftThreshold by remember(viewModel.threshold) { mutableFloatStateOf(viewModel.threshold) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Slider(
                    value = draftThreshold,
                    onValueChange = { draftThreshold = it },
                    onValueChangeFinished = {
                        if (draftThreshold != viewModel.threshold) {
                            val loosening = draftThreshold > viewModel.threshold
                            recoveryGate.change(
                                loosening = loosening,
                                onCancel = { draftThreshold = viewModel.threshold }
                            ) {
                                viewModel.updateThreshold(draftThreshold)
                            }
                        }
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${draftThreshold.asPercent()}%",
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_rescan)) },
                supportingContent = { Text(stringResource(R.string.visual_blocking_rescan_desc)) },
                trailingContent = { Text(rescanLabel(viewModel.rescanMs)) },
                modifier = Modifier.clickable { showRescanDialog = true }
            )
        }

        item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

        item {
            val toggleSuspend = {
                val target = !viewModel.suspendEnabled
                recoveryGate.change(loosening = !target) {
                    viewModel.updateSuspendEnabled(target)
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_suspend)) },
                supportingContent = { Text(stringResource(R.string.visual_blocking_suspend_desc)) },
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
        }

        item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

        item {
            val screenshotsSupported = remember { VisualBlockingSettings.isDisallowScreenshotsSupported() }
            val toggleDisallowScreenshots = {
                val target = !viewModel.disallowScreenshots
                recoveryGate.change(loosening = !target) {
                    viewModel.updateDisallowScreenshots(target)
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_disallow_screenshots)) },
                supportingContent = {
                    if (screenshotsSupported) {
                        Text(stringResource(R.string.visual_blocking_disallow_screenshots_desc))
                    } else {
                        Text(
                            stringResource(R.string.visual_blocking_disallow_screenshots_unsupported),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                leadingContent = { Icon(Icons.Outlined.NoPhotography, null) },
                trailingContent = {
                    Switch(
                        checked = screenshotsSupported && viewModel.disallowScreenshots,
                        enabled = screenshotsSupported,
                        onCheckedChange = { toggleDisallowScreenshots() }
                    )
                },
                modifier = if (screenshotsSupported) Modifier.clickable { toggleDisallowScreenshots() } else Modifier
            )
        }

        item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

        item {
            val toggleShowTriggers = {
                viewModel.updateShowTriggers(!viewModel.showTriggers)
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.visual_blocking_show_triggers)) },
                supportingContent = { Text(stringResource(R.string.visual_blocking_show_triggers_desc)) },
                leadingContent = { Icon(Icons.Outlined.Info, null) },
                trailingContent = {
                    Switch(checked = viewModel.showTriggers, onCheckedChange = { toggleShowTriggers() })
                },
                modifier = Modifier.clickable { toggleShowTriggers() }
            )
            if (viewModel.showTriggers) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.visual_blocking_recent_triggers)) },
                    supportingContent = {
                        Text(stringResource(R.string.visual_blocking_recent_triggers_desc))
                    },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
                    modifier = Modifier.clickable { navViewModel.navigateTo("block_history") }
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }


    if (showAppSelectionDialog) {
        var draftApps by remember(showAppSelectionDialog) { mutableStateOf(viewModel.targetPackages) }
        AppPickerDialog(
            apps = viewModel.apps,
            isLoading = viewModel.isLoadingApps,
            isSelected = { it in draftApps },
            onToggle = { pkg ->
                draftApps = if (pkg in draftApps) draftApps - pkg else draftApps + pkg
            },
            onDismiss = { showAppSelectionDialog = false },
            onConfirm = {
                if (draftApps != viewModel.targetPackages) {
                    val loosening = isLooserSet(viewModel.targetPackages, draftApps)
                    recoveryGate.change(loosening) {
                        viewModel.updateTargetPackages(draftApps)
                    }
                }
                showAppSelectionDialog = false
            }
        )
    }

    editingThresholdCategory?.let { category ->
        val global = viewModel.threshold
        val current = viewModel.categoryThresholds[category]
        CategoryThresholdDialog(
            category = category,
            current = current,
            global = global,
            onDismiss = { editingThresholdCategory = null },
            onApply = { newOverride ->
                editingThresholdCategory = null
                if (newOverride != current) {
                    // Raising a category's effective threshold loosens protection, so it needs the code.
                    val loosening = VisualBlockingSettings.isLooserOverride(
                        category, newOverride, global, viewModel.categoryThresholds
                    )
                    recoveryGate.change(loosening) { viewModel.setCategoryThreshold(category, newOverride) }
                }
            }
        )
    }

    if (showRescanDialog) {
        var input by remember(showRescanDialog) { mutableStateOf(viewModel.rescanMs.toString()) }
        val parsed = input.toIntOrNull()
        val isValid = parsed != null && (parsed == 0 || parsed in VisualBlockingSettings.MIN_RESCAN_MS..VisualBlockingSettings.MAX_RESCAN_MS)
        val submit = {
            if (isValid && parsed != null) {
                showRescanDialog = false
                val current = viewModel.rescanMs
                if (parsed != current) {
                    recoveryGate.change(VisualBlockingSettings.isLooserRescan(parsed, current)) {
                        viewModel.updateRescanMs(parsed)
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showRescanDialog = false },
            title = { Text(stringResource(R.string.visual_blocking_rescan)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { raw ->
                            input = raw.filter { it.isDigit() }.take(5)
                        },
                        label = { Text(stringResource(R.string.visual_blocking_rescan_ms_label)) },
                        supportingText = {
                            Text(
                                stringResource(
                                    R.string.visual_blocking_rescan_ms_hint,
                                    VisualBlockingSettings.MIN_RESCAN_MS,
                                    VisualBlockingSettings.MAX_RESCAN_MS
                                )
                            )
                        },
                        isError = input.isNotEmpty() && !isValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = isValid,
                    onClick = submit
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showRescanDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingPermanentBodyPartCategory?.let { category ->
        AlertDialog(
            onDismissRequest = { pendingPermanentBodyPartCategory = null },
            title = {
                Text(
                    stringResource(
                        R.string.visual_blocking_confirm_body_part_title,
                        nsfwCategoryLabel(category)
                    )
                )
            },
            text = {
                Text(stringResource(R.string.visual_blocking_confirm_body_part_message))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingPermanentBodyPartCategory = null
                        viewModel.setCategoryEnabled(category, true)
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentBodyPartCategory = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
private fun rescanLabel(ms: Int): String =
    if (ms == 0) stringResource(R.string.visual_blocking_rescan_off)
    else stringResource(R.string.visual_blocking_rescan_ms_value, ms)

/** Sets [category]'s own threshold, or resets it to [global] (`onApply(null)`). */
@Composable
private fun CategoryThresholdDialog(
    category: String,
    current: Float?,
    global: Float,
    onDismiss: () -> Unit,
    onApply: (Float?) -> Unit
) {
    var draft by remember(category) { mutableFloatStateOf(current ?: global) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.visual_blocking_category_threshold_title, nsfwCategoryLabel(category))) },
        text = {
            Column {
                Text(
                    stringResource(R.string.visual_blocking_category_threshold_desc),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = draft,
                        onValueChange = { draft = it },
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${draft.asPercent()}%", modifier = Modifier.padding(start = 8.dp))
                }
                if (current != null) {
                    TextButton(onClick = { onApply(null) }) {
                        Text(stringResource(R.string.visual_blocking_threshold_use_global, global.asPercent()))
                    }
                }
            }
        },
        confirmButton = {
            // Saving the value it already has (e.g. the global one, untouched) changes nothing.
            TextButton(onClick = { if (draft == (current ?: global)) onDismiss() else onApply(draft) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/**
 * Label + numeric text field row used by the "suspend app" settings. Commits changes on focus
 * loss or keyboard 'Done'.
 */
@Composable
private fun NumberSettingField(
    label: String,
    supportingText: String,
    value: Int,
    onValueCommit: (newValue: Int, onCancel: () -> Unit) -> Unit
) {
    var textFieldValue by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current

    val commit = {
        val parsed = textFieldValue.toIntOrNull() ?: 0
        if (parsed >= 1 && parsed != value) {
            onValueCommit(parsed) {
                textFieldValue = value.toString()
            }
        } else {
            textFieldValue = value.toString()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(supportingText, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            value = textFieldValue,
            onValueChange = { typed ->
                val newValue = typed.westernDigits()
                if (newValue.all { it.isDigit() } && newValue.length <= 4) {
                    textFieldValue = newValue
                }
            },
            modifier = Modifier
                .width(96.dp)
                .padding(start = 8.dp)
                .onFocusChanged { focusState ->
                    if (!focusState.isFocused && textFieldValue != value.toString()) {
                        commit()
                    }
                },
            textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    commit()
                    focusManager.clearFocus()
                }
            ),
            singleLine = true
        )
    }
}

private class CategoryGroup(
    @StringRes val titleRes: Int,
    val categories: List<String>,
    @StringRes val noteRes: Int? = null
)

private val CATEGORY_GROUPS = listOf(
    CategoryGroup(R.string.visual_blocking_group_explicit, VisualBlockingSettings.EXPLICIT_CATEGORIES),
    CategoryGroup(R.string.visual_blocking_group_suggestive, VisualBlockingSettings.SUGGESTIVE_CATEGORIES),
    CategoryGroup(
        R.string.visual_blocking_group_body_parts,
        VisualBlockingSettings.BODY_PART_CATEGORIES,
        noteRes = R.string.visual_blocking_group_body_parts_note
    )
)

// Rounded, because float products such as 0.29f * 100 (28.999998) fall just short of whole numbers.
private fun Float.asPercent(): Int = (this * 100).roundToInt()

@Composable
private fun CategoryGroupHeader(group: CategoryGroup) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(
            stringResource(group.titleRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        group.noteRes?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** An enabled category offers its own threshold; one that has it shows the value under its name. */
@Composable
private fun CategoryRow(
    category: String,
    selected: Boolean,
    override: Float?,
    onToggle: () -> Unit,
    onEditThreshold: () -> Unit
) {
    val label = nsfwCategoryLabel(category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = selected, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.padding(start = 8.dp).weight(1f)) {
            Text(label)
            if (selected && override != null) {
                Text(
                    stringResource(R.string.visual_blocking_custom_threshold, override.asPercent()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (selected) {
            IconButton(onClick = onEditThreshold) {
                Icon(
                    Icons.Outlined.Tune,
                    contentDescription = stringResource(R.string.visual_blocking_category_threshold_title, label),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
