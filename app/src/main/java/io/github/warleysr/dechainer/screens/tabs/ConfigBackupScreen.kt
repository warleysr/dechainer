package io.github.warleysr.dechainer.screens.tabs

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ConfigBackupManager
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.SystemRestrictions
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ConfigBackupScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val recoveryGate = rememberRecoveryGate()

    var isBusy by remember { mutableStateOf(false) }
    var pendingRemaining by remember { mutableLongStateOf(PermanentRestrictionsManager.getPendingImportRemainingTime(context)) }
    var pendingKeys by remember { mutableStateOf(PermanentRestrictionsManager.getPendingImportKeys(context)) }
    var currentPermanentKeys by remember { mutableStateOf(PermanentRestrictionsManager.getPermanentKeys(context)) }
    var showCancelPendingDialog by remember { mutableStateOf(false) }
    var importResult by remember { mutableStateOf<ConfigBackupManager.ImportOutcome.Success?>(null) }

    val exportSavedMsg = stringResource(R.string.config_backup_export_saved)
    val exportErrorMsg = stringResource(R.string.config_backup_export_error)
    val shareChooserTitle = stringResource(R.string.config_backup_share_chooser)
    val invalidFileMsg = stringResource(R.string.config_backup_import_invalid)
    val unsupportedVersionMsg = stringResource(R.string.config_backup_import_unsupported_version)
    val importErrorMsg = stringResource(R.string.config_backup_import_error)
    val pendingAppliedMsg = stringResource(R.string.config_backup_pending_applied)
    val pendingCanceledMsg = stringResource(R.string.config_backup_pending_canceled)

    fun refreshPendingState(notifyIfApplied: Boolean = true) {
        val applied = PermanentRestrictionsManager.applyPendingImportWithDefaults(context)
        pendingRemaining = PermanentRestrictionsManager.getPendingImportRemainingTime(context)
        pendingKeys = PermanentRestrictionsManager.getPendingImportKeys(context)
        currentPermanentKeys = PermanentRestrictionsManager.getPermanentKeys(context)
        if (applied && notifyIfApplied) {
            scope.launch { snackbarHostState.showSnackbar(pendingAppliedMsg) }
        }
    }

    LifecycleResumeEffect(Unit) {
        refreshPendingState(notifyIfApplied = true)
        onPauseOrDispose { }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60000.milliseconds)
            refreshPendingState(notifyIfApplied = true)
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            val message = withContext(Dispatchers.IO) {
                when (val outcome = ConfigBackupManager.exportConfig(context)) {
                    is ConfigBackupManager.ExportOutcome.Success -> {
                        try {
                            val wrote = context.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(outcome.json.toByteArray(Charsets.UTF_8))
                            } != null
                            if (wrote) exportSavedMsg else exportErrorMsg
                        } catch (_: Throwable) {
                            exportErrorMsg
                        }
                    }
                    is ConfigBackupManager.ExportOutcome.Error -> exportErrorMsg
                }
            }
            isBusy = false
            snackbarHostState.showSnackbar(message)
        }
    }

    fun runImportJson(rawJson: String) {
        scope.launch {
            isBusy = true
            val outcome = withContext(Dispatchers.IO) {
                ConfigBackupManager.importConfig(context, rawJson)
            }
            isBusy = false
            refreshPendingState(notifyIfApplied = false)
            when (outcome) {
                is ConfigBackupManager.ImportOutcome.Success -> {
                    importResult = outcome
                }
                ConfigBackupManager.ImportOutcome.SessionRequired -> {
                    // Only ask for recovery code when the imported config loosens restrictions.
                    recoveryGate.run {
                        runImportJson(rawJson)
                    }
                }
                ConfigBackupManager.ImportOutcome.InvalidFormat -> {
                    snackbarHostState.showSnackbar(invalidFileMsg)
                }
                is ConfigBackupManager.ImportOutcome.UnsupportedVersion -> {
                    snackbarHostState.showSnackbar(unsupportedVersionMsg)
                }
                is ConfigBackupManager.ImportOutcome.Error -> {
                    snackbarHostState.showSnackbar(importErrorMsg)
                }
            }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            val rawJson = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                } catch (_: Throwable) {
                    null
                }
            }
            isBusy = false
            if (rawJson == null) {
                snackbarHostState.showSnackbar(invalidFileMsg)
                return@launch
            }
            runImportJson(rawJson)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (pendingRemaining > 0L && pendingKeys != null) {
                item {
                    PendingPermanentImportCard(
                        remainingMs = pendingRemaining,
                        addedKeys = pendingKeys!! - currentPermanentKeys,
                        removedKeys = currentPermanentKeys - pendingKeys!!,
                        onCancelClick = { showCancelPendingDialog = true }
                    )
                }
            }

            item {
                DechainerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Upload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.config_backup_export_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = stringResource(R.string.config_backup_export_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Button(
                            onClick = {
                                saveFileLauncher.launch(ConfigBackupManager.suggestedExportFileName())
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.config_backup_export_save))
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isBusy = true
                                    val exportResult = withContext(Dispatchers.IO) {
                                        when (val outcome = ConfigBackupManager.exportConfig(context)) {
                                            is ConfigBackupManager.ExportOutcome.Success -> {
                                                runCatching {
                                                    ConfigBackupManager.writeExportFileToCache(context, outcome.json)
                                                }.getOrNull() to null
                                            }
                                            is ConfigBackupManager.ExportOutcome.Error -> null to exportErrorMsg
                                        }
                                    }
                                    isBusy = false
                                    val (file, errMsg) = exportResult
                                    if (file == null) {
                                        snackbarHostState.showSnackbar(errMsg ?: exportErrorMsg)
                                        return@launch
                                    }
                                    try {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            putExtra(Intent.EXTRA_SUBJECT, file.name)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, shareChooserTitle))
                                    } catch (_: Throwable) {
                                        snackbarHostState.showSnackbar(exportErrorMsg)
                                    }
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.config_backup_export_share))
                        }
                    }
                }
            }

            item {
                DechainerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.config_backup_import_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = stringResource(R.string.config_backup_import_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.config_backup_import_security_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Button(
                            onClick = {
                                importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.config_backup_import_action))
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

    if (showCancelPendingDialog) {
        AlertDialog(
            onDismissRequest = { showCancelPendingDialog = false },
            title = { Text(stringResource(R.string.config_backup_pending_cancel_title)) },
            text = { Text(stringResource(R.string.config_backup_pending_cancel_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cancelsAdditions = (pendingKeys.orEmpty() - currentPermanentKeys).isNotEmpty()
                        val doCancel = {
                            PermanentRestrictionsManager.cancelPendingImport(context)
                            refreshPendingState(notifyIfApplied = false)
                            showCancelPendingDialog = false
                            scope.launch { snackbarHostState.showSnackbar(pendingCanceledMsg) }
                            Unit
                        }
                        if (cancelsAdditions) {
                            showCancelPendingDialog = false
                            recoveryGate.run { doCancel() }
                        } else {
                            doCancel()
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelPendingDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    importResult?.let { result ->
        ImportReportDialog(
            result = result,
            onDismiss = { importResult = null }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
private fun PendingPermanentImportCard(
    remainingMs: Long,
    addedKeys: Set<String>,
    removedKeys: Set<String>,
    onCancelClick: () -> Unit
) {
    val context = LocalContext.current
    val hours = (remainingMs / (1000 * 60 * 60)).toInt()
    val minutes = ((remainingMs / (1000 * 60)) % 60).toInt()
    val timeStr = if (hours > 0) {
        stringResource(R.string.time_hours_minutes, hours, minutes)
    } else {
        stringResource(R.string.time_minutes, minutes)
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.LockClock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.config_backup_pending_title, timeStr),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            Text(
                text = stringResource(R.string.config_backup_pending_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            if (addedKeys.isNotEmpty()) {
                val labels = addedKeys.sorted().joinToString(", ") { resolvePermanentKeyLabel(context, it) }
                Text(
                    text = stringResource(R.string.config_backup_pending_to_add, labels),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            if (removedKeys.isNotEmpty()) {
                val labels = removedKeys.sorted().joinToString(", ") { resolvePermanentKeyLabel(context, it) }
                Text(
                    text = stringResource(R.string.config_backup_pending_to_remove, labels),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            OutlinedButton(
                onClick = onCancelClick,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.config_backup_pending_cancel_action))
            }
        }
    }
}

@Composable
private fun ImportReportDialog(
    result: ConfigBackupManager.ImportOutcome.Success,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = if (result.hasUnappliedChanges) {
            { Icon(Icons.Outlined.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) }
        } else null,
        title = { Text(stringResource(R.string.config_backup_import_done_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (result.appliedSettings.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.config_backup_import_applied_count,
                            result.appliedSettings.size
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                } else if (!result.hasUnappliedChanges) {
                    Text(
                        text = stringResource(R.string.config_backup_import_no_changes),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                result.deferredPermanent?.let { deferred ->
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.config_backup_import_deferred_header),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = stringResource(R.string.config_backup_import_deferred_desc),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (deferred.addedKeys.isNotEmpty()) {
                        val labels = deferred.addedKeys.sorted().joinToString(", ") {
                            resolvePermanentKeyLabel(context, it)
                        }
                        Text(
                            text = stringResource(R.string.config_backup_pending_to_add, labels),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (deferred.removedKeys.isNotEmpty()) {
                        val labels = deferred.removedKeys.sorted().joinToString(", ") {
                            resolvePermanentKeyLabel(context, it)
                        }
                        Text(
                            text = stringResource(R.string.config_backup_pending_to_remove, labels),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (result.skippedItems.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.config_backup_import_skipped_header),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                    result.skippedItems.forEach { item ->
                        val settingLabel = resolveSettingLabel(context, item.setting)
                        val reasonLabel = resolveSkipReasonLabel(context, item.reason)
                        val line = if (!item.detail.isNullOrBlank()) {
                            "• $settingLabel — $reasonLabel (${item.detail})"
                        } else {
                            "• $settingLabel — $reasonLabel"
                        }
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

private fun resolvePermanentKeyLabel(context: Context, key: String): String {
    if (key.startsWith("dpc:")) {
        val dpcKey = key.removePrefix("dpc:")
        val resId = SystemRestrictions.resolveStringRes(context, dpcKey)
        return if (resId != null) context.getString(resId) else dpcKey
    }
    val feature = PermanentRestrictionsManager.appFeatures.firstOrNull { it.key == key }
    return if (feature != null) context.getString(feature.titleRes) else key
}

private fun resolveSettingLabel(context: Context, setting: ConfigBackupManager.SettingKey): String =
    when (setting) {
        ConfigBackupManager.SettingKey.DPC_RESTRICTIONS -> context.getString(R.string.restrictions)
        ConfigBackupManager.SettingKey.PRIVATE_DNS -> context.getString(R.string.dns_settings)
        ConfigBackupManager.SettingKey.DEVICE_OWNER_TEXTS -> context.getString(R.string.device_owner_texts)
        ConfigBackupManager.SettingKey.BLOCKED_APPS -> context.getString(R.string.config_backup_setting_blocked_apps)
        ConfigBackupManager.SettingKey.SUSPENDED_APPS -> context.getString(R.string.config_backup_setting_suspended_apps)
        ConfigBackupManager.SettingKey.UNINSTALL_BLOCKED_APPS -> context.getString(R.string.config_backup_setting_uninstall_blocked)
        ConfigBackupManager.SettingKey.UPDATE_BLOCKED_APPS -> context.getString(R.string.config_backup_setting_update_blocked)
        ConfigBackupManager.SettingKey.APP_TIME_LIMITS -> context.getString(R.string.config_backup_setting_time_limits)
        ConfigBackupManager.SettingKey.APP_TIME_WINDOWS -> context.getString(R.string.config_backup_setting_time_windows)
        ConfigBackupManager.SettingKey.APP_REOPEN_COOLDOWN -> context.getString(R.string.config_backup_setting_reopen_cooldown)
        ConfigBackupManager.SettingKey.APP_BACKGROUND_MEDIA -> context.getString(R.string.config_backup_setting_background_media)
        ConfigBackupManager.SettingKey.APP_GROUPS -> context.getString(R.string.config_backup_setting_app_groups)
        ConfigBackupManager.SettingKey.HIDE_APPS -> context.getString(R.string.hide_apps)
        ConfigBackupManager.SettingKey.BROWSER_RESTRICTIONS -> context.getString(R.string.browser_restrictions)
        ConfigBackupManager.SettingKey.VISUAL_BLOCKING -> context.getString(R.string.visual_blocking)
        ConfigBackupManager.SettingKey.BLOCKED_WORDS -> context.getString(R.string.blocked_words_feat)
        ConfigBackupManager.SettingKey.SCREEN_BLOCKER -> context.getString(R.string.blocked_activities)
        ConfigBackupManager.SettingKey.BLOCK_TORRENTS -> context.getString(R.string.block_torrents)
        ConfigBackupManager.SettingKey.IMPULSE_LOCK -> context.getString(R.string.impulse_lock)
        ConfigBackupManager.SettingKey.FOCUS_MODE -> context.getString(R.string.focus_mode)
        ConfigBackupManager.SettingKey.FOCUS_SCHEDULES -> context.getString(R.string.config_backup_setting_focus_schedules)
        ConfigBackupManager.SettingKey.COLOR_FILTERS -> context.getString(R.string.color_filter_settings)
        ConfigBackupManager.SettingKey.USAGE_WARNINGS -> context.getString(R.string.usage_warning_settings)
        ConfigBackupManager.SettingKey.TRUSTED_APPS -> context.getString(R.string.trusted_apps)
        ConfigBackupManager.SettingKey.CALENDAR_DISGUISE -> context.getString(R.string.calendar_disguise)
        ConfigBackupManager.SettingKey.KEEP_ALIVE_NOTIFICATION -> context.getString(R.string.persistent_notification)
        ConfigBackupManager.SettingKey.SHUFFLE_KEYBOARD -> context.getString(R.string.keyboard_type)
        ConfigBackupManager.SettingKey.APPEARANCE -> context.getString(R.string.appearance_settings)
        ConfigBackupManager.SettingKey.LANGUAGE -> context.getString(R.string.language_settings)
        ConfigBackupManager.SettingKey.PERMANENT_RESTRICTIONS -> context.getString(R.string.permanent_restrictions)
    }

private fun resolveSkipReasonLabel(context: Context, reason: ConfigBackupManager.SkipReason): String =
    when (reason) {
        ConfigBackupManager.SkipReason.LOOSER_THAN_CURRENT ->
            context.getString(R.string.config_backup_reason_looser)
        ConfigBackupManager.SkipReason.PROTECTED_BY_PERMANENT ->
            context.getString(R.string.config_backup_reason_permanent)
        ConfigBackupManager.SkipReason.REQUIRES_DEVICE_OWNER ->
            context.getString(R.string.config_backup_reason_device_owner)
        ConfigBackupManager.SkipReason.APP_NOT_INSTALLED ->
            context.getString(R.string.config_backup_reason_not_installed)
        ConfigBackupManager.SkipReason.APPLY_FAILED ->
            context.getString(R.string.config_backup_reason_failed)
    }
