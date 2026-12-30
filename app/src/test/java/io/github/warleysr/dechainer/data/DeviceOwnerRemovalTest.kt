package io.github.warleysr.dechainer.data

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeviceOwnerRemovalTest {

    @Test
    fun `unsuspendAllPackages unsuspends only currently suspended packages`() {
        val dpm = mockk<DevicePolicyManager>(relaxed = true)
        val admin = ComponentName("io.github.warleysr.dechainer", ".DechainerDeviceAdminReceiver")

        every { dpm.isPackageSuspended(admin, "com.example.blocked1") } returns true
        every { dpm.isPackageSuspended(admin, "com.example.normal") } returns false
        every { dpm.isPackageSuspended(admin, "com.example.blocked2") } returns true
        every { dpm.isPackageSuspended(admin, "com.example.missing") } throws SecurityException("not found")

        unsuspendAllPackages(
            dpm = dpm,
            admin = admin,
            installedPackages = listOf(
                "com.example.blocked1",
                "com.example.normal",
                "com.example.blocked2",
                "com.example.missing"
            )
        )

        verify(exactly = 1) {
            dpm.setPackagesSuspended(
                admin,
                arrayOf("com.example.blocked1", "com.example.blocked2"),
                false
            )
        }
    }

    @Test
    fun `unsuspendAllPackages skips setPackagesSuspended when none are suspended`() {
        val dpm = mockk<DevicePolicyManager>(relaxed = true)
        val admin = ComponentName("io.github.warleysr.dechainer", ".DechainerDeviceAdminReceiver")

        every { dpm.isPackageSuspended(admin, any()) } returns false

        unsuspendAllPackages(
            dpm = dpm,
            admin = admin,
            installedPackages = listOf("com.example.a", "com.example.b")
        )

        verify(exactly = 0) {
            dpm.setPackagesSuspended(any(), any(), any())
        }
    }
}
