package io.github.warleysr.dechainer.screens.setup

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.PermanentRestrictionsManager
import io.github.warleysr.dechainer.screens.common.PermanentRestrictionBanner
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

@Composable
fun SetupDeviceOwnerPrivileges(viewModel: DeviceOwnerViewModel = viewModel()) {
    var shizukuInstalled by remember { mutableStateOf(viewModel.isShizukuInstalled()) }
    var shizukuRunning by remember { mutableStateOf(Shizuku.pingBinder()) }
    var commandResult by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val isPermanent = remember {
        PermanentRestrictionsManager.isPermanent(context, PermanentRestrictionsManager.KEY_REMOVE_DEVICE_OWNER)
    }
    val recoveryGate = rememberRecoveryGate(PermanentRestrictionsManager.KEY_REMOVE_DEVICE_OWNER)

    LaunchedEffect(Unit) {
        while (true) {
            if (!shizukuInstalled)
                shizukuInstalled = viewModel.isShizukuInstalled()

            if (shizukuInstalled && !shizukuRunning)
                shizukuRunning = Shizuku.pingBinder()

            delay(500)
        }
    }

    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    ) {
        when {
            viewModel.isDeviceOwner() -> {
                if (isPermanent) {
                    PermanentRestrictionBanner()
                }
                DeviceOwnerRemoveContent(
                    onRemoveAction = {
                        recoveryGate.run { viewModel.processDeviceOwnerPrivileges(remove = true) }
                    }
                )
            }
            !shizukuInstalled -> ShizukuNotInstalledCard(viewModel)
            !shizukuRunning -> ShizukuNotRunningCard(viewModel)
            !viewModel.isShizukuPermissionGranted() -> ShizukuNoPermissionCard()
            else -> DeviceOwnerGrantContent(
                viewModel = viewModel,
                onResult = { result -> commandResult = result }
            )
        }
    }

    commandResult?.let { result ->
        CommandResultDialog(
            result = result,
            onDismiss = { commandResult = null }
        )
    }

    RecoveryGateDialog(recoveryGate)
}

@Composable
private fun ShizukuNotInstalledCard(viewModel: DeviceOwnerViewModel) {
    SetupStepCard(
        text = stringResource(R.string.shizuku_not_installed),
        buttonText = stringResource(R.string.install_shizuku),
        buttonIcon = Icons.Outlined.InstallMobile,
        onClick = { viewModel.installShizuku() }
    )
}

@Composable
private fun ShizukuNotRunningCard(viewModel: DeviceOwnerViewModel) {
    SetupStepCard(
        text = stringResource(R.string.shizuku_not_running),
        buttonText = stringResource(R.string.setup_shizuku),
        buttonIcon = Icons.Outlined.Link,
        onClick = { viewModel.openShizukuSetupGuide() }
    )
}

@Composable
private fun ShizukuNoPermissionCard() {
    SetupStepCard(
        text = stringResource(R.string.no_permission_shizuku),
        buttonText = stringResource(R.string.ask_shizuku_permission),
        buttonIcon = Icons.Outlined.QuestionMark,
        onClick = { Shizuku.requestPermission(911) }
    )
}

@Composable
private fun DeviceOwnerGrantContent(
    viewModel: DeviceOwnerViewModel,
    onResult: (String) -> Unit
) {
    val accounts = remember { mutableStateListOf<Pair<String, String>>() }
    LaunchedEffect(Unit) {
        accounts.addAll(viewModel.getAllAccountsViaShizuku())
    }

    val context = LocalContext.current
    var isLoading by remember { mutableStateOf(false) }

    // Re-read users when coming back, e.g. after removing a profile in Settings.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshOtherUsers(context)
        onPauseOrDispose { }
    }
    val otherUsers = viewModel.otherUsers

    when {
        otherUsers == null -> CircularProgressIndicator()

        otherUsers.status == DeviceOwnerRepository.OtherUsers.Status.UNREADABLE -> {
            Text(
                stringResource(R.string.users_unreadable),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp)
            )
        }

        otherUsers.blocking.isNotEmpty() -> {
            UserWarningDialog(extraUsers = otherUsers.blocking)
        }

        viewModel.undecidedProfiles.isNotEmpty() -> {
            ProfileChoiceCard(
                profiles = viewModel.undecidedProfiles,
                onKeepAll = { viewModel.keepProfiles(context, viewModel.undecidedProfiles) }
            )
        }

        else -> {
            val currentDeviceOwner = otherUsers.deviceOwner
            if (currentDeviceOwner != null) {
                ExistingOwnerDialog(
                    ownerPackage = currentDeviceOwner.first
                )
            } else {
                SetupStepCard(
                    text = if (accounts.isNotEmpty()) {
                        stringResource(R.string.privileges_description_accounts_detected, accounts.size)
                    } else {
                        stringResource(R.string.privileges_description)
                    },
                    buttonText = stringResource(R.string.get_owner_privileges),
                    buttonIcon = Icons.Outlined.Adb,
                    loading = isLoading,
                    onClick = {
                        isLoading = true
                        viewModel.processDeviceOwnerPrivileges { output ->
                            isLoading = false
                            if (output.isNotBlank()) {
                                onResult(output)
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DeviceOwnerRemoveContent(onRemoveAction: () -> Unit) {
    SetupStepCard(
        text = stringResource(R.string.remove_privileges_description),
        buttonText = stringResource(R.string.remove_privileges),
        buttonIcon = Icons.Outlined.DeleteForever,
        onClick = onRemoveAction
    )
}
