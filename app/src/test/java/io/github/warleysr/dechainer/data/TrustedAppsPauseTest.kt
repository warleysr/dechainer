package io.github.warleysr.dechainer.data

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Process
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerDeviceAdminReceiver
import io.github.warleysr.dechainer.activities.TrustedAppsLauncherActivity
import io.github.warleysr.dechainer.data.TrustedApps.Limit
import io.github.warleysr.dechainer.data.TrustedAppsPause.Result
import io.github.warleysr.dechainer.models.ColorFilterMode
import io.github.warleysr.dechainer.models.ColorFilterScope
import io.github.warleysr.dechainer.models.ScreenBlockMode
import io.github.warleysr.dechainer.models.ScreenBlockRule
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.SessionLimitConfig
import io.github.warleysr.dechainer.models.TimeLimit
import io.github.warleysr.dechainer.models.TimeWindow
import io.github.warleysr.dechainer.models.TimeWindows
import io.github.warleysr.dechainer.notifications.TrustedAppsPauseService
import androidx.core.content.edit
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
class TrustedAppsPauseTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val bank = "com.example.bank"
    private val bank2 = "com.example.bank2"
    private val otherService = "com.example.reader/com.example.reader.ReaderService"
    private val selfService get() = ComponentName(context, DechainerAccessibilityService::class.java).flattenToString()
    private val later = TrustedAppsPause.LAUNCH_GRACE_MS + 1

    @Before
    fun setUp() {
        ScreenBlockerRepository.resetCacheForTests()
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        setUsageAccess(AppOpsManager.MODE_ALLOWED)
        installApp(bank, system = false, launchable = true)
        installApp(bank2, system = false, launchable = true)
        TrustedApps.addPackage(context, bank)
        TrustedApps.addPackage(context, bank2)
    }

    private fun setUsageAccess(mode: Int) {
        shadowOf(context.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, mode)
    }

    private fun installApp(pkg: String, system: Boolean, launchable: Boolean, home: Boolean = false) {
        val shadowPm = shadowOf(context.packageManager)
        shadowPm.installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                if (system) flags = flags or ApplicationInfo.FLAG_SYSTEM
            }
        })
        val resolveInfo = ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.Main" } }
        if (launchable) {
            shadowPm.addResolveInfoForIntent(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), resolveInfo
            )
        }
        if (home) shadowPm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), resolveInfo)
    }

    private fun enabledServices() =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()

    @Test
    fun `own package can never be added`() {
        TrustedApps.addPackage(context, context.packageName)
        assertEquals(setOf(bank, bank2), TrustedApps.getPackages(context))
    }

    @Test
    fun `defaults are 10 min, a 30 s window, 3 trips and a 2 min cooldown`() {
        assertEquals(10, TrustedApps.get(context, Limit.MAX_PAUSE_MINUTES))
        assertEquals(30, TrustedApps.get(context, Limit.RETURN_WINDOW_SECONDS))
        assertEquals(3, TrustedApps.get(context, Limit.TRIPS_PER_PAUSE))
        assertEquals(2, TrustedApps.get(context, Limit.COOLDOWN_MINUTES))
    }

    @Test
    fun `longer pauses, return windows and more trips loosen, a shorter cooldown loosens`() {
        assertTrue(Limit.MAX_PAUSE_MINUTES.isLoosening(new = 15, current = 10))
        assertTrue(Limit.RETURN_WINDOW_SECONDS.isLoosening(new = 60, current = 30))
        assertTrue(Limit.TRIPS_PER_PAUSE.isLoosening(new = 5, current = 3))
        assertTrue(Limit.COOLDOWN_MINUTES.isLoosening(new = 1, current = 2))
        assertFalse(Limit.MAX_PAUSE_MINUTES.isLoosening(new = 5, current = 10))
        assertFalse(Limit.COOLDOWN_MINUTES.isLoosening(new = 5, current = 2))
    }

    @Test
    fun `custom values within bounds are accepted`() {
        TrustedApps.set(context, Limit.MAX_PAUSE_MINUTES, 12)
        TrustedApps.set(context, Limit.RETURN_WINDOW_SECONDS, 45)
        TrustedApps.set(context, Limit.TRIPS_PER_PAUSE, 4)
        TrustedApps.set(context, Limit.COOLDOWN_MINUTES, 3)

        assertEquals(12, TrustedApps.get(context, Limit.MAX_PAUSE_MINUTES))
        assertEquals(45, TrustedApps.get(context, Limit.RETURN_WINDOW_SECONDS))
        assertEquals(4, TrustedApps.get(context, Limit.TRIPS_PER_PAUSE))
        assertEquals(3, TrustedApps.get(context, Limit.COOLDOWN_MINUTES))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `values outside the allowed bounds are rejected`() {
        TrustedApps.set(context, Limit.TRIPS_PER_PAUSE, 100)
    }

    @Test
    fun `refuses to pause for an app that is not on the list`() {
        assertEquals(Result.NOT_ALLOWED, TrustedAppsPause.pauseForApp(context, "com.example.browser"))
        assertFalse(TrustedAppsPause.isPaused(context))
    }

    @Test
    fun `refuses to pause without the secure settings permission`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        assertEquals(Result.NOT_ALLOWED, TrustedAppsPause.pauseForApp(context, bank))
        assertFalse(TrustedAppsPause.isPaused(context))
    }

    @Test
    fun `refuses to pause without usage access, since leaving couldn't be detected`() {
        setUsageAccess(AppOpsManager.MODE_IGNORED)
        assertEquals(Result.NOT_ALLOWED, TrustedAppsPause.pauseForApp(context, bank))
        assertFalse(TrustedAppsPause.isPaused(context))
    }

    @Test
    fun `pausing starts the watcher for the foreground app`() {
        assertEquals(Result.STARTED, TrustedAppsPause.pauseForApp(context, bank))

        assertTrue(TrustedAppsPause.isPaused(context))
        assertEquals(bank, TrustedAppsPause.getPausedPackage(context))
        val app = shadowOf(context as Application)
        assertEquals(TrustedAppsPauseService::class.java.name, app.nextStartedService.component?.className)
        assertTrue("$bank/" in TrustedAppsPause.visibleAtStart(context))
    }

    @Test
    fun `pause runs out after the configured maximum`() {
        TrustedApps.set(context, Limit.MAX_PAUSE_MINUTES, 45)
        TrustedAppsPause.pauseForApp(context, bank)

        ShadowSystemClock.advanceBy(Duration.ofMinutes(44))
        assertEquals(Duration.ofMinutes(1).toMillis(), TrustedAppsPause.remainingMillis(context))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        assertEquals(0L, TrustedAppsPause.remainingMillis(context))
    }

    @Test
    fun `switching trusted apps keeps the pause's start and trip count`() {
        TrustedAppsPause.pauseForApp(context, bank)
        TrustedAppsPause.startTrip(context)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(4))
        TrustedAppsPause.pauseForApp(context, bank2)

        assertEquals(bank2, TrustedAppsPause.getPausedPackage(context))
        assertEquals(Duration.ofMinutes(6).toMillis(), TrustedAppsPause.remainingMillis(context))
        assertEquals(Limit.TRIPS_PER_PAUSE.default - 1, TrustedAppsPause.tripsLeft(context))
    }

    @Test
    fun `trips are allowed up to the limit, the next one ends the pause`() {
        TrustedApps.set(context, Limit.TRIPS_PER_PAUSE, 2)
        TrustedAppsPause.pauseForApp(context, bank)

        assertTrue(TrustedAppsPause.startTrip(context))
        assertTrue(TrustedAppsPause.startTrip(context))
        assertEquals(0, TrustedAppsPause.tripsLeft(context))
        assertFalse(TrustedAppsPause.startTrip(context))
    }

    @Test
    fun `return window expires only after the whole window away`() {
        val window = Limit.RETURN_WINDOW_SECONDS.default * 1_000L
        assertFalse(TrustedAppsPause.returnWindowExpired(context, null, 100_000L + window))
        assertFalse(TrustedAppsPause.returnWindowExpired(context, 100_000L, 100_000L + window - 1))
        assertTrue(TrustedAppsPause.returnWindowExpired(context, 100_000L, 100_000L + window))
    }

    @Test
    fun `a new pause is refused during the cooldown, then allowed`() {
        TrustedAppsPause.pauseForApp(context, bank)
        TrustedAppsPause.resume(context)

        assertEquals(Result.COOLDOWN, TrustedAppsPause.pauseForApp(context, bank))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(Limit.COOLDOWN_MINUTES.default.toLong()))
        assertEquals(Result.STARTED, TrustedAppsPause.pauseForApp(context, bank))
        assertEquals(Limit.TRIPS_PER_PAUSE.default, TrustedAppsPause.tripsLeft(context))
    }

    @Test
    fun `resuming when nothing was paused doesn't start a cooldown`() {
        TrustedAppsPause.resume(context)
        assertEquals(0L, TrustedAppsPause.cooldownRemainingMillis(context))
    }

    @Test
    fun `a reboot ends the pause and the cooldown`() {
        TrustedAppsPause.pauseForApp(context, bank)
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 99)

        assertEquals(0L, TrustedAppsPause.remainingMillis(context))
        TrustedAppsPause.sync(context)
        assertFalse(TrustedAppsPause.isPaused(context))
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 100)
        assertEquals(0L, TrustedAppsPause.cooldownRemainingMillis(context))
    }

    @Test
    fun `resume re-enables the service and keeps other services`() {
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "$otherService:$selfService"
        )
        TrustedAppsPause.pauseForApp(context, bank)
        assertEquals(otherService, enabledServices())

        TrustedAppsPause.resume(context)

        assertFalse(TrustedAppsPause.isPaused(context))
        assertNull(TrustedAppsPause.getPausedPackage(context))
        assertEquals("$otherService:$selfService", enabledServices())
        assertEquals(1, Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED))
    }

    @Test
    fun `resume leaves the service off if it was off before the pause`() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, otherService)
        TrustedAppsPause.pauseForApp(context, bank)

        TrustedAppsPause.resume(context)

        assertEquals(otherService, enabledServices())
    }

    @Test
    fun `resume when nothing is paused leaves the setting alone`() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, otherService)
        TrustedAppsPause.resume(context)
        assertEquals(otherService, enabledServices())
    }

    @Test
    fun `leaving is only detected after the launch grace period`() {
        val grace = TrustedAppsPause.LAUNCH_GRACE_MS
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.browser"), grace - 1))
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.browser"), grace))
    }

    @Test
    fun `trusted apps, Dechainer and system prompts don't count as leaving`() {
        installApp("com.example.systemprompt", system = true, launchable = false)
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, setOf(bank), later))
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, setOf(context.packageName), later))
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.systemprompt"), later))
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, null, later))
    }

    @Test
    fun `the home screen counts as leaving, even as a system app without a launcher entry`() {
        installApp("com.example.home", system = true, launchable = false, home = true)
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.home"), later))
    }

    @Test
    fun `launchable or non-system apps count as leaving, even preinstalled ones`() {
        installApp("com.example.preinstalledbrowser", system = true, launchable = true)
        installApp("com.example.overlayapp", system = false, launchable = false)
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.preinstalledbrowser"), later))
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf("com.example.overlayapp"), later))
    }

    @Test
    fun `nothing resumed in this profile (another profile or the lock screen) counts as leaving`() {
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, emptySet(), later))
    }

    @Test
    fun `a non-trusted app beside a trusted one, as in split screen, counts as leaving`() {
        assertFalse(TrustedAppsPause.hasLeftTrustedApps(context, setOf(bank, context.packageName), later))
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf(bank, "com.example.browser"), later))
    }

    private fun replay(start: Set<String>, vararg events: Triple<Int, String, String>) =
        events.fold(start) { visible, (type, pkg, cls) -> TrustedAppsPause.applyUsageEvent(visible, type, pkg, cls) }

    private val resumed = UsageEvents.Event.ACTIVITY_RESUMED
    private val paused = UsageEvents.Event.ACTIVITY_PAUSED

    @Test
    fun `every resumed activity stays visible until it stops`() {
        val visible = replay(
            emptySet(),
            Triple(resumed, "com.example.browser", "Main"),
            Triple(resumed, bank, "Main"),
        )
        assertEquals(setOf("com.example.browser", bank), TrustedAppsPause.packagesOf(visible))
        assertEquals(setOf(bank), TrustedAppsPause.packagesOf(replay(visible, Triple(UsageEvents.Event.ACTIVITY_STOPPED, "com.example.browser", "Main"))))
    }

    @Test
    fun `a paused activity stays on screen until it stops, as in picture-in-picture`() {
        val stopped = UsageEvents.Event.ACTIVITY_STOPPED
        val inPip = replay(
            emptySet(),
            Triple(resumed, "com.example.video", "Main"),
            Triple(paused, "com.example.video", "Main"),
            Triple(resumed, bank, "Main"),
        )
        assertEquals(setOf("com.example.video", bank), TrustedAppsPause.packagesOf(inPip))
        assertEquals(setOf(bank), TrustedAppsPause.packagesOf(replay(inPip, Triple(stopped, "com.example.video", "Main"))))
    }

    @Test
    fun `replaying events already read gives the same result`() {
        val events = arrayOf(
            Triple(resumed, bank, "Main"),
            Triple(paused, bank, "Main"),
            Triple(resumed, "com.example.browser", "Main"),
        )
        val once = replay(emptySet(), *events)
        assertEquals(once, replay(once, *events))
    }

    @Test
    fun `an app seen when the pause began leaves the set when it stops`() {
        val start = setOf("com.example.browser/")
        assertEquals(start, replay(start, Triple(resumed, bank, "Main")) - "$bank/Main")
        assertEquals(emptySet<String>(), replay(start, Triple(UsageEvents.Event.ACTIVITY_STOPPED, "com.example.browser", "Other")))
    }

    @Test
    fun `removing an app from the list makes leaving to it count`() {
        TrustedApps.removePackage(context, bank)
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf(bank), later))
    }

    @Test
    fun `launcher entry is disabled by default and enabled only when toggled on with apps in the list`() {
        val component = ComponentName(context, TrustedAppsLauncherActivity::class.java)
        assertFalse(TrustedApps.isLauncherEntryEnabled(context))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            context.packageManager.getComponentEnabledSetting(component)
        )

        TrustedApps.setLauncherEntryEnabled(context, true)
        assertTrue(TrustedApps.isLauncherEntryEnabled(context))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            context.packageManager.getComponentEnabledSetting(component)
        )

        TrustedApps.removePackage(context, bank)
        TrustedApps.removePackage(context, bank2)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            context.packageManager.getComponentEnabledSetting(component)
        )

        TrustedApps.addPackage(context, bank)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            context.packageManager.getComponentEnabledSetting(component)
        )

        TrustedApps.setLauncherEntryEnabled(context, false)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            context.packageManager.getComponentEnabledSetting(component)
        )
    }

    @Test
    fun `pauseAndLaunch pauses the accessibility service and starts the trusted app`() = runTest {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "$otherService:$selfService")
        assertEquals(Result.STARTED, TrustedAppsPause.pauseAndLaunch(context, bank))
        assertTrue(TrustedAppsPause.isPaused(context))
        assertEquals(otherService, enabledServices())
        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(bank, started?.component?.packageName)
    }

    @Test
    fun `pauseAndLaunch refuses apps not on the trusted list`() = runTest {
        installApp("com.example.other", system = false, launchable = true)
        assertEquals(Result.NOT_ALLOWED, TrustedAppsPause.pauseAndLaunch(context, "com.example.other"))
        assertFalse(TrustedAppsPause.isPaused(context))
        assertNull(shadowOf(context as Application).nextStartedActivity)
    }

    @Test
    fun `apps with visual blocking cannot be added to trusted apps`() {
        val reddit = "com.reddit.frontpage"
        val social = "com.example.social"
        context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(VisualBlockingSettings.KEY_ENABLED, true)
            putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, setOf(reddit, social))
        }

        assertTrue(TrustedApps.isRestricted(context, reddit))
        assertTrue(TrustedApps.isRestricted(context, social))
        assertFalse(TrustedApps.addPackage(context, reddit))
        assertFalse(TrustedApps.addPackage(context, social))
        assertFalse(reddit in TrustedApps.getPackages(context))
        assertFalse(social in TrustedApps.getPackages(context))
    }

    @Test
    fun `apps with active word blocking cannot be added to trusted apps`() {
        val browser = "com.example.browser"
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, setOf(browser))
        }

        assertTrue(TrustedApps.isRestricted(context, browser))
        assertFalse(TrustedApps.addPackage(context, browser))
        assertFalse(browser in TrustedApps.getPackages(context))
    }

    @Test
    fun `apps with screen blocker, time limits, session limits, windows, reopen, color filter or focus mode cannot be trusted`() {
        val screenPkg = "com.example.screen"
        val limitPkg = "com.example.limit"
        val sessionPkg = "com.example.session"
        val windowPkg = "com.example.window"
        val reopenPkg = "com.example.reopen"
        val colorPkg = "com.example.color"
        val focusPkg = "com.example.focus"
        val quarantinePkg = "com.example.quarantine"

        ScreenBlockerRepository.upsertRule(
            context,
            ScreenBlockRule(
                packageName = screenPkg,
                hierarchyPath = listOf("com.example.screen.FeedActivity"),
                mode = ScreenBlockMode.TOTAL
            )
        )
        AppTimeLimits.write(
            context.getSharedPreferences(AppTimeLimits.PREFS_NAME, Context.MODE_PRIVATE),
            context.getSharedPreferences(AppTimeLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE),
            limitPkg,
            TimeLimit.daily(30)
        )
        AppSessionLimits.write(
            context.getSharedPreferences(AppSessionLimits.PREFS_NAME, Context.MODE_PRIVATE),
            context.getSharedPreferences(AppSessionLimits.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE),
            sessionPkg,
            SessionLimit(daily = SessionLimitConfig(maxMinutes = 15, cooldownMinutes = 10))
        )
        AppTimeWindows.write(
            context.getSharedPreferences(AppTimeWindows.PREFS_NAME, Context.MODE_PRIVATE),
            context.getSharedPreferences(AppTimeWindows.WEEKLY_PREFS_NAME, Context.MODE_PRIVATE),
            windowPkg,
            TimeWindows.daily(listOf(TimeWindow(480, 1080)))
        )
        context.getSharedPreferences("reopen_times", Context.MODE_PRIVATE).edit {
            putInt(reopenPkg, 60)
        }
        context.getSharedPreferences(ColorFilterSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(ColorFilterSettings.KEY_ENABLED, true)
            putStringSet(ColorFilterSettings.KEY_MODES, setOf(ColorFilterMode.GRAYSCALE.name))
            putString(ColorFilterSettings.scopeKey(ColorFilterMode.GRAYSCALE), ColorFilterScope.ONLY_APPS.name)
            putStringSet(ColorFilterSettings.onlyAppsKey(ColorFilterMode.GRAYSCALE), setOf(colorPkg))
        }
        FocusMode.setApps(context, setOf(focusPkg))
        QuarantineManager.startQuarantine(context, quarantinePkg)

        val restricted = listOf(screenPkg, limitPkg, sessionPkg, windowPkg, reopenPkg, colorPkg, focusPkg, quarantinePkg)
        restricted.forEach { pkg ->
            assertTrue("Expected $pkg to be restricted", TrustedApps.isRestricted(context, pkg))
            assertFalse("Expected $pkg to be rejected from TrustedApps", TrustedApps.addPackage(context, pkg))
        }
    }

    @Test
    fun `already trusted app that becomes restricted cannot pause accessibility and is pruned`() {
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "$otherService:$selfService"
        )
        assertTrue(bank in TrustedApps.getPackages(context))

        // Add bank to blocked words after it was already in TrustedApps.
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, setOf(bank))
        }

        assertFalse(bank in TrustedApps.getPackages(context))
        assertEquals(Result.NOT_ALLOWED, TrustedAppsPause.pauseForApp(context, bank))
        assertFalse(TrustedAppsPause.isPaused(context))
        assertEquals("$otherService:$selfService", enabledServices())
        assertTrue(TrustedAppsPause.hasLeftTrustedApps(context, setOf(bank), later))

        val pruned = TrustedApps.pruneRestrictedPackages(context)
        assertEquals(setOf(bank), pruned)

        // Even if the restriction is later lifted, it stays removed from TrustedApps.
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            remove(BlockedWordsSettings.KEY_TARGET_PACKAGES)
        }
        assertFalse(bank in TrustedApps.getPackages(context))
    }

    @Test
    fun `pause suspends accessibility-restricted apps via Device Owner and unsuspends only claimed ones on resume`() {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
        shadowOf(dpm).setDeviceOwner(admin)

        val reddit = "com.reddit.frontpage"
        val browser = "com.example.browser"
        val alreadySuspended = "com.example.alreadysuspended"
        val sms = "com.example.sms"
        installApp(reddit, system = false, launchable = true)
        installApp(browser, system = false, launchable = true)
        installApp(alreadySuspended, system = false, launchable = true)
        installApp(sms, system = false, launchable = true)

        context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(VisualBlockingSettings.KEY_ENABLED, true)
            putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, setOf(reddit, alreadySuspended))
        }
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, setOf(browser))
        }
        // Pre-suspend one app to verify the pause never claims or unsuspends it.
        dpm.setPackagesSuspended(admin, arrayOf(alreadySuspended), true)

        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "$otherService:$selfService"
        )

        assertEquals(Result.STARTED, TrustedAppsPause.pauseForApp(context, bank))

        assertTrue(dpm.isPackageSuspended(admin, reddit))
        assertTrue(dpm.isPackageSuspended(admin, browser))
        assertTrue(dpm.isPackageSuspended(admin, alreadySuspended))
        assertFalse(dpm.isPackageSuspended(admin, sms))
        assertFalse(dpm.isPackageSuspended(admin, bank))
        assertEquals(setOf(reddit, browser), TrustedAppsPause.getSuspendedPackages(context))
        assertTrue(TrustedAppsPause.isHolding(context, reddit))
        assertFalse(TrustedAppsPause.isHolding(context, alreadySuspended))

        TrustedAppsPause.resume(context)

        assertFalse(dpm.isPackageSuspended(admin, reddit))
        assertFalse(dpm.isPackageSuspended(admin, browser))
        assertTrue(dpm.isPackageSuspended(admin, alreadySuspended))
        assertTrue(TrustedAppsPause.getSuspendedPackages(context).isEmpty())
    }

    @Test
    fun `hasRestrictedAppVisible detects restricted apps immediately without grace period`() {
        val browser = "com.example.browser"
        val sms = "com.example.sms"
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, setOf(browser))
        }

        assertTrue(TrustedAppsPause.hasRestrictedAppVisible(context, setOf(browser)))
        assertTrue(TrustedAppsPause.hasRestrictedAppVisible(context, setOf(bank, browser)))
        assertFalse(TrustedAppsPause.hasRestrictedAppVisible(context, setOf(bank, sms)))
        assertFalse(TrustedAppsPause.hasRestrictedAppVisible(context, emptySet()))
        assertFalse(TrustedAppsPause.hasRestrictedAppVisible(context, null))
    }
}
