package io.github.warleysr.dechainer.screens.tabs

import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.SettingsGroupDivider

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.BrowserRestrictionsManager
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.isLooserRestrictions
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.models.AppItem
import io.github.warleysr.dechainer.models.BlockedList
import io.github.warleysr.dechainer.viewmodels.AppsViewModel
import io.github.warleysr.dechainer.viewmodels.BrowserRestrictionsViewModel
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserRestrictionsScreen(
    viewModel: BrowserRestrictionsViewModel = viewModel(),
    appsViewModel: AppsViewModel = viewModel(),
    deviceOwnerViewModel: DeviceOwnerViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel()
) {
    var showEditDialog by remember { mutableStateOf<BlockedList?>(null) }
    var isCreatingNew by remember { mutableStateOf(false) }
    var showNoRestrictionsDialog by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_BROWSER_RESTRICTIONS)

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            if (isPermanent) {
                item {
                    PermanentRestrictionBanner()
                }
            }
            item {
                Text(
                    stringResource(R.string.allowed_browsers),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                
                DechainerCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        viewModel.browsers.forEachIndexed { index, browser ->
                            if (index > 0) SettingsGroupDivider()
                            val manager = BrowserRestrictionsManager(context)
                            val notSupported = !manager.supportsRestrictions(browser.packageName)
                            ListItem(
                                colors = ListItemDefaults.colors(
                                    containerColor = androidx.compose.ui.graphics.Color.Transparent
                                ),
                                modifier = Modifier.clickable {
                                    if (notSupported) {
                                        showNoRestrictionsDialog = browser.name
                                    } else {
                                        navViewModel.navigateToAppRestrictions(
                                            AppItem(
                                                name = browser.name,
                                                packageName = browser.packageName,
                                                icon = browser.icon,
                                                isSystem = false,
                                                isHidden = false,
                                                isUninstallBlocked = false
                                            )
                                        )
                                    }
                                },
                                headlineContent = { Text(browser.name) },
                                supportingContent = {
                                    Column {
                                        Text(browser.packageName)
                                        if (notSupported) {
                                            Text(
                                                stringResource(R.string.browser_support_warning),
                                                color = MaterialTheme.colorScheme.error,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                },
                                leadingContent = {
                                    Image(
                                        bitmap = browser.icon.toBitmap().asImageBitmap(),
                                        contentDescription = null,
                                        modifier = Modifier.size(32.dp)
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = !browser.isSuspended,
                                        onCheckedChange = { checked ->
                                            val wasSuspended = browser.isSuspended
                                            viewModel.browsers[index] = browser.copy(isSuspended = !checked)
                                            recoveryGate.change(
                                                loosening = checked,
                                                onCancel = {
                                                    viewModel.browsers[index] = browser.copy(isSuspended = wasSuspended)
                                                }
                                            ) {
                                                appsViewModel.suspendApp(browser.packageName, !checked)
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.blocked_sites),
                        style = MaterialTheme.typography.titleLarge
                    )
                    IconButton(onClick = { 
                        isCreatingNew = true
                        showEditDialog = BlockedList("", "", emptyList())
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                    }
                }
            }

            items(viewModel.blockedLists, key = { "url_${it.id}" }) { list ->
                BlockedListAccordion(
                    list = list,
                    onEdit = { 
                        isCreatingNew = false
                        showEditDialog = list 
                    },
                    onDelete = {
                        recoveryGate.run { viewModel.removeList(list.id) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

        }
    }



    showNoRestrictionsDialog?.let { browserName ->
        AlertDialog(
            onDismissRequest = { showNoRestrictionsDialog = null },
            title = { Text(browserName) },
            text = { Text(stringResource(R.string.no_restrictions_available, browserName)) },
            confirmButton = {
                TextButton(onClick = { showNoRestrictionsDialog = null }) {
                    Text(stringResource(R.string.confirm))
                }
            }
        )
    }

    if (showEditDialog != null) {
        val currentList = showEditDialog!!
        var title by remember { mutableStateOf(currentList.title) }
        var sites by remember { mutableStateOf(currentList.sites.joinToString("\n")) }
        
        AlertDialog(
            onDismissRequest = { showEditDialog = null },
            title = { 
                Text(
                    if (isCreatingNew) {
                        stringResource(R.string.add_site)
                    } else currentList.title
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text(stringResource(R.string.list_title)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sites,
                        onValueChange = { sites = it },
                        label = { Text(stringResource(R.string.sites_lines)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 5
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank()) {
                        val newSites = sites.lines().filter { it.isNotBlank() }.map { it.trim() }
                        recoveryGate.change(!isCreatingNew && !newSites.containsAll(currentList.sites)) {
                            viewModel.saveOrUpdateList(
                                if (isCreatingNew) null else currentList.id,
                                title,
                                sites
                            )
                        }
                    }
                    showEditDialog = null
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
fun BlockedListAccordion(
    list: BlockedList,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    
    DechainerCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(list.title, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.sites_count, list.sites.size), style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "")
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null
                )
            }
            
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    HorizontalDivider()
                    list.sites.forEach { site ->
                        Text(
                            site,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
