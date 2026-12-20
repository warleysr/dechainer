package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.BrowserRestrictionsManager
import io.github.warleysr.dechainer.models.AppGroup
import io.github.warleysr.dechainer.models.AppItem
import io.github.warleysr.dechainer.notifications.MediaSessionMonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.isLooserLimit
import io.github.warleysr.dechainer.screens.common.isLooserSessionLimit
import io.github.warleysr.dechainer.screens.common.isLooserRestrictions
import io.github.warleysr.dechainer.screens.common.isLooserWindows
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.viewmodels.AppsViewModel
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel

@Composable
fun AppManagementDialogs(
    selectedApp: AppItem?,
    onDismissSelectedApp: () -> Unit,
    viewModel: AppsViewModel = viewModel(),
    deviceOwnerViewModel: DeviceOwnerViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showTimeLimitDialog by remember { mutableStateOf<AppItem?>(null) }
    var showTimeWindowsDialog by remember { mutableStateOf<AppItem?>(null) }
    var showNoRestrictionsDialog by remember { mutableStateOf<AppItem?>(null) }
    var showGroupPickerDialog by remember { mutableStateOf<AppItem?>(null) }
    var showGroupsManagementDialog by remember { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var showEditGroupDialog by remember { mutableStateOf<AppGroup?>(null) }
    var showNotificationAccessDialog by remember { mutableStateOf(false) }
    val recoveryGate = rememberRecoveryGate()

    selectedApp?.let { snapshot ->
        val app = viewModel.apps.find { it.packageName == snapshot.packageName } ?: snapshot
        AppActionDialog(
            app = app,
            onDismiss = onDismissSelectedApp,
            onBlock = {
                recoveryGate.change(loosening = app.isHidden) { viewModel.blockApp(app.packageName, !app.isHidden) }
                onDismissSelectedApp()
            },
            onToggleUninstall = {
                recoveryGate.change(loosening = app.isUninstallBlocked) { viewModel.setUninstallBlocked(app.packageName, !app.isUninstallBlocked) }
                onDismissSelectedApp()
            },
            onToggleUpdateBlock = {
                recoveryGate.change(loosening = app.isUpdateBlocked) { viewModel.setUpdateBlocked(app.packageName, !app.isUpdateBlocked) }
                onDismissSelectedApp()
            },
            onSuspend = {
                recoveryGate.change(loosening = app.isSuspended) { viewModel.suspendApp(app.packageName, !app.isSuspended) }
                onDismissSelectedApp()
            },
            onSetTimeLimit = {
                showTimeLimitDialog = app
            },
            onSetTimeWindows = {
                showTimeWindowsDialog = app
            },
            onToggleBackgroundMedia = { enabled ->
                recoveryGate.change(loosening = app.trackBackgroundMedia && !enabled) {
                    viewModel.setAppTrackBackgroundMedia(app.packageName, enabled)
                }
                if (enabled && !MediaSessionMonitorService.isEnabled(context)) {
                    scope.launch {
                        val granted = withContext(Dispatchers.IO) {
                            MediaSessionMonitorService.grantViaShizuku(context)
                        }
                        if (granted) {
                            DechainerAccessibilityService.syncBackgroundMedia()
                        } else {
                            showNotificationAccessDialog = true
                        }
                    }
                }
            },
            onSetGroup = {
                showGroupPickerDialog = app
            },
            currentGroupName = viewModel.groupFor(app.packageName)?.name,
            onManageRestrictions = {
                val available = deviceOwnerViewModel.getAvailableRestrictions(app.packageName)
                    .filter { !BrowserRestrictionsManager.isHiddenFromManagedConfigurations(it.key) }
                if (available.isEmpty()) {
                    showNoRestrictionsDialog = app
                } else {
                    navViewModel.navigateToAppRestrictions(app)
                    onDismissSelectedApp()
                }
            }
        )
    }

    showTimeLimitDialog?.let { snapshot ->
        val app = viewModel.apps.find { it.packageName == snapshot.packageName } ?: snapshot
        TimeLimitDialog(
            app = app,
            onDismiss = { showTimeLimitDialog = null },
            onConfirm = { limit, sessionLimit, reopeningSeconds ->
                recoveryGate.change(
                    isLooserLimit(app.timeLimit, limit) ||
                        isLooserSessionLimit(app.sessionLimit, sessionLimit) ||
                        reopeningSeconds < app.reopeningSeconds
                ) {
                    viewModel.setAppTimeLimit(app.packageName, limit)
                    viewModel.setAppSessionLimit(app.packageName, sessionLimit)
                    viewModel.setAppReopenTime(app.packageName, reopeningSeconds)
                }
                showTimeLimitDialog = null
            }
        )
    }

    showTimeWindowsDialog?.let { snapshot ->
        val app = viewModel.apps.find { it.packageName == snapshot.packageName } ?: snapshot
        TimeWindowsDialog(
            title = stringResource(R.string.time_windows_dialog_title, app.name),
            initialWindows = app.timeWindows,
            onDismiss = { showTimeWindowsDialog = null },
            onConfirm = { windows ->
                recoveryGate.change(isLooserWindows(app.timeWindows, windows)) {
                    viewModel.setAppTimeWindows(app.packageName, windows)
                }
                showTimeWindowsDialog = null
            }
        )
    }



    showNoRestrictionsDialog?.let { app ->
        AlertDialog(
            onDismissRequest = { showNoRestrictionsDialog = null },
            title = { Text(app.name) },
            text = { Text(stringResource(R.string.no_restrictions_available, app.name)) },
            confirmButton = {
                TextButton(onClick = { showNoRestrictionsDialog = null }) {
                    Text(stringResource(R.string.confirm))
                }
            }
        )
    }

    showGroupPickerDialog?.let { app ->
        AppGroupPickerDialog(
            app = app,
            groups = viewModel.groups,
            currentGroupId = viewModel.groupFor(app.packageName)?.id,
            onDismiss = { showGroupPickerDialog = null },
            onSelect = { groupId ->
                val leaving = viewModel.groupFor(app.packageName)?.id.let { it != null && it != groupId }
                recoveryGate.change(leaving) { viewModel.setPackageGroup(app.packageName, groupId) }
                showGroupPickerDialog = null
            },
            onCreateNew = {
                showGroupPickerDialog = null
                showCreateGroupDialog = true
            }
        )
    }

    if (showGroupsManagementDialog) {
        GroupsManagementDialog(
            groups = viewModel.groups,
            onDismiss = { showGroupsManagementDialog = false },
            onCreateGroup = {
                showGroupsManagementDialog = false
                showCreateGroupDialog = true
            },
            onSelectGroup = { group ->
                showGroupsManagementDialog = false
                showEditGroupDialog = group
            }
        )
    }

    if (showCreateGroupDialog) {
        CreateGroupDialog(
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = { name ->
                viewModel.createGroup(name)
                showCreateGroupDialog = false
            }
        )
    }

    showEditGroupDialog?.let { group ->
        EditGroupDialog(
            group = group,
            allApps = viewModel.apps,
            onDismiss = { showEditGroupDialog = null },
            onSave = { name, limit, sessionLimit, windows, packageNames, trackBackgroundMedia ->
                val loosening = isLooserLimit(group.timeLimit, limit) ||
                    isLooserSessionLimit(group.sessionLimit, sessionLimit) ||
                    isLooserWindows(group.timeWindows, windows) ||
                    !packageNames.containsAll(group.packageNames) ||
                    (group.trackBackgroundMedia && !trackBackgroundMedia)
                recoveryGate.change(loosening) {
                    if (name != group.name) viewModel.renameGroup(group.id, name)
                    viewModel.setGroupTimeLimit(group.id, limit)
                    viewModel.setGroupSessionLimit(group.id, sessionLimit)
                    viewModel.setGroupTimeWindows(group.id, windows)
                    viewModel.setGroupPackages(group.id, packageNames)
                    viewModel.setGroupTrackBackgroundMedia(group.id, trackBackgroundMedia)
                }
                showEditGroupDialog = null
            },
            onDelete = {
                recoveryGate.run { viewModel.deleteGroup(group.id) }
                showEditGroupDialog = null
            }
        )
    }

    if (showNotificationAccessDialog) {
        NotificationAccessDialog(
            onDismiss = { showNotificationAccessDialog = false },
            onOpenSettings = {
                showNotificationAccessDialog = false
                MediaSessionMonitorService.openSettings(context)
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}
