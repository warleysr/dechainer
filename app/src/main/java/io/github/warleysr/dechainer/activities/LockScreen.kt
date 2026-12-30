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
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.FocusMode
import io.github.warleysr.dechainer.screens.common.ApkUpdateDialog
import io.github.warleysr.dechainer.screens.common.ApkUpdateIntroDialog
import io.github.warleysr.dechainer.screens.common.GitHubUpdateDialog
import io.github.warleysr.dechainer.screens.common.UsageLimitsOverview
import io.github.warleysr.dechainer.screens.common.FocusSessionCard
import io.github.warleysr.dechainer.screens.common.RecoveryGateDialog
import io.github.warleysr.dechainer.screens.common.durationText
import io.github.warleysr.dechainer.screens.common.rememberRecoveryGate
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.LocalDechainerThemeStyle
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
    var confirmingImpulse by remember { mutableStateOf(false) }
    var showingLimits by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var focusStatus by remember { mutableStateOf(FocusMode.getStatus(context)) }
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
            delay(1.seconds)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Transparent
    ) {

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
                        onClick = { confirmingImpulse = true }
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

        if (confirmingImpulse) {
            val durationLabel = durationText(SecurityManager.getImpulseDurationMinutes(context).toLong())
            val suspendApps = SecurityManager.getImpulseAction(context) ==
                SecurityManager.ImpulseAction.TIMER_AND_SUSPEND
            val appCount = if (suspendApps) SecurityManager.getImpulseSuspendedApps(context).size else 0
            AlertDialog(
                onDismissRequest = { confirmingImpulse = false },
                icon = {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                title = { Text(stringResource(R.string.impulse_confirm_title)) },
                text = {
                    Text(
                        if (appCount > 0) {
                            stringResource(R.string.impulse_confirm_message_with_apps, durationLabel, appCount)
                        } else {
                            stringResource(R.string.impulse_confirm_message, durationLabel)
                        }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmingImpulse = false
                            SecurityManager.startImpulseBlock(context)
                            impulseRemaining = SecurityManager.getImpulseBlockRemainingTime(context)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text(stringResource(R.string.impulse_confirm_button))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingImpulse = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }

        if (showingApkIntro) {
            ApkUpdateIntroDialog(
                onSelect = {
                    showingApkIntro = false
                    apkPicker.launch(arrayOf("application/vnd.android.package-archive"))
                },
                onDismiss = { showingApkIntro = false },
                onCheckGitHub = if (BuildConfig.ENABLE_GITHUB_UPDATER) {
                    {
                        showingApkIntro = false
                        checkingGitHubUpdate = true
                    }
                } else null
            )
        }

        if (BuildConfig.ENABLE_GITHUB_UPDATER && checkingGitHubUpdate) {
            GitHubUpdateDialog(onDismiss = { checkingGitHubUpdate = false })
        }

        pickedApk?.let { uri ->
            key(uri) { ApkUpdateDialog(uri = uri, onFinish = { pickedApk = null }) }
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
    val style = LocalDechainerThemeStyle.current
    val containerColor = if (style.isLiquidGlass) {
        if (style.isDark) Color(0xFF162235).copy(alpha = 0.50f) else Color.White.copy(alpha = 0.58f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (style.isLiquidGlass) {
        if (style.isDark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.80f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, borderColor),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier.height(54.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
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

    val style = LocalDechainerThemeStyle.current
    DechainerCard(
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.errorContainer.copy(
            alpha = if (style.isLiquidGlass) 0.78f else 1f
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Outlined.Timer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(44.dp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                stringResource(R.string.impulse_timer_active),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = countdown,
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
