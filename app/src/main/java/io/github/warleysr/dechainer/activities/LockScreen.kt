package io.github.warleysr.dechainer.activities

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.AuthenticationRequest
import androidx.biometric.AuthenticationResult
import androidx.biometric.AuthenticationResultCallback
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.compose.rememberAuthenticationLauncher
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.FocusMode
import io.github.warleysr.dechainer.data.HiddenAppsManager
import io.github.warleysr.dechainer.screens.common.ApkUpdateDialog
import io.github.warleysr.dechainer.screens.common.ApkUpdateIntroDialog
import io.github.warleysr.dechainer.screens.common.GitHubUpdateDialog
import io.github.warleysr.dechainer.screens.common.UsageLimitsOverview
import io.github.warleysr.dechainer.screens.common.FocusSessionCard
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.security.SecurityManager
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * Entry gate of the app. Authentication is deliberately *not* triggered on open: the panic button
 * has to stay one tap away at all times, so the biometric prompt only runs when the user actually
 * asks to get in. Order is therefore: open -> "access app" -> biometrics. Challenges are no longer
 * part of opening the app: they run when a recovery session is started (see RecoveryGate).
 */
@Composable
fun LockScreen(onAuthenticated: () -> Unit) {
    var authError by remember { mutableStateOf<String?>(null) }
    var impulseRemaining by remember { mutableLongStateOf(-1L) }
    var showingLimits by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var focusStatus by remember { mutableStateOf(FocusMode.getStatus(context)) }
    var hiddenAppsActive by remember { mutableStateOf(HiddenAppsManager.isHidingActive(context)) }
    var hiddenAppsCount by remember { mutableIntStateOf(HiddenAppsManager.getSelectedPackages(context).size) }
    var showNoHiddenAppsDialog by remember { mutableStateOf(false) }
    val recoveryGate = rememberRecoveryGate()

    // Updating apps needs no authentication: only APKs of apps that are already installed go through.
    // Without the unknown sources restriction APKs install normally, so the updater is not offered.
    val apkUpdatesAvailable = remember { ApkUpdateInstaller.isUnknownSourcesRestricted(context) }
    var showingApkIntro by remember { mutableStateOf(false) }
    var checkingGitHubUpdate by remember { mutableStateOf(false) }
    var pickedApk by remember { mutableStateOf<Uri?>(null) }
    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pickedApk = uri
    }

    fun proceedAfterAuthentication() {
        authError = null
        onAuthenticated()
    }

    val launcher = rememberAuthenticationLauncher(
        resultCallback = object : AuthenticationResultCallback {
            override fun onAuthResult(result: AuthenticationResult) {
                when (result) {
                    is AuthenticationResult.Success -> proceedAfterAuthentication()
                    is AuthenticationResult.Error -> authError = result.errString.toString()
                    else -> {}
                }
            }

            override fun onAuthAttemptFailed() {
                authError = context.getString(R.string.biometric_error)
            }
        }
    )

    fun launchAuthentication() {
        val biometricManager = BiometricManager.from(context)
        val canUseBiometric = biometricManager.canAuthenticate(BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
        val canUseDeviceCredential = biometricManager.canAuthenticate(DEVICE_CREDENTIAL) ==
            BiometricManager.BIOMETRIC_SUCCESS

        when {
            canUseBiometric -> {
                val request = AuthenticationRequest.biometricRequest(
                    title = context.getString(R.string.biometric_title)
                ) {
                    setSubtitle(context.getString(R.string.biometric_subtitle))
                }
                launcher.launch(request)
            }

            canUseDeviceCredential -> {
                val request = AuthenticationRequest.credentialRequest(
                    title = context.getString(R.string.biometric_title)
                ) {
                    setSubtitle(context.getString(R.string.biometric_subtitle))
                }
                launcher.launch(request)
            }

            // No biometrics and no device credential configured: nothing to verify against.
            else -> proceedAfterAuthentication()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            impulseRemaining = SecurityManager.getImpulseBlockRemainingTime(context)
            FocusMode.syncIfDue(context)
            focusStatus = FocusMode.getStatus(context)
            hiddenAppsActive = HiddenAppsManager.isHidingActive(context)
            hiddenAppsCount = HiddenAppsManager.getSelectedPackages(context).size
            delay(1.seconds)
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {

        if (showingLimits) {
            BackHandler { showingLimits = false }
            UsageLimitsOverview(onClose = { showingLimits = false })
            return@Surface
        }

        val secondaryButtons: @Composable (showAccess: Boolean) -> Unit = { showAccess ->
            val isOwner = DeviceOwnerRepository.isDeviceOwner()
            if (showAccess) {
                SmallActionButton(
                    icon = Icons.Outlined.LockOpen,
                    title = stringResource(R.string.access_app),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = { launchAuthentication() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            // Occasional actions, kept low-key so they don't compete with the colored ones above.
            if (isOwner) {
                if (showAccess) Spacer(modifier = Modifier.height(12.dp))
                if (hiddenAppsCount > 0 || hiddenAppsActive) {
                    SmallActionButton(
                        icon = if (hiddenAppsActive) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        title = if (hiddenAppsActive) {
                            stringResource(R.string.hide_apps_show_action)
                        } else {
                            stringResource(R.string.hide_apps_hide_action)
                        },
                        containerColor = if (hiddenAppsActive) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (hiddenAppsActive) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        onClick = {
                            hiddenAppsActive = HiddenAppsManager.toggleHiding(context)
                            hiddenAppsCount = HiddenAppsManager.getSelectedPackages(context).size
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                } else {
                    QuietActionButton(
                        icon = Icons.Outlined.VisibilityOff,
                        title = stringResource(R.string.hide_apps_hide_action),
                        onClick = { showNoHiddenAppsDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    QuietActionButton(
                        icon = Icons.Outlined.HourglassBottom,
                        title = stringResource(R.string.view_usage_limits),
                        onClick = { showingLimits = true },
                        modifier = Modifier.weight(1f)
                    )
                    if (apkUpdatesAvailable) {
                        QuietActionButton(
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.apk_update_button),
                            onClick = { showingApkIntro = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Works before authentication, like the panic button.
        val focusSection: @Composable () -> Unit = {
            FocusSessionCard(
                status = focusStatus,
                gate = recoveryGate,
                onChanged = { focusStatus = FocusMode.getStatus(context) },
                compact = true
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (impulseRemaining > 0) {
                ImpulseCountdown(impulseRemaining)
                Spacer(modifier = Modifier.height(16.dp))
                focusSection()
                Spacer(modifier = Modifier.height(16.dp))
                secondaryButtons(false)
            } else {
                if (DeviceOwnerRepository.isDeviceOwner()) {
                    BigActionButton(
                        icon = Icons.Filled.Warning,
                        title = stringResource(R.string.having_impulses),
                        subtitle = stringResource(R.string.having_impulses_subtitle),
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        height = 104.dp,
                        onClick = {
                            SecurityManager.startImpulseBlock(context)
                            impulseRemaining = SecurityManager.getImpulseBlockRemainingTime(context)
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }

                focusSection()
                Spacer(modifier = Modifier.height(16.dp))
                secondaryButtons(true)

                if (authError != null) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        authError!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        }

        if (showingApkIntro) {
            ApkUpdateIntroDialog(
                onSelect = {
                    showingApkIntro = false
                    apkPicker.launch(arrayOf("application/vnd.android.package-archive"))
                },
                onDismiss = { showingApkIntro = false },
                onCheckGitHub = {
                    showingApkIntro = false
                    checkingGitHubUpdate = true
                }
            )
        }

        if (checkingGitHubUpdate) {
            GitHubUpdateDialog(onDismiss = { checkingGitHubUpdate = false })
        }

        pickedApk?.let { uri ->
            key(uri) { ApkUpdateDialog(uri = uri, onFinish = { pickedApk = null }) }
        }

        if (showNoHiddenAppsDialog) {
            AlertDialog(
                onDismissRequest = { showNoHiddenAppsDialog = false },
                title = { Text(stringResource(R.string.hide_apps)) },
                text = { Text(stringResource(R.string.hide_apps_empty_dialog_text)) },
                confirmButton = {
                    TextButton(onClick = { showNoHiddenAppsDialog = false }) {
                        Text(stringResource(R.string.confirm))
                    }
                }
            )
        }

        RecoveryGateDialog(recoveryGate)
    }
}

@Composable
private fun SmallActionButton(
    icon: ImageVector,
    title: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier.height(64.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun QuietActionButton(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier.height(56.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun BigActionButton(
    icon: ImageVector,
    title: String,
    subtitle: String,
    containerColor: Color,
    contentColor: Color,
    height: Dp,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun ImpulseCountdown(remainingMillis: Long) {
    val totalSeconds = remainingMillis / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    // The block can now be configured up to 6 hours, so the hour part is only shown when there is one.
    val countdown = if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Outlined.Timer, contentDescription = null, modifier = Modifier.size(48.dp))
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.impulse_timer_active),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = countdown,
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
