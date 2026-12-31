package io.github.warleysr.dechainer.activities

import android.Manifest
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.CalendarDisguiseManager
import io.github.warleysr.dechainer.data.GitHubUpdater
import io.github.warleysr.dechainer.screens.common.GitHubUpdateDialog
import io.github.warleysr.dechainer.screens.common.PendingChange
import io.github.warleysr.dechainer.screens.setup.SetupDeviceOwnerPrivileges
import io.github.warleysr.dechainer.screens.setup.SetupRecovery
import io.github.warleysr.dechainer.screens.tabs.*
import io.github.warleysr.dechainer.security.SecurityManager
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop
import io.github.warleysr.dechainer.ui.theme.DechainerTheme
import io.github.warleysr.dechainer.ui.theme.LocalDechainerThemeStyle
import io.github.warleysr.dechainer.ui.theme.glassBarColor
import io.github.warleysr.dechainer.ui.theme.glassNavBarColor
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
    private val pendingScreen = mutableStateOf<String?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingScreen.value = intent?.getStringExtra(EXTRA_INITIAL_SCREEN)
        }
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

                var currentTime by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        currentTime = android.os.SystemClock.elapsedRealtime()
                        delay(1000)
                    }
                }

                val context = LocalContext.current
                var pendingAutoUpdateRelease by remember {
                    mutableStateOf<GitHubUpdater.GitHubRelease?>(null)
                }
                LaunchedEffect(Unit) {
                    if (!BuildConfig.ENABLE_GITHUB_UPDATER || !GitHubUpdater.isAutoCheckEnabled(context)) {
                        return@LaunchedEffect
                    }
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
                LaunchedEffect(authenticated.value, pendingScreen.value) {
                    if (!authenticated.value) return@LaunchedEffect
                    val target = pendingScreen.value ?: return@LaunchedEffect
                    pendingScreen.value = null
                    if (target == "suspension_logs") {
                        navViewModel.navigateTo("config")
                        navViewModel.navigateTo("suspension_logs")
                    }
                }
                LaunchedEffect(authenticated.value) {
                    if (!authenticated.value) return@LaunchedEffect
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect

                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                val themeStyle = LocalDechainerThemeStyle.current
                val barBorderColor = if (themeStyle.isLiquidGlass) {
                    if (themeStyle.isDark) Color.White.copy(alpha = 0.12f)
                    else Color(0xFF1E3A5F).copy(alpha = 0.10f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                }

                DechainerBackdrop {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    topBar = {
                        Column {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = glassBarColor(),
                                    scrolledContainerColor = glassBarColor()
                                ),
                                title = {
                                    Text(
                                        text = if (!SecurityManager.isRecoveryCodeSet(this@MainActivity) || !authenticated.value) {
                                            stringResource(R.string.app_name)
                                        } else {
                                            resolveScreenTitle(currentScreen, navViewModel)
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                navigationIcon = {
                                    if (!isRoot && authenticated.value) {
                                        IconButton(onClick = { navViewModel.goBack() }) {
                                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null)
                                        }
                                    }
                                },
                                actions = {
                                    if (SecurityManager.isSessionActive()) {
                                        val remaining = (SecurityManager.sessionEndTime - currentTime).coerceAtLeast(0L)
                                        val minutes = (remaining / 1000) / 60
                                        val seconds = (remaining / 1000) % 60

                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(
                                                alpha = if (themeStyle.isLiquidGlass) 0.72f else 0.9f
                                            ),
                                            border = BorderStroke(
                                                1.dp,
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                            ),
                                            modifier = Modifier.padding(end = 8.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(start = 10.dp, end = 2.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.LockClock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier
                                                        .padding(end = 4.dp)
                                                        .size(16.dp)
                                                )
                                                Text(
                                                    text = "%02d:%02d".format(minutes, seconds),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                IconButton(
                                                    onClick = { SecurityManager.renewSession() },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Refresh,
                                                        contentDescription = stringResource(R.string.renew_session),
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { SecurityManager.endSession() },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        Icons.AutoMirrored.Outlined.Logout,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            )
                            HorizontalDivider(thickness = 1.dp, color = barBorderColor)
                        }
                    },
                    snackbarHost = {
                        SnackbarHost(PendingChange.snackbarHost) { data ->
                            Snackbar(
                                modifier = Modifier.padding(16.dp),
                                shape = RoundedCornerShape(14.dp),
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
                                Text(PendingChange.currentMessage.ifEmpty { data.visuals.message })
                            }
                        }
                    },
                    bottomBar = {
                        if (!SecurityManager.isRecoveryCodeSet(this@MainActivity) || !authenticated.value) return@Scaffold

                        val tabs = listOf(
                            Pair("restrictions", stringResource(R.string.restrictions)),
                            Pair("apps", stringResource(R.string.apps)),
                            Pair("config", stringResource(R.string.config))
                        )

                        val selectedBaseTab = when (currentScreen) {
                            "restrictions" -> "restrictions"
                            "apps", "app_restrictions" -> "apps"
                            "config", "setup_device_owner", "device_owner_texts", "activity_blocker", "browser_restrictions", "blocked_words", "visual_blocking", "quarantine_mode", "patched_apk_enforcer", "impulse_lock", "focus_mode", "usage_warning", "color_filters", "suspension_logs", "stats_dashboard", "permanent_restrictions", "hide_apps", "trusted_apps", "block_history", "appearance", "config_backup" -> "config"
                            else -> "restrictions"
                        }

                        Column {
                            HorizontalDivider(thickness = 1.dp, color = barBorderColor)
                            NavigationBar(
                                containerColor = glassNavBarColor(),
                                tonalElevation = 0.dp
                            ) {
                                tabs.forEach { pair ->
                                    val selected = selectedBaseTab == pair.first
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navViewModel.navigateTo(pair.first) },
                                        label = {
                                            Text(
                                                text = pair.second,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        },
                                        icon = {
                                            Icon(
                                                when (pair.first) {
                                                    "restrictions" -> if (selected) Icons.Filled.Shield else Icons.Outlined.Shield
                                                    "apps" -> if (selected) Icons.Filled.Apps else Icons.Outlined.Apps
                                                    else -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                                                },
                                                contentDescription = null
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->

                    if (!(SecurityManager.isRecoveryCodeSet(this@MainActivity)))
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
                                        "quarantine_mode" -> QuarantineScreen()
                                        "patched_apk_enforcer" -> PatchedApkEnforcerScreen()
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
                                        "appearance" -> AppearanceScreen()
                                        "config_backup" -> ConfigBackupScreen()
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

                    if (BuildConfig.ENABLE_GITHUB_UPDATER) {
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
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_INITIAL_SCREEN)?.let { screen ->
            pendingScreen.value = screen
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
        const val EXTRA_INITIAL_SCREEN = "extra_initial_screen"
    }
}

@Composable
private fun resolveScreenTitle(currentScreen: String, navViewModel: NavigationViewModel): String =
    when (currentScreen) {
        "restrictions" -> stringResource(R.string.restrictions)
        "apps" -> stringResource(R.string.apps)
        "config" -> stringResource(R.string.config)
        "setup_device_owner" -> stringResource(R.string.device_owner_state)
        "device_owner_texts" -> stringResource(R.string.device_owner_texts)
        "activity_blocker" -> stringResource(R.string.blocked_activities)
        "browser_restrictions" -> stringResource(R.string.browser_restrictions)
        "blocked_words" -> stringResource(R.string.blocked_words_feat)
        "visual_blocking" -> stringResource(R.string.visual_blocking)
        "quarantine_mode" -> stringResource(R.string.quarantine_mode)
        "patched_apk_enforcer" -> stringResource(R.string.patched_apk_enforcer)
        "block_history" -> stringResource(R.string.visual_blocking_recent_triggers)
        "impulse_lock" -> stringResource(R.string.impulse_lock)
        "focus_mode" -> stringResource(R.string.focus_mode)
        "usage_warning" -> stringResource(R.string.usage_warning_settings)
        "color_filters" -> stringResource(R.string.color_filter_settings)
        "suspension_logs" -> stringResource(R.string.suspension_logs)
        "stats_dashboard" -> stringResource(R.string.stats_dashboard)
        "permanent_restrictions" -> stringResource(R.string.permanent_restrictions)
        "hide_apps" -> stringResource(R.string.hide_apps)
        "trusted_apps" -> stringResource(R.string.trusted_apps)
        "appearance" -> stringResource(R.string.appearance_settings)
        "config_backup" -> stringResource(R.string.config_backup_title)
        "app_restrictions" -> navViewModel.selectedAppForRestrictions?.let {
            stringResource(R.string.manage_restrictions, it.name)
        } ?: stringResource(R.string.manage_app_restrictions)
        else -> stringResource(R.string.app_name)
    }
