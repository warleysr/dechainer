package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.models.AppGroup
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FocusModeTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        FocusMode.setApps(context, emptySet())
        FocusMode.setGroupIds(context, emptySet())
    }

    @Test
    fun `getAllTargetApps returns union of individual apps and groups`() {
        // Create groups
        val group1 = AppGroupRepository.createGroup("Social")
        AppGroupRepository.setGroupPackages(group1.id, setOf("com.instagram.android", "com.twitter.android"))

        val group2 = AppGroupRepository.createGroup("Games")
        AppGroupRepository.setGroupPackages(group2.id, setOf("com.supercell.clashroyale"))

        // Set individual apps
        FocusMode.setApps(context, setOf("com.reddit.frontpage", "com.instagram.android"))

        // Set selected group: only group 1
        FocusMode.setGroupIds(context, setOf(group1.id))

        val targets = FocusMode.getAllTargetApps(context)

        // Should contain individual apps + group 1 apps, with deduplication
        assertEquals(3, targets.size)
        assertTrue(targets.contains("com.instagram.android"))
        assertTrue(targets.contains("com.twitter.android"))
        assertTrue(targets.contains("com.reddit.frontpage"))

        // Add group 2
        FocusMode.setGroupIds(context, setOf(group1.id, group2.id))
        val targetsWithGroup2 = FocusMode.getAllTargetApps(context)
        assertEquals(4, targetsWithGroup2.size)
        assertTrue(targetsWithGroup2.contains("com.supercell.clashroyale"))

        // Remove group 1
        FocusMode.setGroupIds(context, setOf(group2.id))
        val targetsWithoutGroup1 = FocusMode.getAllTargetApps(context)
        assertEquals(3, targetsWithoutGroup1.size)
        assertTrue(targetsWithoutGroup1.contains("com.instagram.android")) // still in individual apps
        assertTrue(targetsWithoutGroup1.contains("com.reddit.frontpage"))
        assertTrue(targetsWithoutGroup1.contains("com.supercell.clashroyale"))
    }

    @Test
    fun `ending focus mode does not clear restrictions marked permanent while focus is active`() {
        val activeRestrictions = mutableSetOf<String>()
        val dpm = mockk<DevicePolicyManager>(relaxed = true)
        every { dpm.isDeviceOwnerApp(any()) } returns true
        every { dpm.isAdminActive(any()) } returns true
        every { dpm.getUserRestrictions(any()) } answers {
            Bundle().apply { activeRestrictions.forEach { putBoolean(it, true) } }
        }
        every { dpm.addUserRestriction(any(), any()) } answers {
            activeRestrictions.add(secondArg())
        }
        every { dpm.clearUserRestriction(any(), any()) } answers {
            activeRestrictions.remove(secondArg())
        }

        val permanentKey = UserManager.DISALLOW_CONFIG_VPN
        val temporaryKey = UserManager.DISALLOW_DEBUGGING_FEATURES
        FocusMode.setFocusRestrictions(context, setOf(permanentKey, temporaryKey))

        mockkObject(DeviceAdmin)
        try {
            every { DeviceAdmin.policyManager } returns dpm

            FocusMode.startFocus(context)
            assertTrue(permanentKey in activeRestrictions)
            assertTrue(temporaryKey in activeRestrictions)

            PermanentRestrictionsManager.setPermanent(
                context,
                PermanentRestrictionsManager.dpcKey(permanentKey),
                true
            )

            FocusMode.stop(context)

            assertTrue(permanentKey in activeRestrictions)
            assertFalse(temporaryKey in activeRestrictions)
        } finally {
            unmockkObject(DeviceAdmin)
        }
    }

    @Test
    fun `focus mode does not expire early after reboot when wall clock is moved forward`() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 1)
        FocusMode.setFocusMinutes(context, 30)
        FocusMode.startFocus(context)

        // Simulate reboot (BOOT_COUNT incremented) with minimal uptime since boot
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 2)
        val status = FocusMode.getStatus(context)
        assertTrue(status != null)
        assertEquals(FocusMode.Phase.FOCUS, status!!.phase)
        assertTrue(status.remainingMillis > 25 * 60_000L)

        FocusMode.stop(context)
    }
}
