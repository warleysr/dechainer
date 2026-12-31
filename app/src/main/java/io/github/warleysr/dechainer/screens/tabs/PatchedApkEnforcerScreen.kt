package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.MorphePatchFetcher
import io.github.warleysr.dechainer.data.PatchedApkEnforcer
import io.github.warleysr.dechainer.data.PatchedApkEnforcer.PatchedApkRule
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PatchedApkEnforcerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(
            context,
            PermanentRestrictionsManager.KEY_PATCHED_APK_ENFORCER
        )
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_PATCHED_APK_ENFORCER)

    var enabled by remember { mutableStateOf(PatchedApkEnforcer.isEnabled(context)) }
    var autoSync by remember { mutableStateOf(PatchedApkEnforcer.isAutoSyncEnabled(context)) }
    var rules by remember { mutableStateOf(PatchedApkEnforcer.getRules(context)) }
    var showAddDialog by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    var syncingRuleId by remember { mutableStateOf<String?>(null) }
    var lastEvaluations by remember { mutableStateOf<List<PatchedApkEnforcer.PackageEvaluation>>(emptyList()) }

    val scanSummaryNone = stringResource(R.string.patched_apk_scan_none_matched)
    val syncOkMsg = stringResource(R.string.patched_apk_sync_success)
    val syncFailedMsg = stringResource(R.string.patched_apk_sync_failed)

    fun runScan(suspendViolations: Boolean) {
        if (isScanning) return
        scope.launch {
            isScanning = true
            val (evaluations, suspendedCount) = withContext(Dispatchers.IO) {
                val evals = PatchedApkEnforcer.evaluateAllInstalledApps(context)
                val suspended = if (suspendViolations) {
                    DechainerAccessibilityService.suspendNonCompliantPatchedApps(context, evals)
                } else {
                    0
                }
                evals to suspended
            }
            lastEvaluations = evaluations
            isScanning = false

            val msg = if (evaluations.isEmpty()) {
                scanSummaryNone
            } else {
                val compliant = evaluations.count { it.isCompliant }
                val violations = evaluations.size - compliant
                if (suspendViolations && suspendedCount > 0) {
                    context.getString(
                        R.string.patched_apk_scan_summary_suspended,
                        compliant,
                        violations,
                        suspendedCount
                    )
                } else {
                    context.getString(
                        R.string.patched_apk_scan_summary,
                        compliant,
                        violations
                    )
                }
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (isPermanent) {
                item {
                    PermanentRestrictionBanner()
                }
            }

            item {
                Text(
                    text = stringResource(R.string.patched_apk_enforcer_explanation),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.patched_apk_enforcer_enable)) },
                    supportingContent = { Text(stringResource(R.string.patched_apk_enforcer_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Extension, contentDescription = null) },
                    trailingContent = {
                        Switch(
                            checked = enabled,
                            onCheckedChange = { checked ->
                                recoveryGate.change(loosening = !checked) {
                                    enabled = checked
                                    PatchedApkEnforcer.setEnabled(context, checked)
                                    if (checked && rules.isNotEmpty()) {
                                        runScan(suspendViolations = true)
                                    }
                                }
                            }
                        )
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.patched_apk_auto_sync)) },
                    supportingContent = { Text(stringResource(R.string.patched_apk_auto_sync_desc)) },
                    leadingContent = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                    trailingContent = {
                        Switch(
                            checked = autoSync,
                            onCheckedChange = { checked ->
                                autoSync = checked
                                PatchedApkEnforcer.setAutoSyncEnabled(context, checked)
                            }
                        )
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.patched_apk_add_rule_short))
                    }
                    FilledTonalButton(
                        onClick = { runScan(suspendViolations = enabled) },
                        enabled = rules.isNotEmpty() && !isScanning,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.FactCheck,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.patched_apk_verify_now))
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.patched_apk_rules_header),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
                )
            }

            if (rules.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.patched_apk_rules_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(rules, key = { it.id }) { rule ->
                    PatchedApkRuleRow(
                        rule = rule,
                        isSyncing = syncingRuleId == rule.id,
                        onSync = {
                            if (syncingRuleId != null) return@PatchedApkRuleRow
                            scope.launch {
                                syncingRuleId = rule.id
                                val ok = withContext(Dispatchers.IO) {
                                    PatchedApkEnforcer.syncSingleRule(context, rule.id)
                                }
                                syncingRuleId = null
                                rules = PatchedApkEnforcer.getRules(context)
                                snackbarHostState.showSnackbar(if (ok) syncOkMsg else syncFailedMsg)
                            }
                        },
                        onDelete = {
                            recoveryGate.change(loosening = true) {
                                PatchedApkEnforcer.removeRule(context, rule.id)
                                rules = PatchedApkEnforcer.getRules(context)
                            }
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            if (lastEvaluations.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.patched_apk_last_scan_header),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                    )
                }
                items(
                    lastEvaluations,
                    key = { "${it.rule.id}:${it.packageName}" }
                ) { eval ->
                    val appLabel = remember(eval.packageName) {
                        runCatching {
                            val pm = context.packageManager
                            pm.getApplicationLabel(pm.getApplicationInfo(eval.packageName, 0)).toString()
                        }.getOrDefault(eval.packageName)
                    }
                    ListItem(
                        headlineContent = { Text(appLabel, fontWeight = FontWeight.Medium) },
                        supportingContent = {
                            Text(
                                text = "${eval.packageName} · ${eval.rule.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingContent = {
                            Text(
                                text = if (eval.isCompliant) {
                                    stringResource(R.string.patched_apk_status_compliant)
                                } else {
                                    stringResource(R.string.patched_apk_status_non_compliant)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (eval.isCompliant) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }

    if (showAddDialog) {
        AddPatchedApkRuleDialog(
            onDismiss = { showAddDialog = false },
            onRuleCreated = { newRule ->
                PatchedApkEnforcer.addOrUpdateRule(context, newRule)
                rules = PatchedApkEnforcer.getRules(context)
                showAddDialog = false
                if (enabled) {
                    runScan(suspendViolations = true)
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
private fun PatchedApkRuleRow(
    rule: PatchedApkRule,
    isSyncing: Boolean,
    onSync: () -> Unit,
    onDelete: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(text = rule.name, fontWeight = FontWeight.Medium)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (rule.targetDomains.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.patched_apk_rule_domains,
                            rule.targetDomains.joinToString(", ")
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    text = stringResource(
                        R.string.patched_apk_rule_patch_meta,
                        rule.extensionName,
                        rule.effectiveRequiredClasses.size,
                        rule.latestVersion,
                        rule.acceptedVersions.size
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onSync, enabled = !isSyncing) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.patched_apk_sync_rule)
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete)
                    )
                }
            }
        }
    )
}

@Composable
private fun AddPatchedApkRuleDialog(
    onDismiss: () -> Unit,
    onRuleCreated: (PatchedApkRule) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 1 = source & domain, 2 = pick target app (multi-app .mpp only), 3 = pick patches
    var step by remember { mutableIntStateOf(1) }

    var domainsInput by remember { mutableStateOf("") }
    var sourceUrlInput by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    var fallbackDexInput by remember { mutableStateOf("") }

    var isFetching by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var fetchedBundle by remember { mutableStateOf<MorphePatchFetcher.FetchedBundle?>(null) }
    var targetApps by remember { mutableStateOf<List<MorphePatchFetcher.BundleAppGroup>>(emptyList()) }
    var selectedAppPkg by remember { mutableStateOf<String?>(null) }
    var bundlePatches by remember { mutableStateOf<List<MorphePatchFetcher.BundlePatchItem>>(emptyList()) }
    var selectedPatchIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var patchSearchQuery by remember { mutableStateOf("") }

    val missingFieldsMsg = stringResource(R.string.patched_apk_error_missing_fields)
    val noExtensionsMsg = stringResource(R.string.patched_apk_error_no_extensions)
    val fetchFailedMsg = stringResource(R.string.patched_apk_error_fetch_failed)

    fun enterPatchesStep(bundle: MorphePatchFetcher.FetchedBundle, appPkg: String?) {
        selectedAppPkg = appPkg
        patchSearchQuery = ""
        val filtered = bundle.listPatchesForApp(appPkg)
        bundlePatches = filtered
        val verifiable = filtered.filter { it.verifiable }
        selectedPatchIds = if (verifiable.size == 1) {
            setOf(verifiable.first().id)
        } else {
            emptySet()
        }
        errorMessage = null
        step = 3
    }

    AlertDialog(
        onDismissRequest = { if (!isFetching) onDismiss() },
        title = {
            Text(
                text = when (step) {
                    1 -> stringResource(R.string.patched_apk_add_rule)
                    2 -> stringResource(
                        R.string.patched_apk_choose_app,
                        fetchedBundle?.bundleVersion.orEmpty()
                    )
                    else -> stringResource(
                        R.string.patched_apk_choose_patches,
                        fetchedBundle?.bundleVersion.orEmpty()
                    )
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (step) {
                    1 -> {
                        OutlinedTextField(
                            value = domainsInput,
                            onValueChange = {
                                domainsInput = it
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.patched_apk_field_domains)) },
                            placeholder = { Text("reddit.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = sourceUrlInput,
                            onValueChange = {
                                sourceUrlInput = it
                                fetchedBundle = null
                                targetApps = emptyList()
                                selectedAppPkg = null
                                bundlePatches = emptyList()
                                selectedPatchIds = emptySet()
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.patched_apk_field_source_url)) },
                            placeholder = { Text("warleysr/reddit-nsfw-blocker") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = stringResource(R.string.patched_apk_network_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvanced = !showAdvanced }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.patched_apk_advanced_options),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(
                                imageVector = if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        AnimatedVisibility(visible = showAdvanced) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = nameInput,
                                    onValueChange = { nameInput = it },
                                    label = { Text(stringResource(R.string.patched_apk_field_name)) },
                                    placeholder = { Text("Reddit NSFW Blocker") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = fallbackDexInput,
                                    onValueChange = { fallbackDexInput = it },
                                    label = { Text(stringResource(R.string.patched_apk_field_dex_markers)) },
                                    placeholder = { Text("oauth.reddit.com") },
                                    supportingText = { Text(stringResource(R.string.patched_apk_field_dex_markers_hint)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    2 -> {
                        Text(
                            text = stringResource(R.string.patched_apk_choose_app_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val bundle = fetchedBundle
                        targetApps.forEach { group ->
                            val appIcon = remember(group.app.packageName) {
                                runCatching {
                                    context.packageManager
                                        .getApplicationIcon(group.app.packageName)
                                        .toBitmap()
                                        .asImageBitmap()
                                }.getOrNull()
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (bundle != null) {
                                            enterPatchesStep(bundle, group.app.packageName)
                                        }
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                if (appIcon != null) {
                                    Image(
                                        bitmap = appIcon,
                                        contentDescription = group.app.name,
                                        modifier = Modifier.size(36.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Android,
                                        contentDescription = null,
                                        modifier = Modifier.size(36.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 12.dp)
                                ) {
                                    Text(
                                        text = group.app.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = group.app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.patched_apk_app_patch_count,
                                            group.verifiablePatches,
                                            group.totalPatches
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider()
                        }
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.patched_apk_choose_patches_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = patchSearchQuery,
                            onValueChange = { patchSearchQuery = it },
                            placeholder = { Text(stringResource(R.string.patched_apk_search_patches)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null
                                )
                            },
                            trailingIcon = if (patchSearchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { patchSearchQuery = "" }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val query = patchSearchQuery.trim()
                        val visiblePatches = remember(bundlePatches, query) {
                            if (query.isEmpty()) {
                                bundlePatches
                            } else {
                                bundlePatches.filter { item ->
                                    item.displayName.contains(query, ignoreCase = true) ||
                                        (item.description?.contains(query, ignoreCase = true) == true)
                                }
                            }
                        }
                        if (visiblePatches.isEmpty()) {
                            Text(
                                text = stringResource(R.string.patched_apk_search_no_results),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                        visiblePatches.forEach { item ->
                            val checked = item.id in selectedPatchIds
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (item.verifiable) 1f else 0.55f)
                                    .clickable(enabled = item.verifiable) {
                                        selectedPatchIds = if (checked) {
                                            selectedPatchIds - item.id
                                        } else {
                                            selectedPatchIds + item.id
                                        }
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    enabled = item.verifiable,
                                    onCheckedChange = { isChecked ->
                                        selectedPatchIds = if (isChecked) {
                                            selectedPatchIds + item.id
                                        } else {
                                            selectedPatchIds - item.id
                                        }
                                    }
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 4.dp, top = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = item.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (!item.description.isNullOrBlank()) {
                                        Text(
                                            text = item.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (!item.verifiable) {
                                        Text(
                                            text = stringResource(R.string.patched_apk_inline_unverifiable),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            when (step) {
                1 -> {
                    Button(
                        enabled = !isFetching,
                        onClick = {
                            val domains = PatchedApkEnforcer.normalizeDomains(domainsInput)
                            val fallbackDex = PatchedApkEnforcer.normalizeDexStrings(fallbackDexInput)
                            if ((domains.isEmpty() && fallbackDex.isEmpty()) || sourceUrlInput.isBlank()) {
                                errorMessage = missingFieldsMsg
                                return@Button
                            }
                            scope.launch {
                                isFetching = true
                                errorMessage = null
                                val result = withContext(Dispatchers.IO) {
                                    MorphePatchFetcher.fetch(sourceUrlInput)
                                }
                                isFetching = false
                                when (result) {
                                    is MorphePatchFetcher.FetchResult.Success -> {
                                        val allPatches = result.bundle.listAllBundlePatches()
                                        if (allPatches.none { it.verifiable }) {
                                            errorMessage = noExtensionsMsg
                                        } else {
                                            fetchedBundle = result.bundle
                                            val apps = result.bundle.listTargetApps()
                                            targetApps = apps
                                            if (apps.size > 1) {
                                                step = 2
                                            } else {
                                                enterPatchesStep(
                                                    result.bundle,
                                                    apps.firstOrNull()?.app?.packageName
                                                )
                                            }
                                        }
                                    }
                                    is MorphePatchFetcher.FetchResult.NoVerifiableExtensions -> {
                                        errorMessage = noExtensionsMsg
                                    }
                                    is MorphePatchFetcher.FetchResult.Error -> {
                                        errorMessage = "$fetchFailedMsg (${result.message})"
                                    }
                                }
                            }
                        }
                    ) {
                        if (isFetching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(stringResource(R.string.patched_apk_fetch_patches))
                    }
                }
                2 -> {
                    // Selection happens by tapping an app row.
                }
                else -> {
                    Button(
                        enabled = selectedPatchIds.isNotEmpty(),
                        onClick = {
                            val bundle = fetchedBundle ?: return@Button
                            val chosenItems = bundlePatches.filter { it.id in selectedPatchIds }
                            val chosenCandidates = chosenItems
                                .flatMap { it.extensionCandidates }
                                .distinctBy { it.classDescriptor }
                            if (chosenCandidates.isEmpty()) return@Button
                            val domains = PatchedApkEnforcer.normalizeDomains(domainsInput)
                            val fallbackDex = PatchedApkEnforcer.normalizeDexStrings(fallbackDexInput)
                            val defaultName = nameInput.trim().ifEmpty {
                                if (chosenItems.size == 1) chosenItems.first().displayName else ""
                            }
                            onRuleCreated(
                                PatchedApkEnforcer.createRuleFromSelectedClasses(
                                    name = defaultName,
                                    domains = domains,
                                    fallbackDexStrings = fallbackDex,
                                    bundle = bundle,
                                    selectedClasses = chosenCandidates
                                )
                            )
                        }
                    ) {
                        Text(stringResource(R.string.add))
                    }
                }
            }
        },
        dismissButton = {
            when (step) {
                3 -> {
                    TextButton(onClick = {
                        step = if (targetApps.size > 1) 2 else 1
                        errorMessage = null
                    }) {
                        Text(stringResource(R.string.patched_apk_back))
                    }
                }
                2 -> {
                    TextButton(onClick = { step = 1; errorMessage = null }) {
                        Text(stringResource(R.string.patched_apk_back))
                    }
                }
                else -> {
                    TextButton(onClick = onDismiss, enabled = !isFetching) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }
    )
}
