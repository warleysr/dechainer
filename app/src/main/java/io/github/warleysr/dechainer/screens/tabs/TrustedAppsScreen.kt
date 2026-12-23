package io.github.warleysr.dechainer.screens.tabs

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ColorFilterController
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.data.TrustedApps
import io.github.warleysr.dechainer.data.TrustedApps.Limit
import io.github.warleysr.dechainer.screens.common.AppPickerDialog
import io.github.warleysr.dechainer.screens.common.NoDeviceOwnerPrivileges
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.utils.UsageAccess
import io.github.warleysr.dechainer.utils.westernDigits
import io.github.warleysr.dechainer.viewmodels.AppsViewModel
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DISABLED_ALPHA = 0.38f

/** How a [Limit] is shown: title, description and value label. */
private class LimitText(@StringRes val titleRes: Int, @StringRes val descRes: Int, val label: @Composable (Int) -> String)

private val LIMIT_TEXT = mapOf(
    Limit.MAX_PAUSE_MINUTES to LimitText(R.string.trusted_apps_max_pause, R.string.trusted_apps_max_pause_desc) {
        stringResource(R.string.time_minutes, it)
    },
    Limit.RETURN_WINDOW_SECONDS to LimitText(R.string.trusted_apps_return_window, R.string.trusted_apps_return_window_desc) {
        if (it == 0) stringResource(R.string.none) else stringResource(R.string.time_seconds, it)
    },
    Limit.TRIPS_PER_PAUSE to LimitText(R.string.trusted_apps_trips, R.string.trusted_apps_trips_desc) { it.toString() },
    Limit.COOLDOWN_MINUTES to LimitText(R.string.trusted_apps_cooldown, R.string.trusted_apps_cooldown_desc) {
        if (it == 0) stringResource(R.string.none) else stringResource(R.string.time_minutes, it)
    }
)

