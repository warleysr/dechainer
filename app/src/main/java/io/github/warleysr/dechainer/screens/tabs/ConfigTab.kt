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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Adb
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.ImportExport
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.NoAdultContent
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.Web
import androidx.core.content.FileProvider
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.SettingsGroupDivider
import io.github.warleysr.dechainer.ui.theme.SettingsGroupItem
import io.github.warleysr.dechainer.ui.theme.SettingsItemTitle
import io.github.warleysr.dechainer.ui.theme.SettingsSectionHeader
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
import io.github.warleysr.dechainer.data.QuarantineManager
import io.github.warleysr.dechainer.data.SystemRestrictions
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
    val disableQuarantineFirstMsg = stringResource(R.string.disable_quarantine_first)
    val crashLogsSavedMsg = stringResource(R.string.crash_logs_saved)
    val crashLogsExportErrorMsg = stringResource(R.string.crash_logs_export_error)
    val crashLogsClearedMsg = stringResource(R.string.crash_logs_cleared)
    val crashLogsShareChooserTitle = stringResource(R.string.crash_logs_share_chooser)

    var shuffleKeyboard by remember { mutableStateOf(SecurityManager.isShuffleKeyboardEnabled(context)) }
    var blockTorrents by remember { mutableStateOf(SecurityManager.isBlockTorrentsEnabled(context)) }
    var playStoreRatingCheck by remember { mutableStateOf(SecurityManager.isPlayStoreRatingCheckEnabled(context)) }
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
    var permanentKeys by remember { mutableStateOf(PermanentRestrictionsManager.getPermanentKeys(context)) }
    var pendingImportRemaining by remember { mutableLongStateOf(PermanentRestrictionsManager.getPendingImportRemainingTime(context)) }
    LifecycleResumeEffect(Unit) {
        batteryExempt = BatteryOptimization.isExempt(context)
        refreshCrashLogState()
        PermanentRestrictionsManager.applyPendingImportWithDefaults(context)
        permanentKeys = PermanentRestrictionsManager.getPermanentKeys(context)
        pendingImportRemaining = PermanentRestrictionsManager.getPendingImportRemainingTime(context)
        onPauseOrDispose { }
    }

    val advancedBlocking = DechainerAccessibilityService.isRunning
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

    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = remember(searchQuery) { SystemRestrictions.normalizeForSearch(searchQuery.trim()) }
    fun matches(title: String, desc: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        return SystemRestrictions.normalizeForSearch(title).contains(normalizedQuery) ||
            SystemRestrictions.normalizeForSearch(desc).contains(normalizedQuery)
    }

    val chevron: @Composable () -> Unit = {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }

    // Build searchable sections so filtering hides empty sections and avoids dangling dividers.
    val protectionItems = buildList<@Composable () -> Unit> {
        val ownerTitle = stringResource(R.string.device_owner_state)
        val ownerDesc = stringResource(R.string.device_owner_description)
        if (matches(ownerTitle, ownerDesc)) {
            add {
                val owner = viewModel.isDeviceOwner()
                val statusColor = if (owner) Color(0xFF1F8A4C) else MaterialTheme.colorScheme.error
                SettingsGroupItem(
                    icon = Icons.Outlined.Adb,
                    headline = {
                        ConfigHeadline(
                            ownerTitle,
                            PermanentRestrictionsManager.KEY_REMOVE_DEVICE_OWNER in permanentKeys
                        )
                    },
                    supportingText = ownerDesc,
                    trailingContent = {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = statusColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = stringResource(if (owner) R.string.granted else R.string.not_granted),
                                style = MaterialTheme.typography.labelMedium,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    },
                    onClick = { navViewModel.navigateTo("setup_device_owner") }
                )
            }
        }
        val advTitle = stringResource(R.string.activity_blocker)
        val advDesc = stringResource(R.string.activity_blocker_description)
        if (matches(advTitle, advDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Accessibility,
                    headline = {
                        ConfigHeadline(
                            advTitle,
                            PermanentRestrictionsManager.KEY_ACTIVITY_BLOCKER in permanentKeys
                        )
                    },
                    supportingText = advDesc,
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
            }
        }
        val notifTitle = stringResource(R.string.persistent_notification)
        val notifDesc = stringResource(R.string.persistent_notification_desc)
        if (matches(notifTitle, notifDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Shield,
                    headline = { SettingsItemTitle(notifTitle) },
                    supportingText = notifDesc,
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
            }
        }
        val permTitle = stringResource(R.string.permanent_restrictions)
        val permDesc = stringResource(R.string.permanent_restrictions_desc)
        if (matches(permTitle, permDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Lock,
                    headline = { SettingsItemTitle(permTitle) },
                    supportingText = permDesc,
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (permanentKeys.isNotEmpty()) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ) {
                                    Text(permanentKeys.size.toString())
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            chevron()
                        }
                    },
                    onClick = { navViewModel.navigateTo("permanent_restrictions") }
                )
            }
        }
    }

    val contentNetworkItems = buildList<@Composable () -> Unit> {
        val dnsTitle = stringResource(R.string.dns_settings)
        val dnsDesc = stringResource(R.string.dns_description)
        if (matches(dnsTitle, dnsDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Dns,
                    headline = {
                        ConfigHeadline(
                            dnsTitle,
                            PermanentRestrictionsManager.KEY_DNS_SETTINGS in permanentKeys
                        )
                    },
                    supportingText = dnsDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@SettingsGroupItem
                        }
                        dnsErrorRes = null
                        showDnsDialog = true
                    }
                )
            }
        }
        val browserTitle = stringResource(R.string.browser_restrictions)
        val browserDesc = stringResource(R.string.browser_restrictions_desc)
        if (matches(browserTitle, browserDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Web,
                    headline = {
                        ConfigHeadline(
                            browserTitle,
                            PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS in permanentKeys
                        )
                    },
                    supportingText = browserDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("browser_restrictions") }
                )
            }
        }
        val visualTitle = stringResource(R.string.visual_blocking)
        val visualDesc = stringResource(R.string.visual_blocking_desc)
        if (matches(visualTitle, visualDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.ImageSearch,
                    headline = {
                        ConfigHeadline(
                            visualTitle,
                            PermanentRestrictionsManager.KEY_VISUAL_BLOCKING in permanentKeys
                        )
                    },
                    supportingText = visualDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("visual_blocking")
                    }
                )
            }
        }
        val wordsTitle = stringResource(R.string.blocked_words_feat)
        val wordsDesc = stringResource(R.string.blocked_words_feat_description)
        if (matches(wordsTitle, wordsDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.NoAdultContent,
                    headline = {
                        ConfigHeadline(
                            wordsTitle,
                            PermanentRestrictionsManager.KEY_BLOCKED_WORDS in permanentKeys
                        )
                    },
                    supportingText = wordsDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("blocked_words")
                    }
                )
            }
        }
        val actTitle = stringResource(R.string.blocked_activities)
        val actDesc = stringResource(R.string.blocked_activities_desc)
        if (matches(actTitle, actDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Block,
                    headline = {
                        ConfigHeadline(
                            actTitle,
                            PermanentRestrictionsManager.KEY_BLOCKED_ACTIVITIES in permanentKeys
                        )
                    },
                    supportingText = actDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!advancedBlocking) {
                            scope.launch {
                                snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("activity_blocker")
                    }
                )
            }
        }
        val torrentTitle = stringResource(R.string.block_torrents)
        val torrentDesc = stringResource(R.string.block_torrents_desc)
        if (matches(torrentTitle, torrentDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.FileDownload,
                    headline = {
                        ConfigHeadline(
                            torrentTitle,
                            PermanentRestrictionsManager.KEY_BLOCK_TORRENTS in permanentKeys
                        )
                    },
                    supportingText = torrentDesc,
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
            }
        }
        val playStoreRatingTitle = stringResource(R.string.play_store_rating_check)
        val playStoreRatingDesc = stringResource(R.string.play_store_rating_check_desc)
        if (matches(playStoreRatingTitle, playStoreRatingDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.VerifiedUser,
                    headline = {
                        ConfigHeadline(playStoreRatingTitle, false)
                    },
                    supportingText = playStoreRatingDesc,
                    trailingContent = {
                        Switch(playStoreRatingCheck, onCheckedChange = { checked ->
                            if (checked && !advancedBlocking) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(advancedBlockingRequiredMsg)
                                }
                                return@Switch
                            }
                            if (!checked && QuarantineManager.isEnabled(context)) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(disableQuarantineFirstMsg)
                                }
                                return@Switch
                            }
                            recoveryGate.change(loosening = !checked) {
                                playStoreRatingCheck = checked
                                SecurityManager.setPlayStoreRatingCheckEnabled(context, checked)
                            }
                        })
                    }
                )
            }
        }
        val quarantineTitle = stringResource(R.string.quarantine_mode)
        val quarantineDesc = stringResource(R.string.quarantine_mode_desc)
        if (matches(quarantineTitle, quarantineDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Shield,
                    headline = {
                        ConfigHeadline(
                            quarantineTitle,
                            PermanentRestrictionsManager.KEY_QUARANTINE_MODE in permanentKeys
                        )
                    },
                    supportingText = quarantineDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("quarantine_mode") }
                )
            }
        }
        val patchedApkTitle = stringResource(R.string.patched_apk_enforcer)
        val patchedApkDesc = stringResource(R.string.patched_apk_enforcer_desc)
        if (matches(patchedApkTitle, patchedApkDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Extension,
                    headline = {
                        ConfigHeadline(
                            patchedApkTitle,
                            PermanentRestrictionsManager.KEY_PATCHED_APK_ENFORCER in permanentKeys
                        )
                    },
                    supportingText = patchedApkDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("patched_apk_enforcer")
                    }
                )
            }
        }
    }

    val wellbeingItems = buildList<@Composable () -> Unit> {
        val impulseTitle = stringResource(R.string.impulse_lock)
        val impulseDesc = stringResource(R.string.impulse_lock_desc)
        if (matches(impulseTitle, impulseDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.LockClock,
                    headline = {
                        ConfigHeadline(
                            impulseTitle,
                            PermanentRestrictionsManager.KEY_IMPULSE_LOCK in permanentKeys
                        )
                    },
                    supportingText = impulseDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("impulse_lock") }
                )
            }
        }
        val focusTitle = stringResource(R.string.focus_mode)
        val focusDesc = stringResource(R.string.focus_mode_desc)
        if (matches(focusTitle, focusDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Timer,
                    headline = {
                        ConfigHeadline(
                            focusTitle,
                            PermanentRestrictionsManager.KEY_FOCUS_MODE in permanentKeys
                        )
                    },
                    supportingText = focusDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("focus_mode") }
                )
            }
        }
        val colorTitle = stringResource(R.string.color_filter_settings)
        val colorDesc = stringResource(R.string.color_filter_settings_desc)
        if (matches(colorTitle, colorDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Palette,
                    headline = {
                        ConfigHeadline(
                            colorTitle,
                            PermanentRestrictionsManager.KEY_COLOR_FILTER_SETTINGS in permanentKeys
                        )
                    },
                    supportingText = colorDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("color_filters") }
                )
            }
        }
        val warnTitle = stringResource(R.string.usage_warning_settings)
        val warnDesc = stringResource(R.string.usage_warning_settings_desc)
        if (matches(warnTitle, warnDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.NotificationsActive,
                    headline = { SettingsItemTitle(warnTitle) },
                    supportingText = warnDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("usage_warning") }
                )
            }
        }
        val statsTitle = stringResource(R.string.stats_dashboard)
        val statsDesc = stringResource(R.string.stats_dashboard_desc)
        if (matches(statsTitle, statsDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.BarChart,
                    headline = { SettingsItemTitle(statsTitle) },
                    supportingText = statsDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("stats_dashboard") }
                )
            }
        }
    }

    val privacyItems = buildList<@Composable () -> Unit> {
        val hideTitle = stringResource(R.string.hide_apps)
        val hideDesc = stringResource(R.string.hide_apps_desc)
        if (matches(hideTitle, hideDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.VisibilityOff,
                    headline = { SettingsItemTitle(hideTitle) },
                    supportingText = hideDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("hide_apps")
                    }
                )
            }
        }
        val trustedTitle = stringResource(R.string.trusted_apps)
        val trustedDesc = stringResource(R.string.trusted_apps_desc)
        if (matches(trustedTitle, trustedDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.VerifiedUser,
                    headline = { SettingsItemTitle(trustedTitle) },
                    supportingText = trustedDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("trusted_apps")
                    }
                )
            }
        }
        val calTitle = stringResource(R.string.calendar_disguise)
        val calDesc = stringResource(R.string.calendar_disguise_desc)
        if (matches(calTitle, calDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.CalendarMonth,
                    headline = { SettingsItemTitle(calTitle) },
                    supportingText = calDesc,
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
            }
        }
        val textsTitle = stringResource(R.string.device_owner_texts)
        val textsDesc = stringResource(R.string.device_owner_texts_desc)
        if (matches(textsTitle, textsDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Badge,
                    headline = { SettingsItemTitle(textsTitle) },
                    supportingText = textsDesc,
                    trailingContent = chevron,
                    onClick = {
                        if (!viewModel.isDeviceOwner()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(ownerPrivilegesFirstMsg)
                            }
                            return@SettingsGroupItem
                        }
                        navViewModel.navigateTo("device_owner_texts")
                    }
                )
            }
        }
    }

    val preferencesItems = buildList<@Composable () -> Unit> {
        val appearanceTitle = stringResource(R.string.appearance_settings)
        val appearanceDesc = stringResource(R.string.appearance_settings_desc)
        if (matches(appearanceTitle, appearanceDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.ColorLens,
                    headline = { SettingsItemTitle(appearanceTitle) },
                    supportingText = appearanceDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("appearance") }
                )
            }
        }
        val langTitle = stringResource(R.string.language_settings)
        val langDesc = stringResource(R.string.language_description)
        if (matches(langTitle, langDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Language,
                    headline = { SettingsItemTitle(langTitle) },
                    supportingText = langDesc,
                    trailingContent = chevron,
                    onClick = { showLanguageDialog = true }
                )
            }
        }
        val kbTitle = stringResource(R.string.keyboard_type)
        val kbLabel = if (shuffleKeyboard)
            stringResource(R.string.keyboard_shuffle)
        else
            stringResource(R.string.keyboard_normal)
        if (matches(kbTitle, kbLabel)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.Keyboard,
                    headline = { SettingsItemTitle(kbTitle) },
                    supportingText = kbLabel,
                    trailingContent = chevron,
                    onClick = { showKeyboardDialog = true }
                )
            }
        }
        if (!batteryExempt) {
            val battTitle = stringResource(R.string.battery_optimization)
            val battDesc = stringResource(R.string.battery_optimization_desc)
            if (matches(battTitle, battDesc)) {
                add {
                    SettingsGroupItem(
                        icon = Icons.Outlined.BatterySaver,
                        headline = { SettingsItemTitle(battTitle) },
                        supportingText = battDesc,
                        trailingContent = chevron,
                        onClick = { BatteryOptimization.request(context) }
                    )
                }
            }
        }
    }

    val securityDiagnosticsItems = buildList<@Composable () -> Unit> {
        val recTitle = stringResource(R.string.change_recovery_code)
        val recDesc = stringResource(R.string.change_recovery_code_desc)
        if (matches(recTitle, recDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.VpnKey,
                    headline = { SettingsItemTitle(recTitle) },
                    supportingText = recDesc,
                    trailingContent = chevron,
                    onClick = {
                        recoveryGate.run { showRecoveryDialog = true }
                    }
                )
            }
        }
        val backupTitle = stringResource(R.string.config_backup_title)
        val backupDesc = stringResource(R.string.config_backup_desc)
        if (matches(backupTitle, backupDesc)) {
            add {
                val pendingText = if (pendingImportRemaining > 0L) {
                    val hours = (pendingImportRemaining / (1000 * 60 * 60)).toInt()
                    val minutes = ((pendingImportRemaining / (1000 * 60)) % 60).toInt()
                    if (hours > 0) stringResource(R.string.time_hours_minutes, hours, minutes)
                    else stringResource(R.string.time_minutes, minutes)
                } else null
                SettingsGroupItem(
                    icon = Icons.Outlined.ImportExport,
                    headline = { SettingsItemTitle(backupTitle) },
                    supportingText = backupDesc,
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (pendingText != null) {
                                Text(
                                    text = pendingText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            chevron()
                        }
                    },
                    onClick = {
                        navViewModel.navigateTo("config_backup")
                    }
                )
            }
        }
        val forcedTitle = stringResource(R.string.forced_removal)
        val forcedDesc = stringResource(R.string.forced_removal_desc)
        if (matches(forcedTitle, forcedDesc)) {
            add {
                val forcedRemovalText = if (forcedRemovalRemaining > 0) {
                    val hours = (forcedRemovalRemaining / (1000 * 60 * 60)).toInt()
                    val minutes = ((forcedRemovalRemaining / (1000 * 60)) % 60).toInt()
                    if (hours > 0) stringResource(R.string.time_hours_minutes, hours, minutes)
                    else stringResource(R.string.time_minutes, minutes)
                } else if (forcedRemovalRemaining == 0L) {
                    stringResource(R.string.active)
                } else null
                SettingsGroupItem(
                    icon = Icons.Outlined.LockClock,
                    headline = { SettingsItemTitle(forcedTitle) },
                    supportingText = forcedDesc,
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (forcedRemovalText != null) {
                                Text(
                                    text = forcedRemovalText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            chevron()
                        }
                    },
                    onClick = {
                        if (forcedRemovalRemaining < 0) showStartForcedRemovalDialog = true
                        else if (forcedRemovalRemaining == 0L) showFinishForcedRemovalDialog = true
                        else showCancelForcedRemovalDialog = true
                    }
                )
            }
        }
        val logsTitle = stringResource(R.string.suspension_logs)
        val logsDesc = stringResource(R.string.suspension_logs_desc)
        if (matches(logsTitle, logsDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.History,
                    headline = { SettingsItemTitle(logsTitle) },
                    supportingText = logsDesc,
                    trailingContent = chevron,
                    onClick = { navViewModel.navigateTo("suspension_logs") }
                )
            }
        }
        val crashTitle = stringResource(R.string.crash_logs)
        val crashDesc = stringResource(R.string.crash_logs_desc)
        if (matches(crashTitle, crashDesc)) {
            add {
                SettingsGroupItem(
                    icon = Icons.Outlined.BugReport,
                    headline = { SettingsItemTitle(crashTitle) },
                    supportingText = crashDesc,
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (crashLogCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ) {
                                    Text(crashLogCount.toString())
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            chevron()
                        }
                    },
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                CrashLogRepository.captureHistoricalProcessExits(context)
                            }
                            refreshCrashLogState()
                            showCrashLogsDialog = true
                        }
                    }
                )
            }
        }
        if (BuildConfig.ENABLE_GITHUB_UPDATER) {
            val updateTitle = stringResource(R.string.app_update_check)
            val updateDesc = stringResource(R.string.app_update_current_version, BuildConfig.VERSION_NAME)
            if (matches(updateTitle, updateDesc)) {
                add {
                    SettingsGroupItem(
                        icon = Icons.Outlined.SystemUpdate,
                        headline = { SettingsItemTitle(updateTitle) },
                        supportingText = updateDesc,
                        trailingContent = chevron,
                        onClick = { showGitHubUpdateDialog = true }
                    )
                }
            }
        }
    }

    val sections = listOf(
        Pair(stringResource(R.string.config_section_protection), protectionItems),
        Pair(stringResource(R.string.config_section_content_network), contentNetworkItems),
        Pair(stringResource(R.string.config_section_wellbeing), wellbeingItems),
        Pair(stringResource(R.string.config_section_privacy), privacyItems),
        Pair(stringResource(R.string.config_section_preferences), preferencesItems),
        Pair(stringResource(R.string.config_section_security_diagnostics), securityDiagnosticsItems)
    ).filter { it.second.isNotEmpty() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(stringResource(R.string.search_config)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = null)
                        }
                    }
                } else null,
                singleLine = true
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)
            ) {
                if (sections.isEmpty()) {
                    item {
                        DechainerCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.search_config_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                } else {
                    sections.forEach { (sectionTitle, items) ->
                        item(key = sectionTitle) {
                            SettingsSectionHeader(
                                title = sectionTitle,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                            DechainerCard(modifier = Modifier.fillMaxWidth()) {
                                items.forEachIndexed { index, renderItem ->
                                    if (index > 0) SettingsGroupDivider()
                                    renderItem()
                                }
                            }
                        }
                    }
                }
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

    if (BuildConfig.ENABLE_GITHUB_UPDATER && showGitHubUpdateDialog) {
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
        "es" to "Español",
        "fr" to "Français",
        "de" to "Deutsch",
        "ar" to "العربية",
        "si" to "සිංහල"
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigHeadline(text: String, isPermanent: Boolean) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        SettingsItemTitle(text)
        if (isPermanent) {
            PermanentBadge()
        }
    }
}


