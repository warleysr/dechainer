package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.security.SecurityManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ApkUpdateInstallerTest {

    @Test
    fun `requestDowngrade sets INSTALL_REQUEST_DOWNGRADE and INSTALL_ALLOW_DOWNGRADE in installFlags`() {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        ApkUpdateInstaller.requestDowngrade(params)

        val flags = PackageInstaller.SessionParams::class.java.getField("installFlags").getInt(params)
        (flags and 0x00000080) shouldBe 0x00000080
        (flags and 0x00100000) shouldBe 0x00100000
    }

    @Test
    fun `restorePreDowngradeState logs suspension reason when restoring suspended package`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val shadowDpm = shadowOf(dpm)
        val admin = DeviceAdmin.component
        shadowDpm.setProfileOwner(admin)
        shadowDpm.setDeviceOwner(admin)

        val pkg = "com.example.updated"
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = pkg
                versionCode = 1
            }
        )

        // Simulate app was suspended with RATED_18_PLUS
        SuspensionLogRepository.log(context, pkg, SuspensionReason.RATED_18_PLUS)
        dpm.setPackagesSuspended(admin, arrayOf(pkg), true)

        ApkUpdateInstaller.savePreDowngradeState(context, pkg)

        // Clear logs to verify restore re-logs it
        SuspensionLogRepository.clearLogs(context)

        ApkUpdateInstaller.restorePreDowngradeState(context, pkg)

        val logs = SuspensionLogRepository.getLogs(context)
        logs.size shouldBe 1
        logs.first().packageName shouldBe pkg
        logs.first().reason shouldBe SuspensionReason.RATED_18_PLUS
    }

    private fun fakeDpm(restrictions: MutableSet<String>): DevicePolicyManager {
        val dpm = mockk<DevicePolicyManager>(relaxed = true)
        every { dpm.isAdminActive(any()) } returns true
        every { dpm.getUserRestrictions(any()) } answers {
            Bundle().apply { restrictions.forEach { putBoolean(it, true) } }
        }
        every { dpm.addUserRestriction(any(), any()) } answers {
            restrictions.add(secondArg())
        }
        every { dpm.clearUserRestriction(any(), any()) } answers {
            restrictions.remove(secondArg())
        }
        return dpm
    }

    @Test
    fun `isUnknownSourcesRestricted returns true when DISALLOW_INSTALL_APPS is active`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restrictions = mutableSetOf(UserManager.DISALLOW_INSTALL_APPS)
        val dpm = fakeDpm(restrictions)

        mockkObject(DeviceAdmin)
        try {
            every { DeviceAdmin.policyManager } returns dpm
            ApkUpdateInstaller.isUnknownSourcesRestricted(context) shouldBe true
        } finally {
            unmockkObject(DeviceAdmin)
        }
    }

    @Test
    fun `install lifts install restrictions before createSession and restores them on SecurityException`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val restrictions = mutableSetOf(
            UserManager.DISALLOW_INSTALL_APPS,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY
        )
        val dpm = fakeDpm(restrictions)

        val pkg = "com.example.updated"
        val installedInfo = PackageInfo().apply {
            packageName = pkg
            versionCode = 1
        }

        var disallowInstallAppsDuringCreateSession: Boolean? = null
        var disallowUnknownSourcesDuringCreateSession: Boolean? = null

        val mockInstaller = mockk<PackageInstaller>(relaxed = true)
        every { mockInstaller.mySessions } returns emptyList()
        every { mockInstaller.createSession(any()) } answers {
            disallowInstallAppsDuringCreateSession = UserManager.DISALLOW_INSTALL_APPS in restrictions
            disallowUnknownSourcesDuringCreateSession =
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY in restrictions
            throw SecurityException("User restriction prevents installing")
        }

        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockPm.packageInstaller } returns mockInstaller
        every { mockPm.getPackageInfo(pkg, 0) } returns installedInfo

        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getPackageManager(): PackageManager = mockPm
        }

        val tempApk = File.createTempFile("test-update", ".apk", baseContext.cacheDir).apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val update = ApkUpdateInstaller.Inspection.Update(
            file = tempApk,
            packageName = pkg,
            label = "Example",
            icon = null,
            installedVersion = "1.0",
            newVersion = "2.0",
            isDowngrade = false
        )

        mockkObject(DeviceAdmin)
        try {
            every { DeviceAdmin.policyManager } returns dpm

            val result = ApkUpdateInstaller.install(wrappedContext, update)

            result shouldBe false
            disallowInstallAppsDuringCreateSession shouldBe false
            disallowUnknownSourcesDuringCreateSession shouldBe false
            (UserManager.DISALLOW_INSTALL_APPS in restrictions) shouldBe true
            (UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY in restrictions) shouldBe true
            tempApk.exists() shouldBe false
        } finally {
            unmockkObject(DeviceAdmin)
        }
    }

    @Test
    fun `install refuses downgrade uninstall when archive signature does not match installed package`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val pkg = "com.example.target"
        val installedInfo = PackageInfo().apply {
            packageName = pkg
            versionCode = 20
        }

        val mockInstaller = mockk<PackageInstaller>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockPm.packageInstaller } returns mockInstaller
        every { mockPm.getPackageInfo(pkg, 0) } returns installedInfo
        every { mockPm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES) } returns installedInfo
        every { mockPm.getPackageArchiveInfo(any(), PackageManager.GET_SIGNING_CERTIFICATES) } returns null

        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getPackageManager(): PackageManager = mockPm
        }

        val tempApk = File.createTempFile("test-downgrade", ".apk", baseContext.cacheDir).apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val update = ApkUpdateInstaller.Inspection.Update(
            file = tempApk,
            packageName = pkg,
            label = "Target",
            icon = null,
            installedVersion = "2.0",
            newVersion = "1.0",
            isDowngrade = true
        )

        val result = ApkUpdateInstaller.install(wrappedContext, update)

        result shouldBe false
        tempApk.exists() shouldBe false
        io.mockk.verify(exactly = 0) { mockInstaller.createSession(any()) }
        io.mockk.verify(exactly = 0) { mockInstaller.uninstall(any<String>(), any()) }
    }

    @Test
    fun `install refuses downgrade uninstall without active recovery session when recovery code is set`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        SecurityManager.saveRecoveryCode(baseContext, "ABCDEFGHIJKLMNOP")
        SecurityManager.endSession()

        val pkg = "com.example.target"
        val installedInfo = PackageInfo().apply {
            packageName = pkg
            versionCode = 20
        }

        val mockInstaller = mockk<PackageInstaller>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockPm.packageInstaller } returns mockInstaller
        every { mockPm.getPackageInfo(pkg, 0) } returns installedInfo

        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getPackageManager(): PackageManager = mockPm
        }

        val tempApk = File.createTempFile("test-downgrade-auth", ".apk", baseContext.cacheDir).apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val update = ApkUpdateInstaller.Inspection.Update(
            file = tempApk,
            packageName = pkg,
            label = "Target",
            icon = null,
            installedVersion = "2.0",
            newVersion = "1.0",
            isDowngrade = true,
            requiresUninstall = true
        )

        val result = ApkUpdateInstaller.install(wrappedContext, update)

        result shouldBe false
        tempApk.exists() shouldBe false
        io.mockk.verify(exactly = 0) { mockInstaller.createSession(any()) }
        io.mockk.verify(exactly = 0) { mockInstaller.uninstall(any<String>(), any()) }
    }

    @Test
    fun `copyStreamBounded rejects streams exceeding maxBytes and accepts streams within limit`() {
        val payload = ByteArray(1024) { it.toByte() }
        val okOut = java.io.ByteArrayOutputStream()
        ApkUpdateInstaller.copyStreamBounded(
            input = java.io.ByteArrayInputStream(payload),
            output = okOut,
            maxBytes = 1024L
        ) shouldBe true
        okOut.size() shouldBe 1024

        val overflowOut = java.io.ByteArrayOutputStream()
        ApkUpdateInstaller.copyStreamBounded(
            input = java.io.ByteArrayInputStream(payload),
            output = overflowOut,
            maxBytes = 512L
        ) shouldBe false
    }

    @Test
    fun `handlePackageAddedDuringUpdateWindow uninstalls unrelated fresh installs while restrictions are lifted`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val prefs = baseContext.getSharedPreferences("security_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("apk_update_restore_restrictions", setOf(UserManager.DISALLOW_INSTALL_APPS))
            .putStringSet("apk_update_active_packages", setOf("com.example.updating"))
            .commit()

        val mockInstaller = mockk<PackageInstaller>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockPm.packageInstaller } returns mockInstaller
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getPackageManager(): PackageManager = mockPm
        }

        // Unrelated fresh install during the lifted window -> must be uninstalled
        ApkUpdateInstaller.handlePackageAddedDuringUpdateWindow(
            wrappedContext,
            "com.evil.sneaky",
            isReplacing = false
        ) shouldBe true
        io.mockk.verify(exactly = 1) { mockInstaller.uninstall("com.evil.sneaky", any()) }

        // Updating package itself or a replacing install -> must NOT be uninstalled
        ApkUpdateInstaller.handlePackageAddedDuringUpdateWindow(
            wrappedContext,
            "com.example.updating",
            isReplacing = false
        ) shouldBe false
        ApkUpdateInstaller.handlePackageAddedDuringUpdateWindow(
            wrappedContext,
            "com.example.other",
            isReplacing = true
        ) shouldBe false
        io.mockk.verify(exactly = 1) { mockInstaller.uninstall(any<String>(), any()) }
    }
}