/** Trusted apps settings: which apps open with the Accessibility Service paused, and the limits on a pause. */
@Composable
fun TrustedAppsScreen(
    deviceOwnerViewModel: DeviceOwnerViewModel = viewModel(),
    appsViewModel: AppsViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    if (!deviceOwnerViewModel.isDeviceOwner()) {
        NoDeviceOwnerPrivileges(navViewModel)
        return
    }

    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_TRUSTED_APPS)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_TRUSTED_APPS)
    var packages by remember { mutableStateOf(TrustedApps.getPackages(context)) }
    var restrictedPackages by remember { mutableStateOf(TrustedApps.getRestrictedPackages(context)) }
    var launcherEntryEnabled by remember { mutableStateOf(TrustedApps.isLauncherEntryEnabled(context)) }
    var hasUsageAccess by remember { mutableStateOf(UsageAccess.isGranted(context)) }
    var hasSecureSettings by remember { mutableStateOf(DechainerAccessibilityService.hasSecureSettingsPermission(context)) }
    var limitValues by remember { mutableStateOf(Limit.entries.associateWith { TrustedApps.get(context, it) }) }
    var editingLimit by remember { mutableStateOf<Limit?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        TrustedApps.pruneRestrictedPackages(context)
        packages = TrustedApps.getPackages(context)
        restrictedPackages = TrustedApps.getRestrictedPackages(context)
        launcherEntryEnabled = TrustedApps.isLauncherEntryEnabled(context)
        hasUsageAccess = UsageAccess.isGranted(context)
        hasSecureSettings = DechainerAccessibilityService.hasSecureSettingsPermission(context)
        if (appsViewModel.apps.isEmpty()) appsViewModel.loadApps()
        onPauseOrDispose { }
    }
    // Usage access lets a pause notice the user leaving, and WRITE_SECURE_SETTINGS toggles the service.
    LaunchedEffect(Unit) {
        val (usage, secure) = withContext(Dispatchers.IO) {
            UsageAccess.grantViaShizuku(context) to ColorFilterController.grantPermissionViaShizuku(context)
        }
        hasUsageAccess = usage
        hasSecureSettings = secure
    }

    val appByPackage = remember(appsViewModel.apps) { appsViewModel.apps.associateBy { it.packageName } }
    val sorted = remember(packages, appByPackage) {
        packages.sortedBy { appByPackage[it]?.name?.lowercase() ?: it.lowercase() }
    }

    // Adding loosens protection (the app runs unwatched), so it needs the recovery code; removing doesn't.
    fun toggle(pkg: String) {
        val adding = pkg !in packages
        if (adding && TrustedApps.isRestricted(context, pkg)) {
            restrictedPackages = TrustedApps.getRestrictedPackages(context)
            Toast.makeText(context, R.string.trusted_apps_restricted_error, Toast.LENGTH_LONG).show()
            return
        }
        recoveryGate.change(loosening = adding) {
            if (adding) TrustedApps.addPackage(context, pkg) else TrustedApps.removePackage(context, pkg)
            packages = TrustedApps.getPackages(context)
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (isPermanent) item { PermanentRestrictionBanner() }

        item {
            Text(
                text = stringResource(R.string.trusted_apps_explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.trusted_apps_launcher_entry)) },
                supportingContent = { Text(stringResource(R.string.trusted_apps_launcher_entry_desc)) },
                trailingContent = {
                    Switch(
                        checked = launcherEntryEnabled,
                        onCheckedChange = { enabled ->
                            TrustedApps.setLauncherEntryEnabled(context, enabled)
                            launcherEntryEnabled = enabled
                        }
                    )
                },
                modifier = Modifier.clickable {
                    val next = !launcherEntryEnabled
                    TrustedApps.setLauncherEntryEnabled(context, next)
                    launcherEntryEnabled = next
                }
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        item {
            Limit.entries.forEach { limit ->
                val text = LIMIT_TEXT.getValue(limit)
                // Without a return window every trip ends the pause, so the trip limit has nothing to limit.
                val enabled = limit != Limit.TRIPS_PER_PAUSE || limitValues.getValue(Limit.RETURN_WINDOW_SECONDS) > 0
                ListItem(
                    headlineContent = { Text(stringResource(text.titleRes)) },
                    supportingContent = { Text(stringResource(text.descRes)) },
                    trailingContent = { Text(text.label(limitValues.getValue(limit))) },
                    modifier = Modifier
                        .clickable(enabled = enabled) { editingLimit = limit }
                        .alpha(if (enabled) 1f else DISABLED_ALPHA)
                )
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        if (!hasUsageAccess) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        stringResource(R.string.trusted_apps_no_usage_access),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        if (!hasSecureSettings) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        stringResource(R.string.trusted_apps_no_secure_settings),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.trusted_apps),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    restrictedPackages = TrustedApps.getRestrictedPackages(context)
                    packages = TrustedApps.getPackages(context)
                    showAppPicker = true
                }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.select_apps))
                }
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        if (sorted.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.trusted_apps_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            items(sorted, key = { it }) { pkg ->
                val app = appByPackage[pkg]
                ListItem(
                    headlineContent = { Text(app?.name ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(pkg, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = app?.let { item ->
                        {
                            val bitmap = remember(item.packageName) { item.icon.toBitmap().asImageBitmap() }
                            Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
                        }
                    },
                    trailingContent = {
                        IconButton(onClick = { toggle(pkg) }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.remove))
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
            isSelected = { it in packages },
            isDisabled = { it in restrictedPackages },
            disabledLabel = stringResource(R.string.trusted_apps_restricted_badge),
            onDisabledClick = {
                Toast.makeText(context, R.string.trusted_apps_restricted_error, Toast.LENGTH_LONG).show()
            },
            onToggle = { toggle(it) },
            onDismiss = { showAppPicker = false }
        )
    }

    editingLimit?.let { limit ->
        val text = LIMIT_TEXT.getValue(limit)
        val current = limitValues.getValue(limit)
        LimitDialog(
            title = stringResource(text.titleRes),
            limit = limit,
            selected = current,
            label = text.label,
            onDismiss = { editingLimit = null },
            onSelect = { value ->
                editingLimit = null
                if (value != current) {
                    recoveryGate.change(loosening = limit.isLoosening(value, current)) {
                        TrustedApps.set(context, limit, value)
                        limitValues = Limit.entries.associateWith { TrustedApps.get(context, it) }
                    }
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LimitDialog(
    title: String,
    limit: Limit,
    selected: Int,
    label: @Composable (Int) -> String,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    var inputText by remember(limit, selected) { mutableStateOf(selected.toString()) }
    val parsed = inputText.toIntOrNull()
    val isValid = parsed != null && parsed in limit.min..limit.max

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    limit.options.forEach { option ->
                        FilterChip(
                            selected = parsed == option,
                            onClick = { inputText = option.toString() },
                            label = { Text(label(option)) }
                        )
                    }
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { typed ->
                        val value = typed.westernDigits()
                        if (value.all { it.isDigit() } && value.length <= 4) {
                            inputText = value
                        }
                    },
                    label = { Text(stringResource(R.string.trusted_apps_custom_value)) },
                    supportingText = {
                        Text(stringResource(R.string.trusted_apps_range_hint, limit.min, limit.max))
                    },
                    isError = inputText.isNotEmpty() && !isValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { parsed?.let(onSelect) }
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
