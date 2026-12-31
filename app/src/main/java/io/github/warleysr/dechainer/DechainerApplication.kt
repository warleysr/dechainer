package io.github.warleysr.dechainer

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import io.github.warleysr.dechainer.data.AccessibilityBootProtection
import io.github.warleysr.dechainer.data.AccessibilityKeepAliveSettings
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.BrowserRestrictionsManager
import io.github.warleysr.dechainer.data.ColorFilterController
import io.github.warleysr.dechainer.data.CrashLogRepository
import io.github.warleysr.dechainer.data.CuratedBlockedApps
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.FocusMode
import io.github.warleysr.dechainer.data.NonCompliantBrowsers
import io.github.warleysr.dechainer.data.PatchedApkEnforcer
import io.github.warleysr.dechainer.data.QuarantineManager
import io.github.warleysr.dechainer.data.TrustedApps
import io.github.warleysr.dechainer.data.TrustedAppsPause
import io.github.warleysr.dechainer.notifications.AccessibilityKeepAliveService
import io.github.warleysr.dechainer.notifications.HiddenAppsNotifier
import io.github.warleysr.dechainer.utils.LocaleUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.lsposed.hiddenapibypass.HiddenApiBypass
import timber.log.Timber

class DechainerApplication : Application() {

    companion object {
        private lateinit var instance: DechainerApplication

        fun getInstance() : DechainerApplication {
            return instance
        }
    }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var unlockedInitialized = false

    private val userUnlockedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_UNLOCKED) {
                runCatching { unregisterReceiver(this) }
                ensureUnlockedInitialized()
            }
        }
    }

    private val accessibilitySettingObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(this@DechainerApplication)
        }
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val packageName = intent?.data?.encodedSchemeSpecificPart
            when (intent?.action) {
                Intent.ACTION_PACKAGE_ADDED -> {
                    if (packageName != null) {
                        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                        ApkUpdateInstaller.handlePackageAddedDuringUpdateWindow(
                            this@DechainerApplication,
                            packageName,
                            replacing
                        )
                    }
                }
                Intent.ACTION_PACKAGE_FULLY_REMOVED -> {
                    if (packageName != null) {
                        AppRepository.clearManualSuspension(packageName)
                        QuarantineManager.removeQuarantine(this@DechainerApplication, packageName)
                    }
                }
            }
            AppRepository.invalidateCache()
            applicationScope.launch { AppRepository.getApps() }
        }
    }

    override fun onCreate() {
        super.onCreate()

        instance = this

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("")
            } catch (e: Throwable) {
                Timber.e(e, "Failed to add hidden api exemptions")
            }
        }

        // During Direct Boot (LOCKED_BOOT_COMPLETED), Credential Encrypted storage is unavailable.
        // Defer CE-backed initialization until the user unlocks the device.
        val userManager = getSystemService(UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) {
            registerReceiver(userUnlockedReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
            return
        }

        ensureUnlockedInitialized()
    }

    /** Completes CE-storage initialization once the user is unlocked. Safe to call repeatedly. */
    fun ensureUnlockedInitialized() {
        synchronized(this) {
            if (unlockedInitialized) return
            val userManager = getSystemService(UserManager::class.java)
            if (userManager != null && !userManager.isUserUnlocked) return
            unlockedInitialized = true
        }

        CrashLogRepository.install(this)

        LocaleUtils.ensureWesternDigits(this)

        registerReceiver(packageChangeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })

        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            accessibilitySettingObserver
        )
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
            false,
            accessibilitySettingObserver
        )

        applicationScope.launch {
            CrashLogRepository.captureHistoricalProcessExits(this@DechainerApplication)
        }

        applicationScope.launch {
            AppRepository.getApps()
        }

        applicationScope.launch {
            DeviceOwnerRepository.restoreStuckUserSetupComplete()
        }

        applicationScope.launch {
            NonCompliantBrowsers.syncIfNeeded(this@DechainerApplication)
        }

        applicationScope.launch {
            CuratedBlockedApps.syncIfNeeded(this@DechainerApplication)
        }

        applicationScope.launch {
            PatchedApkEnforcer.syncRulesIfNeeded(this@DechainerApplication)
        }

        QuarantineManager.expireDueQuarantines(this)

        applicationScope.launch {
            BrowserRestrictionsManager(this@DechainerApplication).applyDnsOverHttpsRestriction()
        }

        releaseOrphanedColorFilters()

        // Catches up with a focus phase that ran out while the process was dead, and re-arms its alarm.
        FocusMode.sync(this)

        // Applies any imported permanent restrictions whose 48-hour waiting period has elapsed.
        io.github.warleysr.dechainer.data.PermanentRestrictionsManager.applyPendingImportWithDefaults(this)

        // Keeps the persistent notification visible if Hide Apps has unhidden apps.
        HiddenAppsNotifier.sync(this)

        // Ends a trusted-apps pause that expired or outlived a reboot, otherwise resumes watching it.
        // Runs off the main thread because resume() may fall back to a blocking Shizuku call.
        applicationScope.launch {
            TrustedAppsPause.sync(this@DechainerApplication)
        }
        TrustedApps.pruneRestrictedPackages(this)
        TrustedApps.syncLauncherEntry(this)

        if (AccessibilityKeepAliveSettings.isEnabled(this) && DechainerAccessibilityService.isServiceEnabled(this)) {
            AccessibilityKeepAliveService.start(this)
        }
    }

    // A killed process skips the service's onUnbind, leaving the modes applied.
    private fun releaseOrphanedColorFilters() {
        if (!ColorFilterController.isApplied(this)) return
        if (!DechainerAccessibilityService.isServiceEnabled(this)) ColorFilterController.release(this)
    }
}
