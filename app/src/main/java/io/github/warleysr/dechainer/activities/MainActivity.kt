package io.github.warleysr.dechainer.activities

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.AppBlocking
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.AccessibilityKeepAliveSettings
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.CalendarDisguiseManager
import io.github.warleysr.dechainer.data.GitHubUpdater
import io.github.warleysr.dechainer.data.UsageWarningSettings
import io.github.warleysr.dechainer.screens.common.GitHubUpdateDialog
import io.github.warleysr.dechainer.screens.common.PendingChange
import io.github.warleysr.dechainer.screens.setup.SetupDeviceOwnerPrivileges
import io.github.warleysr.dechainer.screens.setup.SetupRecovery
import io.github.warleysr.dechainer.screens.tabs.*
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.ui.theme.DechainerTheme
import io.github.warleysr.dechainer.viewmodels.DeviceOwnerViewModel
import io.github.warleysr.dechainer.viewmodels.LockViewModel
import io.github.warleysr.dechainer.viewmodels.NavigationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val lockViewModel: LockViewModel by viewModels()
    private val authenticated get() = lockViewModel.authenticated
    private val disguiseUnlocked = mutableStateOf(false)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disguiseUnlocked.value = savedInstanceState?.getBoolean(KEY_DISGUISE_UNLOCKED)
            ?: !CalendarDisguiseManager.isEnabled(this)
        if (SecurityManager.consumeDebugAutoStartSession(this)) {
            authenticated.value = true
            disguiseUnlocked.value = true
        }
        SecurityManager.consumeDebugRestoreUnknownSourcesRestriction(this)
        ApkUpdateInstaller.restoreUnknownSourcesRestrictionsIfIdle(this)
        enableEdgeToEdge()
        setContent {
            DechainerTheme {
                if (!disguiseUnlocked.value) {
                    CalendarDisguiseScreen(onUnlock = { disguiseUnlocked.value = true })
                    return@DechainerTheme
                }

                val viewModel: DeviceOwnerViewModel = viewModel()
                viewModel.addShizukuListener()
                val navViewModel: NavigationViewModel = viewModel()

                val currentScreen = navViewModel.selectedTab()
                val screenStates = rememberSaveableStateHolder()
                // Saved with the holder, so screens closed before a rotation or process death are still dropped.
                val seenScreens = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableSet() })) {
                    mutableSetOf<String>()
                }
                val isRoot = currentScreen in listOf("restrictions", "apps", "config")

                BackHandler(enabled = !isRoot) {
                    navViewModel.goBack()
                }

                var currentTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        currentTime = System.currentTimeMillis()
                        delay(1000)
                    }
                }

                val context = LocalContext.current
                var pendingAutoUpdateRelease by remember {
                    mutableStateOf<GitHubUpdater.GitHubRelease?>(null)
                }
                LaunchedEffect(Unit) {
                    if (!GitHubUpdater.isAutoCheckEnabled(context)) return@LaunchedEffect
                    val result = withContext(Dispatchers.IO) { GitHubUpdater.checkForUpdate() }
                    if (result is GitHubUpdater.CheckResult.UpdateAvailable &&
                        GitHubUpdater.shouldPromptForRelease(context, result.release)
                    ) {
                        pendingAutoUpdateRelease = result.release
                    }
                }
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) {}
                LaunchedEffect(authenticated.value) {
                    if (!authenticated.value) return@LaunchedEffect
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect

                    val warningPrefs = context.getSharedPreferences(UsageWarningSettings.PREFS_NAME, Context.MODE_PRIVATE)
                    val warningEnabled = warningPrefs.getBoolean(
                        UsageWarningSettings.KEY_ENABLED, UsageWarningSettings.DEFAULT_ENABLED
                    )
                    val keepAliveEnabled = AccessibilityKeepAliveSettings.isEnabled(context)
                    if (!warningEnabled && !keepAliveEnabled) return@LaunchedEffect

                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    if (currentScreen == "app_restrictions") {
                                        navViewModel.selectedAppForRestrictions?.let {
                                            stringResource(R.string.manage_restrictions, it.name)
                                        } ?: stringResource(R.string.manage_app_restrictions)
                                    } else {
                                        stringResource(R.string.app_name)
                                    }
                                )
                            },
                            navigationIcon = {
                                if (!isRoot) {
                                    IconButton(onClick = { navViewModel.goBack() }) {
                                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, null)
                                    }
                                }
                            },
                            actions = {
                                if (SecurityManager.isSessionActive()) {
                                    val remaining = SecurityManager.sessionEndTime - currentTime
                                    val minutes = (remaining / 1000) / 60
                                    val seconds = (remaining / 1000) % 60
                                    
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.LockClock, null, modifier = Modifier.padding(end = 4.dp))
                                        Text(
                                            text = "%02d:%02d".format(minutes, seconds),
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        IconButton(onClick = { SecurityManager.renewSession() }) {
                                            Icon(Icons.Outlined.Refresh, stringResource(R.string.renew_session))
                                        }
                                        IconButton(onClick = { SecurityManager.endSession() }) {
                                            Icon(Icons.AutoMirrored.Outlined.Logout, null)
                                        }
                                    }
                                }
                            }
                        )
                    },
                    snackbarHost = {
                        SnackbarHost(PendingChange.snackbarHost) { data ->
                            Snackbar(
                                modifier = Modifier.padding(16.dp),
                                action = {
                                    data.visuals.actionLabel?.let { actionLabel ->
                                        IconButton(onClick = { data.performAction() }) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.Undo,
                                                contentDescription = actionLabel,
                                                tint = SnackbarDefaults.actionColor
                                            )
                                        }
                                    }
                                }
                            ) {
                                Text(data.visuals.message)
                            }
                        }
                    },
                    bottomBar = {
                        if (!SecurityManager.isRecoveryCodeSet(this) || !authenticated.value) return@Scaffold

                        val tabs = listOf(
                            Pair("restrictions", stringResource(R.string.restrictions)),
                            Pair("apps", stringResource(R.string.apps)),
                            Pair("config", stringResource(R.string.config))
                        )

                        val selectedBaseTab = when (currentScreen) {
                            "restrictions" -> "restrictions"
                            "apps", "app_restrictions" -> "apps"
                            "config", "setup_device_owner", "device_owner_texts", "activity_blocker", "browser_restrictions", "blocked_words", "visual_blocking", "impulse_lock", "focus_mode", "usage_warning", "color_filters", "suspension_logs", "stats_dashboard", "permanent_restrictions", "hide_apps", "trusted_apps", "block_history" -> "config"
                            else -> "restrictions"
                        }

                        NavigationBar {
                            tabs.forEach { pair ->
                                NavigationBarItem(
                                    selected = selectedBaseTab == pair.first,
                                    onClick = { navViewModel.navigateTo(pair.first) },
                                    label = { Text(pair.second) },
                                    icon = {
                                        Icon(
                                            when (pair.first) {
                                                "restrictions" -> Icons.Outlined.Block
                                                "apps" -> Icons.Default.AppBlocking
                                                else -> Icons.Outlined.Settings
                                            }, contentDescription = null
                                        )
                                    }
                                )
                            }
                        }
                    }
                ) { innerPadding ->

                    if (!(SecurityManager.isRecoveryCodeSet(this)))
                        SetupRecovery(innerPadding)
                    else {
                        if (!authenticated.value)
                            Box(
                                modifier = Modifier
                                    .padding(innerPadding)
                                    .consumeWindowInsets(innerPadding)
                            ) {
                                LockScreen(onAuthenticated = { authenticated.value = true })
                            }
                        else
                            Box(modifier = Modifier.padding(innerPadding)) {
                                // Each open screen keeps its state (e.g. scroll position) while another is on
                                // top, so going back returns to where it was; a closed screen starts fresh.
                                val openScreens = navViewModel.openScreens()
                                LaunchedEffect(openScreens) {
                                    NavigationViewModel.closedScreens(seenScreens, openScreens).forEach {
                                        screenStates.removeState(it)
                                        seenScreens -= it
                                    }
                                    seenScreens += openScreens
                                }
                                screenStates.SaveableStateProvider(currentScreen) {
                                    when (currentScreen) {
                                        "restrictions" -> RestrictionsTab()
                                        "apps" -> AppsTab()
                                        "config" -> ConfigTab()
                                        "setup_device_owner" -> SetupDeviceOwnerPrivileges()
                                        "device_owner_texts" -> DeviceOwnerTextsScreen()
                                        "activity_blocker" -> ActivityBlockerScreen()
                                        "browser_restrictions" -> BrowserRestrictionsScreen()
                                        "blocked_words" -> BlockedWordsScreen()
                                        "visual_blocking" -> VisualBlockingScreen()
                                        "block_history" -> BlockHistoryScreen()
                                        "impulse_lock" -> ImpulseLockScreen()
                                        "focus_mode" -> FocusModeScreen()
                                        "usage_warning" -> UsageWarningScreen()
                                        "color_filters" -> ColorFilterScreen()
                                        "suspension_logs" -> SuspensionLogsScreen()
                                        "stats_dashboard" -> StatsDashboardScreen()
                                        "permanent_restrictions" -> PermanentRestrictionsScreen()
                                        "hide_apps" -> HideAppsScreen()
                                        "trusted_apps" -> TrustedAppsScreen()
                                        "app_restrictions" -> {
                                            navViewModel.selectedAppForRestrictions?.let { app ->
                                                AppRestrictionsScreen(
                                                    app = app,
                                                    viewModel = viewModel,
                                                    onBack = { navViewModel.goBack() }
                                                )
                                            } ?: run {
                                                LaunchedEffect(Unit) { navViewModel.goBack() }
                                            }
                                        }
                                    }
                                }
                            }
                    }

                    pendingAutoUpdateRelease?.let { release ->
                        GitHubUpdateDialog(
                            onDismiss = { pendingAutoUpdateRelease = null },
                            preloadedRelease = release,
                            isAutoPrompt = true
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_DISGUISE_UNLOCKED, disguiseUnlocked.value)
    }

    override fun onDestroy() {
        super.onDestroy()
        SecurityManager.endSession()
    }

    companion object {
        private const val KEY_DISGUISE_UNLOCKED = "disguise_unlocked"
    }
}
