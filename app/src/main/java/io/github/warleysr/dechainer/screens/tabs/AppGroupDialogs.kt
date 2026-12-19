package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.models.AppGroup
import io.github.warleysr.dechainer.models.AppItem
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.TimeLimit
import io.github.warleysr.dechainer.models.TimeWindows
import io.github.warleysr.dechainer.notifications.MediaSessionMonitorService
import io.github.warleysr.dechainer.screens.common.AppPickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GroupsManagementDialog(
    groups: List<AppGroup>,
    onDismiss: () -> Unit,
    onCreateGroup: () -> Unit,
    onSelectGroup: (AppGroup) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_groups)) },
        text = {
            Column {
                if (groups.isEmpty()) {
                    Text(stringResource(R.string.no_groups), style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 350.dp)) {
                        items(groups, key = { it.id }) { group ->
                            ListItem(
                                modifier = Modifier.clickable { onSelectGroup(group) },
                                headlineContent = { Text(group.name) },
                                supportingContent = {
                                    Column {
                                        Text(
                                            stringResource(R.string.group_apps_count, group.packageNames.size),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        if (group.timeLimit.isSet) {
                                            Text(
                                                stringResource(R.string.limit, timeLimitSummary(group.timeLimit)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (group.sessionLimit.isSet) {
                                            Text(
                                                stringResource(R.string.session_limit_row, sessionLimitSummary(group.sessionLimit)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (group.timeWindows.isNotEmpty()) {
                                            Text(
                                                stringResource(
                                                    R.string.time_windows_summary,
                                                    timeWindowsSummary(group.timeWindows, compact = false)
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary
                                            )
                                        }
                                        if (group.trackBackgroundMedia) {
                                            Text(
                                                stringResource(R.string.track_background_media_summary),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCreateGroup) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.new_group))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}

@Composable
fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_group)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(stringResource(R.string.group_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun GroupTimeLimitDialog(
    title: String,
    initialLimit: TimeLimit,
    onDismiss: () -> Unit,
    onConfirm: (TimeLimit) -> Unit
) {
    val limitState = rememberTimeLimitEditorState(initialLimit)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TimeLimitEditor(limitState)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(limitState.toTimeLimit()) }) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun GroupSessionLimitDialog(
    title: String,
    initialLimit: SessionLimit,
    onDismiss: () -> Unit,
    onConfirm: (SessionLimit) -> Unit
) {
    val sessionState = rememberSessionLimitEditorState(initialLimit)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SessionLimitEditor(sessionState)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(sessionState.toSessionLimit()) }) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun EditGroupDialog(
    group: AppGroup,
    allApps: List<AppItem>,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        limit: TimeLimit,
        sessionLimit: SessionLimit,
        windows: TimeWindows,
        packageNames: Set<String>,
        trackBackgroundMedia: Boolean
    ) -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(group.name) }
    var limit by remember { mutableStateOf(group.timeLimit) }
    var sessionLimit by remember { mutableStateOf(group.sessionLimit) }
    var windows by remember { mutableStateOf(group.timeWindows) }
    var trackBackgroundMedia by remember { mutableStateOf(group.trackBackgroundMedia) }
    val selectedPackages = remember { mutableStateListOf(*group.packageNames.toTypedArray()) }
    var showTimeLimitDialog by remember { mutableStateOf(false) }
    var showSessionLimitDialog by remember { mutableStateOf(false) }
    var showTimeWindowsDialog by remember { mutableStateOf(false) }
    var showAppPickerDialog by remember { mutableStateOf(false) }
    var showNotificationAccessDialog by remember { mutableStateOf(false) }

    val memberApps = remember(allApps, selectedPackages.toList()) {
        allApps.filter { it.packageName in selectedPackages }.sortedBy { it.name.lowercase() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.group_name)) }
            )
        },
        text = {
            Column {
                TextButton(onClick = { showTimeLimitDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Timer, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (limit.isSet)
                            stringResource(R.string.limit, timeLimitSummary(limit))
                        else stringResource(R.string.group_time_limit)
                    )
                }
                TextButton(onClick = { showSessionLimitDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.HourglassTop, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (sessionLimit.isSet)
                            stringResource(R.string.session_limit_row, sessionLimitSummary(sessionLimit))
                        else stringResource(R.string.group_session_limit)
                    )
                }
                TextButton(onClick = { showTimeWindowsDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Schedule, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (windows.isNotEmpty()) timeWindowsSummary(windows)
                        else stringResource(R.string.group_time_windows)
                    )
                }
                val onToggleBgMedia: (Boolean) -> Unit = { next ->
                    trackBackgroundMedia = next
                    if (next && !MediaSessionMonitorService.isEnabled(context)) {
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
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleBgMedia(!trackBackgroundMedia) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            stringResource(R.string.track_background_media),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            stringResource(R.string.track_background_media_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = trackBackgroundMedia,
                        onCheckedChange = onToggleBgMedia
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.group_members), style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { showAppPickerDialog = true }) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.add))
                    }
                }
                if (memberApps.isEmpty()) {
                    Text(stringResource(R.string.no_group_members), style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(memberApps, key = { it.packageName }) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Image(
                                    bitmap = app.icon.toBitmap().asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    app.name,
                                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                                )
                                IconButton(onClick = { selectedPackages.remove(app.packageName) }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.remove))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.delete_group), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    name.trim().ifBlank { group.name },
                    limit,
                    sessionLimit,
                    windows,
                    selectedPackages.toSet(),
                    trackBackgroundMedia
                )
            }) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (showTimeLimitDialog) {
        GroupTimeLimitDialog(
            title = stringResource(R.string.group_time_limit_dialog_title, name.ifBlank { group.name }),
            initialLimit = limit,
            onDismiss = { showTimeLimitDialog = false },
            onConfirm = {
                limit = it
                showTimeLimitDialog = false
            }
        )
    }

    if (showSessionLimitDialog) {
        GroupSessionLimitDialog(
            title = stringResource(R.string.group_session_limit_dialog_title, name.ifBlank { group.name }),
            initialLimit = sessionLimit,
            onDismiss = { showSessionLimitDialog = false },
            onConfirm = {
                sessionLimit = it
                showSessionLimitDialog = false
            }
        )
    }

    if (showTimeWindowsDialog) {
        TimeWindowsDialog(
            title = stringResource(R.string.group_time_windows_dialog_title, name.ifBlank { group.name }),
            initialWindows = windows,
            onDismiss = { showTimeWindowsDialog = false },
            onConfirm = {
                windows = it
                showTimeWindowsDialog = false
            }
        )
    }

    if (showAppPickerDialog) {
        AppPickerDialog(
            apps = allApps,
            isLoading = false,
            isSelected = { it in selectedPackages },
            onToggle = { pkg ->
                if (pkg in selectedPackages) selectedPackages.remove(pkg) else selectedPackages.add(pkg)
            },
            onDismiss = { showAppPickerDialog = false }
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
}

@Composable
fun AppGroupPickerDialog(
    app: AppItem,
    groups: List<AppGroup>,
    currentGroupId: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    onCreateNew: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.select_group_dialog_title, app.name)) },
        text = {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(null) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = currentGroupId == null, onClick = { onSelect(null) })
                    Text(stringResource(R.string.no_group))
                }
                groups.forEach { group ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(group.id) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = currentGroupId == group.id, onClick = { onSelect(group.id) })
                        Text(group.name)
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCreateNew) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.new_group))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
