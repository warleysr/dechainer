package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.HiddenAppsManager
import io.github.warleysr.dechainer.models.AppItem
import io.github.warleysr.dechainer.screens.common.AppPickerDialog
import io.github.warleysr.dechainer.screens.common.NoDeviceOwnerPrivileges
import io.github.warleysr.dechainer.viewmodels.AppsViewModel
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel

@Composable
fun HideAppsScreen(
    deviceOwnerViewModel: DeviceOwnerViewModel = viewModel(),
    appsViewModel: AppsViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    if (!deviceOwnerViewModel.isDeviceOwner()) {
        NoDeviceOwnerPrivileges(navViewModel)
        return
    }

    val context = LocalContext.current
    var selectedPackages by remember { mutableStateOf(HiddenAppsManager.getSelectedPackages(context)) }
    var isHidingActive by remember { mutableStateOf(HiddenAppsManager.isHidingActive(context)) }
    var showAppPicker by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        selectedPackages = HiddenAppsManager.getSelectedPackages(context)
        isHidingActive = HiddenAppsManager.isHidingActive(context)
        if (appsViewModel.apps.isNotEmpty()) appsViewModel.loadApps()
        onPauseOrDispose { }
    }

    val appByPackage = remember(appsViewModel.apps) {
        appsViewModel.apps.associateBy { it.packageName }
    }

    val selectedAppsSorted = remember(selectedPackages, appByPackage) {
        selectedPackages.sortedBy { pkg ->
            appByPackage[pkg]?.name?.lowercase() ?: pkg.lowercase()
        }
    }

    fun refreshState() {
        selectedPackages = HiddenAppsManager.getSelectedPackages(context)
        isHidingActive = HiddenAppsManager.isHidingActive(context)
        appsViewModel.loadApps()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.hide_apps_explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }

        item {
            val containerColor = if (isHidingActive) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
            val contentColor = if (isHidingActive) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = containerColor,
                    contentColor = contentColor
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isHidingActive) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isHidingActive) {
                                    stringResource(R.string.hide_apps_status_hidden)
                                } else {
                                    stringResource(R.string.hide_apps_status_visible)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.hide_apps_selected_count, selectedPackages.size),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            HiddenAppsManager.toggleHiding(context)
                            refreshState()
                        },
                        enabled = selectedPackages.isNotEmpty() || isHidingActive,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isHidingActive) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (isHidingActive) {
                                stringResource(R.string.hide_apps_show_action)
                            } else {
                                stringResource(R.string.hide_apps_hide_action)
                            }
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.hide_apps_list_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { showAppPicker = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.select_apps))
                }
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        if (selectedAppsSorted.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.hide_apps_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            items(selectedAppsSorted, key = { it }) { pkg ->
                val app: AppItem? = appByPackage[pkg]
                ListItem(
                    headlineContent = {
                        Text(
                            text = app?.name ?: pkg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    supportingContent = {
                        Column {
                            Text(
                                text = pkg,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (app != null && (app.isHidden || app.isSuspended)) {
                                val note = when {
                                    app.isHidden && app.isSuspended ->
                                        "${stringResource(R.string.blocked)} • ${stringResource(R.string.suspended)}"
                                    app.isHidden -> stringResource(R.string.blocked)
                                    else -> stringResource(R.string.suspended)
                                }
                                Text(
                                    text = stringResource(R.string.hide_apps_restriction_active, note),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    },
                    leadingContent = app?.let { item ->
                        {
                            val iconBitmap = remember(item.packageName) { item.icon.toBitmap().asImageBitmap() }
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    },
                    trailingContent = {
                        IconButton(onClick = {
                            HiddenAppsManager.removePackage(context, pkg)
                            refreshState()
                        }) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.remove)
                            )
                        }
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            apps = appsViewModel.apps,
            isLoading = appsViewModel.isLoading,
            isSelected = { pkg -> pkg in selectedPackages },
            onToggle = { pkg ->
                if (pkg in selectedPackages) {
                    HiddenAppsManager.removePackage(context, pkg)
                } else {
                    HiddenAppsManager.addPackage(context, pkg)
                }
                refreshState()
            },
            onDismiss = { showAppPicker = false }
        )
    }
}
