package io.github.warleysr.dechainer.data

import android.app.Notification
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.notifications.HiddenAppsNotifier
import io.github.warleysr.dechainer.notifications.HiddenAppsReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDevicePolicyManager
import org.robolectric.shadows.ShadowPackageManager

@RunWith(RobolectricTestRunner::class)
class HiddenAppsManagerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var dpm: DevicePolicyManager
    private lateinit var shadowDpm: ShadowDevicePolicyManager
    private lateinit var shadowPm: ShadowPackageManager

    private val bankPkg = "com.nu.production"
    private val bank2Pkg = "com.itau"
    private val blockedPkg = "com.blocked.app"
    private val suspendedPkg = "com.suspended.app"

    @Before
    fun setUp() {
        dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowDpm = shadowOf(dpm)
        shadowPm = shadowOf(context.packageManager)

        shadowDpm.setActiveAdmin(DeviceAdmin.component)
        shadowDpm.setDeviceOwner(DeviceAdmin.component)

        listOf(bankPkg, bank2Pkg, blockedPkg, suspendedPkg).forEach { pkg ->
            val info = PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply { packageName = pkg }
            }
            shadowPm.installPackage(info)
        }

        context.getSharedPreferences("quick_hidden_apps_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("hidden_apps_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("manual_suspensions_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        AppRepository.invalidateCache()
    }

    @Test
    fun `toggle hides and unhides selected apps via DPC`() {
        HiddenAppsManager.setSelectedPackages(context, setOf(bankPkg, bank2Pkg))
        assertFalse(HiddenAppsManager.isHidingActive(context))
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))

        val activeAfterHide = HiddenAppsManager.toggleHiding(context)
        assertTrue(activeAfterHide)
        assertTrue(HiddenAppsManager.isHidingActive(context))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))

        val activeAfterShow = HiddenAppsManager.toggleHiding(context)
        assertFalse(activeAfterShow)
        assertFalse(HiddenAppsManager.isHidingActive(context))
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))
    }

    @Test
    fun `self package is never added to selected list`() {
        HiddenAppsManager.setSelectedPackages(context, setOf(context.packageName, bankPkg))
        assertEquals(setOf(bankPkg), HiddenAppsManager.getSelectedPackages(context))
    }

    @Test
    fun `cannot activate hiding when list is empty`() {
        HiddenAppsManager.setHidingActive(context, true)
        assertFalse(HiddenAppsManager.isHidingActive(context))
    }

    @Test
    fun `adding and removing apps while active reconciles DPC state immediately`() {
        HiddenAppsManager.setSelectedPackages(context, setOf(bankPkg))
        HiddenAppsManager.setHidingActive(context, true)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))

        // Add second app while active -> immediately hidden
        HiddenAppsManager.addPackage(context, bank2Pkg)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))

        // Remove first app while active -> immediately unhidden
        HiddenAppsManager.removePackage(context, bankPkg)
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))

        // Remove last app -> unhides it and deactivates hiding mode
        HiddenAppsManager.removePackage(context, bank2Pkg)
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bank2Pkg))
        assertFalse(HiddenAppsManager.isHidingActive(context))
    }

    @Test
    fun `manually blocked app prevails and cannot be unhidden by toggling Hide Apps`() {
        AppRepository.setAppHidden(blockedPkg, true)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, blockedPkg))
        assertTrue(AppRepository.isAppBlocked(blockedPkg))

        HiddenAppsManager.setSelectedPackages(context, setOf(blockedPkg, bankPkg))
        HiddenAppsManager.setHidingActive(context, true)

        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, blockedPkg))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertFalse(HiddenAppsManager.isClaimed(context, blockedPkg))
        assertTrue(HiddenAppsManager.isClaimed(context, bankPkg))

        // Turn off Hide Apps -> bankPkg becomes visible, blockedPkg MUST stay hidden
        HiddenAppsManager.setHidingActive(context, false)
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, blockedPkg))
        assertTrue(AppRepository.isAppBlocked(blockedPkg))
    }

    @Test
    fun `removing a blocked app from Hide Apps list while active does not unhide it`() {
        AppRepository.setAppHidden(blockedPkg, true)
        HiddenAppsManager.setSelectedPackages(context, setOf(blockedPkg, bankPkg))
        HiddenAppsManager.setHidingActive(context, true)

        HiddenAppsManager.removePackage(context, blockedPkg)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, blockedPkg))
        assertTrue(AppRepository.isAppBlocked(blockedPkg))
    }

    @Test
    fun `legacy externally hidden app in DPC is not claimed or unhidden`() {
        // Hidden directly in DPC without being in AppRepository's hidden_apps_prefs
        dpm.setApplicationHidden(DeviceAdmin.component, blockedPkg, true)

        HiddenAppsManager.setSelectedPackages(context, setOf(blockedPkg))
        HiddenAppsManager.setHidingActive(context, true)
        assertFalse(HiddenAppsManager.isClaimed(context, blockedPkg))

        HiddenAppsManager.setHidingActive(context, false)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, blockedPkg))
    }

    @Test
    fun `blocking an app after Hide Apps hid it transfers ownership so Hide Apps cannot unhide it`() {
        HiddenAppsManager.setSelectedPackages(context, setOf(bankPkg))
        HiddenAppsManager.setHidingActive(context, true)
        assertTrue(HiddenAppsManager.isClaimed(context, bankPkg))

        // User explicitly blocks the app in AppsTab while it is quick-hidden
        AppRepository.setAppHidden(bankPkg, true)
        assertTrue(AppRepository.isAppBlocked(bankPkg))
        assertFalse(HiddenAppsManager.isClaimed(context, bankPkg))

        // Turning off Hide Apps MUST NOT bypass the block
        HiddenAppsManager.setHidingActive(context, false)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
    }

    @Test
    fun `unblocking a blocked app while Hide Apps is active keeps it quick-hidden until Hide Apps is turned off`() {
        AppRepository.setAppHidden(bankPkg, true)
        HiddenAppsManager.setSelectedPackages(context, setOf(bankPkg))
        HiddenAppsManager.setHidingActive(context, true)

        // User unblocks in AppsTab (after recovery code)
        AppRepository.setAppHidden(bankPkg, false)
        assertFalse(AppRepository.isAppBlocked(bankPkg))
        assertTrue(HiddenAppsManager.isClaimed(context, bankPkg))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))

        // Turning off Hide Apps now unhides it
        HiddenAppsManager.setHidingActive(context, false)
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
    }

    @Test
    fun `suspended app remains suspended after hiding and unhiding`() {
        dpm.setPackagesSuspended(DeviceAdmin.component, arrayOf(suspendedPkg), true)
        assertTrue(dpm.isPackageSuspended(DeviceAdmin.component, suspendedPkg))

        HiddenAppsManager.setSelectedPackages(context, setOf(suspendedPkg))
        HiddenAppsManager.setHidingActive(context, true)
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, suspendedPkg))

        HiddenAppsManager.setHidingActive(context, false)
        assertFalse(dpm.isApplicationHidden(DeviceAdmin.component, suspendedPkg))
        assertTrue(dpm.isPackageSuspended(DeviceAdmin.component, suspendedPkg))
    }

    @Test
    fun `persistent notification is shown when apps are visible and hides them when tapped`() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)

        // Selecting apps while visible posts ongoing notification
        HiddenAppsManager.setSelectedPackages(context, setOf(bankPkg))
        val notif = shadowNm.getNotification(HiddenAppsNotifier.NOTIFICATION_ID)
        assertTrue(notif != null)
        assertTrue((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0)

        // Tapping notification triggers HiddenAppsReceiver which hides apps and cancels notification
        HiddenAppsReceiver().onReceive(context, Intent(HiddenAppsReceiver.ACTION_HIDE_APPS))
        assertTrue(HiddenAppsManager.isHidingActive(context))
        assertTrue(dpm.isApplicationHidden(DeviceAdmin.component, bankPkg))
        assertTrue(shadowNm.getNotification(HiddenAppsNotifier.NOTIFICATION_ID) == null)

        // Showing apps again restores the persistent notification
        HiddenAppsManager.setHidingActive(context, false)
        assertTrue(shadowNm.getNotification(HiddenAppsNotifier.NOTIFICATION_ID) != null)
    }
}
