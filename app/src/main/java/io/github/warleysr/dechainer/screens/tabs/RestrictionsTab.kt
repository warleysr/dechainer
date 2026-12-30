package io.github.warleysr.dechainer.screens.tabs

import android.os.UserManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.SystemRestrictions
import io.github.warleysr.dechainer.screens.common.NoDeviceOwnerPrivileges
import io.github.warleysr.dechainer.screens.common.PermanentBadge
import io.github.warleysr.dechainer.screens.common.RecoveryGate
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import io.github.warleysr.dechainer.viewmodels.RestrictionsViewModel

@Composable
fun RestrictionsTab(
    deviceOwnerViewModel: DeviceOwnerViewModel = viewModel(),
    restrictionsViewModel: RestrictionsViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    val recoveryGate = rememberRecoveryGate()

    if (!deviceOwnerViewModel.isDeviceOwner()) {
        NoDeviceOwnerPrivileges(navViewModel)
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                RestrictionAccordion(
                    title = stringResource(R.string.recommended_configs),
                    keys = restrictionsViewModel.recommendedKeys,
                    viewModel = restrictionsViewModel,
                    recoveryGate = recoveryGate,
                    defaultExpanded = true
                )

                Spacer(modifier = Modifier.height(16.dp))

                RestrictionAccordion(
                    title = stringResource(R.string.other_restrictions),
                    keys = restrictionsViewModel.otherKeys,
                    viewModel = restrictionsViewModel,
                    recoveryGate = recoveryGate,
                    defaultExpanded = false,
                    showSearch = true
                )
            }
            
            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    recoveryGate.change(restrictionsViewModel.isLoosening()) { restrictionsViewModel.applyChanges() }
                },
                enabled = restrictionsViewModel.hasPendingChanges(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Block,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.apply_restrictions),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }

    RecoveryGateDialog(recoveryGate)
}


@Composable
private fun RestrictionAccordion(
    title: String,
    keys: List<String>,
    viewModel: RestrictionsViewModel,
    recoveryGate: RecoveryGate,
    defaultExpanded: Boolean,
    showSearch: Boolean = false
) {
    var expanded by remember { mutableStateOf(defaultExpanded) }
    var searchQuery by remember { mutableStateOf("") }
    val context = LocalContext.current
    val permanentDpcKeys = remember(keys) {
        keys.filter { PermanentRestrictionsManager.isDpcPermanent(context, it) }.toSet()
    }

    val labelMap = remember(keys) {
        keys.associateWith { key ->
            SystemRestrictions.resolveStringRes(context, key)
        }
    }

    val filteredKeys = remember(keys, searchQuery, labelMap) {
        if (searchQuery.isEmpty()) {
            keys
        } else {
            val queryNorm = SystemRestrictions.normalizeForSearch(searchQuery)
            keys.filter { key ->
                val label = labelMap[key]?.let { context.getString(it) } ?: key
                SystemRestrictions.normalizeForSearch(label).contains(queryNorm) ||
                        SystemRestrictions.normalizeForSearch(key).contains(queryNorm)
            }
        }
    }

    val isAllEnabled = viewModel.isAllDraftsEnabled(filteredKeys)
    val enabledCount = keys.count { viewModel.draftRestrictions[it] == true }

    DechainerCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = isAllEnabled,
                    onCheckedChange = { checked ->
                        viewModel.toggleAllDrafts(filteredKeys, checked, permanentDpcKeys)
                        if (!checked && filteredKeys.any { it in permanentDpcKeys }) {
                            recoveryGate.showPermanentBlockedDialog()
                        }
                    }
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 6.dp)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = "$enabledCount/${keys.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 14.dp)
                ) {
                    HorizontalDivider(
                        modifier = Modifier.padding(bottom = 10.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    
                    if (showSearch) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            shape = RoundedCornerShape(14.dp),
                            placeholder = { Text(stringResource(R.string.search_restrictions)) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            singleLine = true
                        )
                    }

                    filteredKeys.forEach { key ->
                        val isPermanent = key in permanentDpcKeys
                        val isUnknownSources = key == UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY ||
                            key == UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES
                        val warningText = if (isUnknownSources) {
                            stringResource(R.string.disallow_install_unknown_sources_fdroid_warning)
                        } else {
                            null
                        }
                        val tooltipText = if (isUnknownSources) {
                            stringResource(R.string.disallow_install_unknown_sources_fdroid_tooltip)
                        } else {
                            null
                        }
                        RestrictionItem(
                            label = labelMap[key]?.let { stringResource(it) } ?: key,
                            value = key,
                            checked = viewModel.draftRestrictions[key] == true,
                            isApplied = viewModel.appliedRestrictions[key] == true,
                            isPermanent = isPermanent,
                            warningText = warningText,
                            tooltipText = tooltipText,
                            onCheckedChange = { checked ->
                                if (!checked && isPermanent) {
                                    recoveryGate.showPermanentBlockedDialog()
                                } else {
                                    viewModel.toggleDraft(key, checked)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestrictionItem(
    label: String,
    value: String,
    checked: Boolean,
    isApplied: Boolean,
    isPermanent: Boolean = false,
    warningText: String? = null,
    tooltipText: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (warningText != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = warningText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tooltipText != null) {
                        val tooltipState = rememberTooltipState(isPersistent = true)
                        val scope = rememberCoroutineScope()
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberRichTooltipPositionProvider(),
                            tooltip = {
                                RichTooltip {
                                    Text(text = tooltipText)
                                }
                            },
                            state = tooltipState
                        ) {
                            IconButton(
                                onClick = { scope.launch { tooltipState.show() } },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = tooltipText,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isPermanent) {
            PermanentBadge(modifier = Modifier.padding(start = 8.dp))
        } else if (isApplied) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.active),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}
