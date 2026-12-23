package io.github.warleysr.dechainer.notifications

import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import io.github.warleysr.dechainer.data.TrustedAppsPause
import io.github.warleysr.dechainer.utils.UsageAccess
import timber.log.Timber

/**
 * Watches a trusted-apps pause while the Accessibility Service is off and ends it; see [TrustedAppsPause]
 * for when.
 */
class TrustedAppsPauseService : Service() {
    // Each tick queries usage events and the package manager, so it runs on its own thread. The screen
    // receiver uses the same thread, so the fields below are only touched there.
    private val thread = HandlerThread("TrustedAppsPause").apply { start() }
    private val handler = Handler(thread.looper)

    // Usage events are read incrementally, so what's on screen stays known however long the user stays put.
    private var visible: Set<String>? = null
    private var lastQueryMillis = 0L
    private var leftSinceElapsed: Long? = null
    private var screenOff = false

    private val tick = object : Runnable {
        override fun run() {
            val context = this@TrustedAppsPauseService
            if (!TrustedAppsPause.isPaused(context)) {
                stopSelf()
                return
            }
            if (!UsageAccess.isGranted(context)) {
                Timber.d("Trusted apps: resuming (usage access revoked)")
                TrustedAppsPause.resume(context)
                return
            }
            val nowMillis = System.currentTimeMillis()
            // Re-reads a few seconds back: events are stored a little after they happen.
            val querySince = minOf(lastQueryMillis, nowMillis) - OVERLAP_MS
            visible = TrustedAppsPause.readForeground(context, querySince, visible)
            lastQueryMillis = nowMillis

            val now = SystemClock.elapsedRealtime()
            val visiblePackages = TrustedAppsPause.packagesOf(visible)
            if (TrustedAppsPause.hasRestrictedAppVisible(context, visiblePackages)) {
                Timber.d("Trusted apps: resuming immediately (restricted app visible=$visiblePackages)")
                TrustedAppsPause.resume(context)
                return
            }
            val keyguardLocked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            val left = screenOff || keyguardLocked ||
                TrustedAppsPause.hasLeftTrustedApps(
                    context, visiblePackages, TrustedAppsPause.elapsedSincePause(context)
                )
            val startingTrip = left && leftSinceElapsed == null
            leftSinceElapsed = if (left) leftSinceElapsed ?: now else null
            if (startingTrip) {
                if (!TrustedAppsPause.startTrip(context)) {
                    Timber.d("Trusted apps: resuming (trip limit reached)")
                    TrustedAppsPause.resume(context)
                    return
                }
                TrustedAppsNotifier.update(context)
            }
            if (resumeIfExpired(now)) return
            handler.postDelayed(this, TICK_MS)
        }
    }

    // A locked screen counts as being away. The CPU may sleep meanwhile, so the away time is checked
    // when the screen comes back on, before the unlock can reset it.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON && resumeIfExpired(SystemClock.elapsedRealtime())) return
            screenOff = intent.action == Intent.ACTION_SCREEN_OFF
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    private fun resumeIfExpired(nowElapsed: Long): Boolean {
        if (TrustedAppsPause.remainingMillis(this) > 0L &&
            !TrustedAppsPause.returnWindowExpired(this, leftSinceElapsed, nowElapsed)
        ) return false
        Timber.d("Trusted apps: resuming (visible=$visible)")
        TrustedAppsPause.resume(this)
        return true
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, null, handler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground() must follow every startForegroundService(), even if the pause already ended.
        try {
            ServiceCompat.startForeground(
                this, TrustedAppsNotifier.NOTIFICATION_ID, TrustedAppsNotifier.build(this),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
        } catch (e: Exception) {
            Timber.w(e, "Trusted apps: could not go foreground, resuming protection")
            handler.post { TrustedAppsPause.resume(applicationContext) }
            stopSelf()
            return START_NOT_STICKY
        }
        if (!TrustedAppsPause.isPaused(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.post {
            if (lastQueryMillis == 0L) {
                lastQueryMillis = System.currentTimeMillis() - INITIAL_LOOKBACK_MS
                visible = TrustedAppsPause.visibleAtStart(this).ifEmpty { null }
            }
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        unregisterReceiver(screenReceiver)
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val TICK_MS = 1_000L
        const val INITIAL_LOOKBACK_MS = 60_000L
        const val OVERLAP_MS = 10_000L
    }
}

/** Resumes protection from the notification action or the deadline alarm. Not exported. */
class TrustedAppsPauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RESUME) return
        // resume() may fall back to a blocking Shizuku call, so it runs off the main thread.
        val pending = goAsync()
        Thread {
            try {
                TrustedAppsPause.resume(context.applicationContext)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_RESUME = "io.github.warleysr.dechainer.trustedapps.RESUME"
    }
}
