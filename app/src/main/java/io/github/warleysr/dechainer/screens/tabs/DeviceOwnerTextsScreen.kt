package io.github.warleysr.dechainer.screens.tabs

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.DeviceOwnerTextManager
import io.github.warleysr.dechainer.screens.common.NoDeviceOwnerPrivileges
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import kotlinx.coroutines.launch

private data class DeviceOwnerTextFieldSpec(
    val field: DeviceOwnerTextManager.Field,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    val singleLine: Boolean = false,
    val minLines: Int = 1,
    val maxLines: Int = 4,
)

private val primaryFields = listOf(
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.ORGANIZATION_NAME,
        titleRes = R.string.do_text_org_name_title,
        descriptionRes = R.string.do_text_org_name_desc,
        singleLine = true,
        minLines = 1,
        maxLines = 1,
    ),
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.LOCK_SCREEN_INFO,
        titleRes = R.string.do_text_lock_screen_title,
        descriptionRes = R.string.do_text_lock_screen_desc,
        minLines = 2,
        maxLines = 4,
    ),
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.SHORT_SUPPORT_MESSAGE,
        titleRes = R.string.do_text_short_support_title,
        descriptionRes = R.string.do_text_short_support_desc,
        minLines = 2,
        maxLines = 4,
    ),
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.LONG_SUPPORT_MESSAGE,
        titleRes = R.string.do_text_long_support_title,
        descriptionRes = R.string.do_text_long_support_desc,
        minLines = 3,
        maxLines = 6,
    ),
)

private val sessionFields = listOf(
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.START_USER_SESSION_MESSAGE,
        titleRes = R.string.do_text_start_session_title,
        descriptionRes = R.string.do_text_start_session_desc,
        minLines = 2,
        maxLines = 4,
    ),
    DeviceOwnerTextFieldSpec(
        field = DeviceOwnerTextManager.Field.END_USER_SESSION_MESSAGE,
        titleRes = R.string.do_text_end_session_title,
        descriptionRes = R.string.do_text_end_session_desc,
        minLines = 2,
        maxLines = 4,
    ),
)

@Composable
fun DeviceOwnerTextsScreen(
    viewModel: DeviceOwnerViewModel = viewModel(),
    navViewModel: NavigationViewModel = viewModel(),
) {
    if (!viewModel.isDeviceOwner()) {
        NoDeviceOwnerPrivileges(navViewModel)
        return
    }

    var savedTexts by remember { mutableStateOf(viewModel.loadDeviceOwnerTexts()) }
    val drafts = remember {
        mutableStateMapOf<DeviceOwnerTextManager.Field, String>().apply {
            DeviceOwnerTextManager.Field.entries.forEach { field ->
                put(field, savedTexts.valueFor(field))
            }
        }
    }
    var showResetAllDialog by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val savedMsg = stringResource(R.string.do_text_saved)
    val resetMsg = stringResource(R.string.do_text_reset_done)
    val resetAllMsg = stringResource(R.string.do_text_reset_all_done)
    val errorMsg = stringResource(R.string.do_text_update_error)

    fun refreshFromSystem() {
        val fresh = viewModel.loadDeviceOwnerTexts()
        savedTexts = fresh
        DeviceOwnerTextManager.Field.entries.forEach { field ->
            drafts[field] = fresh.valueFor(field)
        }
    }

    fun applyField(field: DeviceOwnerTextManager.Field, value: String?, successMessage: String) {
        val ok = viewModel.updateDeviceOwnerText(field, value)
        if (ok) {
            val fresh = viewModel.loadDeviceOwnerTexts()
            savedTexts = fresh
            drafts[field] = fresh.valueFor(field)
            scope.launch { snackbarHostState.showSnackbar(successMessage) }
        } else {
            scope.launch { snackbarHostState.showSnackbar(errorMsg) }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.device_owner_texts),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.device_owner_texts_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.height(8.dp))
            }

            items(primaryFields, key = { it.field.name }) { spec ->
                val savedValue = savedTexts.valueFor(spec.field)
                val draftValue = drafts[spec.field] ?: ""
                DeviceOwnerTextCard(
                    spec = spec,
                    draftValue = draftValue,
                    savedValue = savedValue,
                    onDraftChange = { drafts[spec.field] = it },
                    onSave = { applyField(spec.field, draftValue, savedMsg) },
                    onReset = { applyField(spec.field, null, resetMsg) },
                )
            }

            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.do_text_session_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            items(sessionFields, key = { it.field.name }) { spec ->
                val savedValue = savedTexts.valueFor(spec.field)
                val draftValue = drafts[spec.field] ?: ""
                DeviceOwnerTextCard(
                    spec = spec,
                    draftValue = draftValue,
                    savedValue = savedValue,
                    onDraftChange = { drafts[spec.field] = it },
                    onSave = { applyField(spec.field, draftValue, savedMsg) },
                    onReset = { applyField(spec.field, null, resetMsg) },
                )
            }

            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { showResetAllDialog = true },
                    enabled = savedTexts.hasAnyCustomText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.do_text_reset_all))
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (showResetAllDialog) {
        AlertDialog(
            onDismissRequest = { showResetAllDialog = false },
            title = { Text(stringResource(R.string.do_text_reset_all_dialog_title)) },
            text = { Text(stringResource(R.string.do_text_reset_all_dialog_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetAllDialog = false
                        val ok = viewModel.resetAllDeviceOwnerTexts()
                        refreshFromSystem()
                        scope.launch {
                            snackbarHostState.showSnackbar(if (ok) resetAllMsg else errorMsg)
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetAllDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun DeviceOwnerTextCard(
    spec: DeviceOwnerTextFieldSpec,
    draftValue: String,
    savedValue: String,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
) {
    val hasChanges = draftValue.trim() != savedValue
    val isCustomized = savedValue.isNotEmpty()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = stringResource(spec.titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(spec.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = draftValue,
                onValueChange = onDraftChange,
                placeholder = { Text(stringResource(R.string.do_text_system_default_hint)) },
                singleLine = spec.singleLine,
                minLines = spec.minLines,
                maxLines = spec.maxLines,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onReset,
                    enabled = isCustomized,
                ) {
                    Text(stringResource(R.string.do_text_reset_default))
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onSave,
                    enabled = hasChanges,
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}
