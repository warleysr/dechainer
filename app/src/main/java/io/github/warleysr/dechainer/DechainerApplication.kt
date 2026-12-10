package io.github.warleysr.dechainer

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import io.github.warleysr.dechainer.data.AccessibilityKeepAliveSettings
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.ColorFilterController
import io.github.warleysr.dechainer.data.CrashLogRepository
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.FocusMode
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

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_PACKAGE_FULLY_REMOVED) {
                val packageName = intent.data?.encodedSchemeSpecificPart
                if (packageName != null) {
                    AppRepository.clearManualSuspension(packageName)
                }
            }
            AppRepository.invalidateCache()
            applicationScope.launch { AppRepository.getApps() }
        }
    }

    override fun onCreate() {
        super.onCreate()

        instance = this

        CrashLogRepository.install(this)

        LocaleUtils.ensureWesternDigits(this)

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

        registerReceiver(packageChangeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })

        applicationScope.launch {
            CrashLogRepository.captureHistoricalProcessExits(this@DechainerApplication)
        }

        applicationScope.launch {
            AppRepository.getApps()
        }

        applicationScope.launch {
            DeviceOwnerRepository.restoreStuckUserSetupComplete()
        }

        releaseOrphanedColorFilters()

        // Catches up with a focus phase that ran out while the process was dead, and re-arms its alarm.
        FocusMode.sync(this)

        // Keeps the persistent notification visible if Hide Apps has unhidden apps.
        HiddenAppsNotifier.sync(this)

        // Ends a trusted-apps pause that expired or outlived a reboot, otherwise resumes watching it.
        // Runs off the main thread because resume() may fall back to a blocking Shizuku call.
        applicationScope.launch {
            TrustedAppsPause.sync(this@DechainerApplication)
        }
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
