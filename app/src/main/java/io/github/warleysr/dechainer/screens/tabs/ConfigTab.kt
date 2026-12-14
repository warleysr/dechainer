package io.github.warleysr.dechainer.screens.tabs

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Adb
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.NoAdultContent
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.Web
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.core.content.FileProvider
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.AccessibilityKeepAliveSettings
import io.github.warleysr.dechainer.data.BatteryOptimization
import io.github.warleysr.dechainer.data.CalendarDisguiseManager
import io.github.warleysr.dechainer.data.CrashLogRepository
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.notifications.AccessibilityKeepAliveService
import io.github.warleysr.dechainer.screens.common.GitHubUpdateDialog
import io.github.warleysr.dechainer.screens.common.PermanentBadge
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.RecoveryGenerateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.utils.LocaleUtils
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import kotlinx.coroutines.CoroutineScope
import rikka.shizuku.Shizuku
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ConfigTab(
    viewModel: DeviceOwnerViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    var showDnsDialog by remember { mutableStateOf(false) }
    var dnsErrorRes by remember { mutableStateOf<Int?>(null) }
    var isApplyingDns by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showKeyboardDialog by remember { mutableStateOf(false) }
    var showRecoveryDialog by remember { mutableStateOf(false) }
    val recoveryGate = rememberRecoveryGate()
    var showStartForcedRemovalDialog by remember { mutableStateOf(false) }
    var showCancelForcedRemovalDialog by remember { mutableStateOf(false) }
    var showFinishForcedRemovalDialog by remember { mutableStateOf(false) }
    var confirmForcedRemoval by remember { mutableStateOf(false) }
    var showGitHubUpdateDialog by remember { mutableStateOf(false) }
    var showEnableCalendarDisguiseDialog by remember { mutableStateOf(false) }
    var showCrashLogsDialog by remember { mutableStateOf(false) }
    var isExportingCrashLogs by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val shizukuNotRunningMsg = stringResource(R.string.shizuku_not_running)
    val ownerPrivilegesFirstMsg = stringResource(R.string.get_owner_privileges_first)
    val advancedBlockingRequiredMsg = stringResource(R.string.advanced_blocking_required)
    val crashLogsSavedMsg = stringResource(R.string.crash_logs_saved)
    val crashLogsExportErrorMsg = stringResource(R.string.crash_logs_export_error)
    val crashLogsClearedMsg = stringResource(R.string.crash_logs_cleared)
    val crashLogsShareChooserTitle = stringResource(R.string.crash_logs_share_chooser)

    var shuffleKeyboard by remember { mutableStateOf(SecurityManager.isShuffleKeyboardEnabled(context)) }
    var blockTorrents by remember { mutableStateOf(SecurityManager.isBlockTorrentsEnabled(context)) }
    var calendarDisguise by remember { mutableStateOf(CalendarDisguiseManager.isEnabled(context)) }
    var batteryExempt by remember { mutableStateOf(BatteryOptimization.isExempt(context)) }
    var crashLogCount by remember { mutableIntStateOf(CrashLogRepository.getCrashLogCount(context)) }
    var latestCrashTimestamp by remember { mutableStateOf(CrashLogRepository.getLatestCrashTimestamp(context)) }
    var hasAnyCrashLogs by remember { mutableStateOf(CrashLogRepository.hasAnyLogs(context)) }
    val refreshCrashLogState = {
        crashLogCount = CrashLogRepository.getCrashLogCount(context)
        latestCrashTimestamp = CrashLogRepository.getLatestCrashTimestamp(context)
        hasAnyCrashLogs = CrashLogRepository.hasAnyLogs(context)
    }
    val saveCrashLogsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isExportingCrashLogs = true
            val ok = withContext(Dispatchers.IO) {
                try {
                    val report = CrashLogRepository.buildExportReport(context)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(report.toByteArray(Charsets.UTF_8))
                    } != null
                } catch (_: Throwable) {
                    false
                }
            }
            isExportingCrashLogs = false
            showCrashLogsDialog = false
            snackbarHostState.showSnackbar(if (ok) crashLogsSavedMsg else crashLogsExportErrorMsg)
        }
    }
    LifecycleResumeEffect(Unit) {
        batteryExempt = BatteryOptimization.isExempt(context)
        refreshCrashLogState()
        onPauseOrDispose { }
    }

    val advancedBlocking = DechainerAccessibilityService.isRunning
    val permanentKeys = remember { PermanentRestrictionsManager.getPermanentKeys(context) }
    var persistentNotification by remember {
        mutableStateOf(AccessibilityKeepAliveSettings.isEnabled(context))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            AccessibilityKeepAliveService.start(context)
        }
    }

    var forcedRemovalRemaining by remember { mutableLongStateOf(SecurityManager.getForcedRemovalRemainingTime(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            forcedRemovalRemaining = SecurityManager.getForcedRemovalRemainingTime(context)
            kotlinx.coroutines.delay(60000.milliseconds)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.device_owner_state), PermanentRestrictionsManager.KEY_REMOVE_DEVICE_OWNER in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.device_owner_description)) },
                    leadingContent = { Icon(Icons.Outlined.Adb, "") },
                    trailingContent = {
                        val owner = viewModel.isDeviceOwner()
                        val badgeColor = if (owner) Color(26, 163, 63) else Color.Red
                        val badgeText = if (owner) stringResource(R.string.granted) else stringResource(R.string.not_granted)
                        Badge(containerColor = badgeColor, contentColor = Color.White) {
                            Text(badgeText, style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                    modifier = Modifier.clickable(onClick = { navViewModel.navigateTo("setup_device_owner") })
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.dns_settings), PermanentRestrictionsManager.KEY_DNS_SETTINGS in permanentKeys) },
                    supportingContent = { 
                        Text( stringResource(R.string.dns_description))
                    },
                    leadingContent = { Icon(Icons.Outlined.Dns, "") },
                    modifier = Modifier.clickable {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@clickable
                        }
                        dnsErrorRes = null
                        showDnsDialog = true
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.browser_restrictions), PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.browser_restrictions_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Web, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("browser_restrictions") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.activity_blocker), PermanentRestrictionsManager.KEY_ACTIVITY_BLOCKER in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.activity_blocker_description)) },
                    leadingContent = { Icon(Icons.Outlined.Accessibility, "") },
                    trailingContent = {
                        Switch(advancedBlocking, onCheckedChange = { checked ->
                            val hasSecureSettings = DechainerAccessibilityService.hasSecureSettingsPermission(context)
                            if (!hasSecureSettings && !Shizuku.pingBinder()) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(shizukuNotRunningMsg)
                                }
                                return@Switch
                            }
                            recoveryGate.changeForFeature(PermanentRestrictionsManager.KEY_ACTIVITY_BLOCKER, loosening = !checked) {
                                if (!checked) {
                                    AccessibilityKeepAliveService.stop(context)
                                    io.github.warleysr.dechainer.data.AccessibilityBootProtection.recordExpectedEnabled(context, false)
                                    DechainerAccessibilityService.prepareServiceDisable()
                                }
                                viewModel.changeAccessibilityPermission(checked)
                                if (checked) {
                                    batteryExempt = BatteryOptimization.isExempt(context)
                                }
                            }
                        })
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.persistent_notification)) },
                    supportingContent = { Text(stringResource(R.string.persistent_notification_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Shield, "") },
                    trailingContent = {
                        Switch(persistentNotification, onCheckedChange = { checked ->
                            if (checked && !advancedBlocking) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                                }
                                return@Switch
                            }
                            if (checked) {
                                persistentNotification = true
                                AccessibilityKeepAliveSettings.setEnabled(context, true)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                AccessibilityKeepAliveService.start(context)
                            } else {
                                recoveryGate.change(loosening = true) {
                                    persistentNotification = false
                                    AccessibilityKeepAliveSettings.setEnabled(context, false)
                                    AccessibilityKeepAliveService.stop(context)
                                }
                            }
                        })
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.blocked_activities), PermanentRestrictionsManager.KEY_BLOCKED_ACTIVITIES in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.blocked_activities_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Block, "") },
                    modifier = Modifier.clickable {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("activity_blocker")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.visual_blocking), PermanentRestrictionsManager.KEY_VISUAL_BLOCKING in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.visual_blocking_desc)) },
                    leadingContent = { Icon(Icons.Outlined.ImageSearch, "") },
                    modifier = Modifier.clickable {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("visual_blocking")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.blocked_words_feat), PermanentRestrictionsManager.KEY_BLOCKED_WORDS in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.blocked_words_feat_description)) },
                    leadingContent = { Icon(Icons.Outlined.NoAdultContent, "") },
                    modifier = Modifier.clickable {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("blocked_words")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.block_torrents), PermanentRestrictionsManager.KEY_BLOCK_TORRENTS in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.block_torrents_desc)) },
                    leadingContent = { Icon(Icons.Outlined.FileDownload, "") },
                    trailingContent = {
                        Switch(blockTorrents, onCheckedChange = { checked ->
                            if (checked && !advancedBlocking) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                                }
                                return@Switch
                            }
                            recoveryGate.changeForFeature(PermanentRestrictionsManager.KEY_BLOCK_TORRENTS, loosening = !checked) {
                                blockTorrents = checked
                                SecurityManager.setBlockTorrentsEnabled(context, checked)
                            }
                        })
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.permanent_restrictions)) },
                    leadingContent = { Icon(Icons.Outlined.Lock, "") },
                    supportingContent = { Text(stringResource(R.string.permanent_restrictions_desc)) },
                    trailingContent = if (permanentKeys.isNotEmpty()) {
                        {
                            Badge(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
                                Text(permanentKeys.size.toString())
                            }
                        }
                    } else null,
                    modifier = Modifier.clickable {
                        navViewModel.navigateTo("permanent_restrictions")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.impulse_lock), PermanentRestrictionsManager.KEY_IMPULSE_LOCK in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.impulse_lock_desc)) },
                    leadingContent = { Icon(Icons.Outlined.LockClock, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("impulse_lock") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.focus_mode), PermanentRestrictionsManager.KEY_FOCUS_MODE in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.focus_mode_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Timer, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("focus_mode") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { ConfigHeadline(stringResource(R.string.color_filter_settings), PermanentRestrictionsManager.KEY_COLOR_FILTER_SETTINGS in permanentKeys) },
                    supportingContent = { Text(stringResource(R.string.color_filter_settings_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Palette, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("color_filters") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.language_settings)) },
                    supportingContent = { Text(stringResource(R.string.language_description)) },
                    leadingContent = { Icon(Icons.Outlined.Language, "") },
                    modifier = Modifier.clickable { showLanguageDialog = true }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.hide_apps)) },
                    supportingContent = { Text(stringResource(R.string.hide_apps_desc)) },
                    leadingContent = { Icon(Icons.Outlined.VisibilityOff, "") },
                    modifier = Modifier.clickable {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("hide_apps")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.trusted_apps)) },
                    supportingContent = { Text(stringResource(R.string.trusted_apps_desc)) },
                    leadingContent = { Icon(Icons.Outlined.VerifiedUser, "") },
                    modifier = Modifier.clickable {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("trusted_apps")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.calendar_disguise)) },
                    supportingContent = { Text(stringResource(R.string.calendar_disguise_desc)) },
                    leadingContent = { Icon(Icons.Outlined.CalendarMonth, "") },
                    trailingContent = {
                        Switch(
                            checked = calendarDisguise,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    showEnableCalendarDisguiseDialog = true
                                } else {
                                    calendarDisguise = false
                                    CalendarDisguiseManager.setEnabled(context, false)
                                }
                            }
                        )
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.device_owner_texts)) },
                    supportingContent = { Text(stringResource(R.string.device_owner_texts_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Badge, "") },
                    modifier = Modifier.clickable {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@clickable
                        }
                        navViewModel.navigateTo("device_owner_texts")
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.usage_warning_settings)) },
                    supportingContent = { Text(stringResource(R.string.usage_warning_settings_desc)) },
                    leadingContent = { Icon(Icons.Outlined.NotificationsActive, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("usage_warning") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.stats_dashboard)) },
                    supportingContent = { Text(stringResource(R.string.stats_dashboard_desc)) },
                    leadingContent = { Icon(Icons.Outlined.BarChart, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("stats_dashboard") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.suspension_logs)) },
                    supportingContent = { Text(stringResource(R.string.suspension_logs_desc)) },
                    leadingContent = { Icon(Icons.Outlined.History, "") },
                    modifier = Modifier.clickable { navViewModel.navigateTo("suspension_logs") }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (!batteryExempt) {
                item {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.battery_optimization)) },
                        supportingContent = { Text(stringResource(R.string.battery_optimization_desc)) },
                        leadingContent = { Icon(Icons.Outlined.BatterySaver, "") },
                        modifier = Modifier.clickable { BatteryOptimization.request(context) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            item {
                val keyboardLabel = if (shuffleKeyboard)
                    stringResource(R.string.keyboard_shuffle)
                else
                    stringResource(R.string.keyboard_normal)
                ListItem(
                    headlineContent = { Text(stringResource(R.string.keyboard_type)) },
                    supportingContent = { Text(keyboardLabel) },
                    leadingContent = { Icon(Icons.Outlined.Keyboard, "") },
                    modifier = Modifier.clickable { showKeyboardDialog = true }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.change_recovery_code)) },
                    leadingContent = { Icon(Icons.Outlined.VpnKey, "") },
                    supportingContent = { Text(stringResource(R.string.change_recovery_code_desc)) },
                    modifier = Modifier.clickable {
                        recoveryGate.run { showRecoveryDialog = true }
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                val forcedRemovalText = if (forcedRemovalRemaining > 0) {
                    val hours = (forcedRemovalRemaining / (1000 * 60 * 60)).toInt()
                    val minutes = ((forcedRemovalRemaining / (1000 * 60)) % 60).toInt()
                    if (hours > 0) stringResource(R.string.time_hours_minutes, hours, minutes)
                    else stringResource(R.string.time_minutes, minutes)
                } else if (forcedRemovalRemaining == 0L) {
                    stringResource(R.string.active)
                } else null

                ListItem(
                    headlineContent = { Text(stringResource(R.string.forced_removal)) },
                    supportingContent = { Text(stringResource(R.string.forced_removal_desc)) },
                    leadingContent = { Icon(Icons.Outlined.LockClock, "") },
                    trailingContent = forcedRemovalText?.let { { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) } },
                    modifier = Modifier.clickable {
                        if (forcedRemovalRemaining < 0) showStartForcedRemovalDialog = true
                        else if (forcedRemovalRemaining == 0L) showFinishForcedRemovalDialog = true
                        else showCancelForcedRemovalDialog = true
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.crash_logs)) },
                    supportingContent = { Text(stringResource(R.string.crash_logs_desc)) },
                    leadingContent = { Icon(Icons.Outlined.BugReport, "") },
                    trailingContent = if (crashLogCount > 0) {
                        {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ) {
                                Text(crashLogCount.toString())
                            }
                        }
                    } else null,
                    modifier = Modifier.clickable {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                CrashLogRepository.captureHistoricalProcessExits(context)
                            }
                            refreshCrashLogState()
                            showCrashLogsDialog = true
                        }
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.app_update_check)) },
                    supportingContent = {
                        Text(stringResource(R.string.app_update_current_version, BuildConfig.VERSION_NAME))
                    },
                    leadingContent = { Icon(Icons.Outlined.SystemUpdate, "") },
                    modifier = Modifier.clickable { showGitHubUpdateDialog = true }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    if (showStartForcedRemovalDialog) {
        AlertDialog(
            onDismissRequest = { showStartForcedRemovalDialog = false },
            title = { Text(stringResource(R.string.forced_removal_dialog_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.forced_removal_dialog_text))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        SecurityManager.startForcedRemoval(context)
                        forcedRemovalRemaining = SecurityManager.getForcedRemovalRemainingTime(context)
                        showStartForcedRemovalDialog = false
                        confirmForcedRemoval = false
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartForcedRemovalDialog = false; confirmForcedRemoval = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showCancelForcedRemovalDialog) {
        AlertDialog(
            onDismissRequest = { showCancelForcedRemovalDialog = false },
            title = { Text(stringResource(R.string.forced_removal_cancel_dialog_title)) },
            text = { Text(stringResource(R.string.forced_removal_cancel_dialog_text)) },
            confirmButton = {
                TextButton(onClick = {
                    SecurityManager.cancelForcedRemoval(context)
                    forcedRemovalRemaining = -1L
                    showCancelForcedRemovalDialog = false
                }) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelForcedRemovalDialog = false }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    if (showFinishForcedRemovalDialog) {
        AlertDialog(
            onDismissRequest = { 
                showFinishForcedRemovalDialog = false
                confirmForcedRemoval = false
            },
            title = { Text(stringResource(R.string.forced_removal_finish_dialog_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.forced_removal_finish_dialog_text))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { confirmForcedRemoval = !confirmForcedRemoval }
                            .padding(top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = confirmForcedRemoval, onCheckedChange = { confirmForcedRemoval = it })
                        Text(stringResource(R.string.forced_removal_confirm_checkbox), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = confirmForcedRemoval,
                    onClick = {
                        PermanentRestrictionsManager.clearAll(context)
                        viewModel.removeDeviceOwner()
                        showFinishForcedRemovalDialog = false
                        confirmForcedRemoval = false
                        (context as? android.app.Activity)?.recreate()
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    SecurityManager.cancelForcedRemoval(context)
                    forcedRemovalRemaining = -1L
                    showFinishForcedRemovalDialog = false
                    confirmForcedRemoval = false
                }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showDnsDialog) {
        val currentDns = viewModel.getPrivateDNS()
        val externalScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        DnsSelectionDialog(
            currentDns = currentDns,
            errorRes = dnsErrorRes,
            isLoading = isApplyingDns,
            onDismiss = { if (!isApplyingDns) showDnsDialog = false },
            onApply = { host ->
                recoveryGate.runForFeature(PermanentRestrictionsManager.KEY_DNS_SETTINGS) {
                    dnsErrorRes = null
                    isApplyingDns = true
                    scope.launch {
                        val result = withTimeoutOrNull(15000.milliseconds) {
                            val deferred = externalScope.async {
                                viewModel.setPrivateDNS(host)
                            }
                            deferred.await()
                        }
                        isApplyingDns = false
                        if (result == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR) {
                            showDnsDialog = false
                        } else {
                            dnsErrorRes = when (result) {
                                DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> R.string.dns_error_not_serving
                                else -> R.string.dns_error_failure
                            }
                        }
                    }
                }
            }
        )
    }

    if (showLanguageDialog) {
        LanguageSelectionDialog(
            onDismiss = { showLanguageDialog = false },
            onApply = { languageCode ->
                LocaleUtils.setLocale(context, languageCode)
                showLanguageDialog = false
            }
        )
    }

    if (showKeyboardDialog) {
        KeyboardTypeDialog(
            currentShuffle = shuffleKeyboard,
            onDismiss = { showKeyboardDialog = false },
            onApply = { isShuffle ->
                val loosening = shuffleKeyboard && !isShuffle
                recoveryGate.change(loosening) {
                    shuffleKeyboard = isShuffle
                    SecurityManager.setShuffleKeyboardEnabled(context, isShuffle)
                    showKeyboardDialog = false
                }
                if (!loosening) showKeyboardDialog = false
            }
        )
    }

    if (showRecoveryDialog) {
        RecoveryGenerateDialog(
            onDismiss = { showRecoveryDialog = false },
            onConfirm = { code ->
                SecurityManager.saveRecoveryCode(context, code)
                showRecoveryDialog = false
            }
        )
    }

    if (showGitHubUpdateDialog) {
        GitHubUpdateDialog(onDismiss = { showGitHubUpdateDialog = false })
    }

    if (showCrashLogsDialog) {
        CrashLogsDialog(
            crashCount = crashLogCount,
            latestTimestamp = latestCrashTimestamp,
            hasAnyLogs = hasAnyCrashLogs,
            isExporting = isExportingCrashLogs,
            onDismiss = { if (!isExportingCrashLogs) showCrashLogsDialog = false },
            onShare = {
                scope.launch {
                    isExportingCrashLogs = true
                    val exportFile = withContext(Dispatchers.IO) {
                        try {
                            CrashLogRepository.writeExportFileToCache(context)
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    isExportingCrashLogs = false
                    if (exportFile == null) {
                        snackbarHostState.showSnackbar(crashLogsExportErrorMsg)
                        return@launch
                    }
                    try {
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            exportFile
                        )
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, exportFile.name)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        showCrashLogsDialog = false
                        context.startActivity(Intent.createChooser(shareIntent, crashLogsShareChooserTitle))
                    } catch (_: Throwable) {
                        snackbarHostState.showSnackbar(crashLogsExportErrorMsg)
                    }
                }
            },
            onSaveFile = {
                saveCrashLogsLauncher.launch(CrashLogRepository.suggestedExportFileName())
            },
            onClear = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        CrashLogRepository.clearAllLogs(context)
                    }
                    refreshCrashLogState()
                    showCrashLogsDialog = false
                    snackbarHostState.showSnackbar(crashLogsClearedMsg)
                }
            }
        )
    }

    if (showEnableCalendarDisguiseDialog) {
        AlertDialog(
            onDismissRequest = { showEnableCalendarDisguiseDialog = false },
            title = { Text(stringResource(R.string.calendar_disguise_enable_title)) },
            text = { Text(stringResource(R.string.calendar_disguise_enable_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        calendarDisguise = true
                        CalendarDisguiseManager.setEnabled(context, true)
                        showEnableCalendarDisguiseDialog = false
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEnableCalendarDisguiseDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
fun DnsSelectionDialog(
    currentDns: String?,
    errorRes: Int? = null,
    isLoading: Boolean = false,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    val options = listOf(
        "Cloudflare" to "family.cloudflare-dns.com",
        "AdGuard DNS" to "family.adguard-dns.com",
        "CleanBrowsing" to "adult-filter-dns.cleanbrowsing.org"
    )
    
    var selectedOption by remember { 
        mutableStateOf(
            when {
                options.any { it.second == currentDns } -> currentDns
                currentDns != null -> "custom"
                else -> null
            }
        )
    }
    var customHost by remember { mutableStateOf(if (selectedOption == "custom") currentDns ?: "" else "") }

    val isCustomValid = remember(customHost) {
        customHost.matches(Regex("^([a-z0-9]+(-[a-z0-9]+)*\\.)+[a-z]{2,}\$"))
    }

    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        title = { Text(stringResource(R.string.dns_settings)) },
        text = {
            Column {
                options.forEach { (name, host) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isLoading) { selectedOption = host }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedOption == host,
                            onClick = { selectedOption = host },
                            enabled = !isLoading
                        )
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(name, fontWeight = FontWeight.Bold)
                            Text(host, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isLoading) { selectedOption = "custom" }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selectedOption == "custom",
                        onClick = { selectedOption = "custom" },
                        enabled = !isLoading
                    )
                    Text(stringResource(R.string.custom), fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                }
                if (selectedOption == "custom") {
                    OutlinedTextField(
                        value = customHost,
                        onValueChange = { customHost = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        placeholder = { Text(stringResource(R.string.dns_host_hint)) },
                        singleLine = true,
                        enabled = !isLoading,
                        isError = !isCustomValid && customHost.isNotEmpty(),
                        supportingText = {
                            if (!isCustomValid && customHost.isNotEmpty()) {
                                Text(stringResource(R.string.invalid_dns_host))
                            }
                        }
                    )
                }
                if (errorRes != null) {
                    Text(
                        text = stringResource(errorRes),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            val canApply = selectedOption != null && (selectedOption != "custom" || isCustomValid) && !isLoading
            TextButton(
                enabled = canApply,
                onClick = { 
                    val finalHost = when(selectedOption) {
                        "custom" -> customHost
                        else -> selectedOption
                    }
                    onApply(finalHost!!)
                }
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.apply))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isLoading) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun LanguageSelectionDialog(
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    val context = LocalContext.current
    val currentLocale = LocaleUtils.getLocale(context)
    val options = listOf(
        "en" to "English",
        "pt" to "Português",
        "ar" to "العربية"
    )
    
    var selectedOption by remember { 
        mutableStateOf(options.firstOrNull { currentLocale.startsWith(it.first) }?.first ?: "en")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language_settings)) },
        text = {
            Column {
                options.forEach { (code, name) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedOption = code }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selectedOption == code, onClick = { selectedOption = code })
                        Text(name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onApply(selectedOption) }
            ) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun KeyboardTypeDialog(
    currentShuffle: Boolean,
    onDismiss: () -> Unit,
    onApply: (Boolean) -> Unit
) {
    var selectedShuffle by remember { mutableStateOf(currentShuffle) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keyboard_type)) },
        text = {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedShuffle = false }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = !selectedShuffle, onClick = { selectedShuffle = false })
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(stringResource(R.string.keyboard_normal), fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.keyboard_normal_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedShuffle = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selectedShuffle, onClick = { selectedShuffle = true })
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(stringResource(R.string.keyboard_shuffle), fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.keyboard_shuffle_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onApply(selectedShuffle) }) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun CrashLogsDialog(
    crashCount: Int,
    latestTimestamp: Long?,
    hasAnyLogs: Boolean,
    isExporting: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSaveFile: () -> Unit,
    onClear: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.crash_logs_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (crashCount > 0) {
                    Text(
                        text = stringResource(R.string.crash_logs_count, crashCount),
                        fontWeight = FontWeight.SemiBold
                    )
                    if (latestTimestamp != null) {
                        val formatted = remember(latestTimestamp) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(latestTimestamp))
                        }
                        Text(
                            text = stringResource(R.string.crash_logs_last_recorded, formatted),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(stringResource(R.string.crash_logs_empty))
                }

                Text(
                    text = stringResource(R.string.crash_logs_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onShare,
                    enabled = !isExporting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(stringResource(R.string.crash_logs_share))
                    }
                }

                OutlinedButton(
                    onClick = onSaveFile,
                    enabled = !isExporting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.crash_logs_save))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isExporting) {
                Text(stringResource(R.string.close))
            }
        },
        dismissButton = if (hasAnyLogs) {
            {
                TextButton(onClick = onClear, enabled = !isExporting) {
                    Text(
                        text = stringResource(R.string.crash_logs_clear),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        } else null
    )
}

@Composable
private fun ConfigHeadline(text: String, isPermanent: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, modifier = Modifier.weight(1f, fill = false))
        if (isPermanent) {
            Spacer(modifier = Modifier.width(8.dp))
            PermanentBadge()
        }
    }
}


