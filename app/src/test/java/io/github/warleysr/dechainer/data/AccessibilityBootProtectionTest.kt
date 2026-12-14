package io.github.warleysr.dechainer.data

import android.Manifest
import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.UserManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerDeviceAdminReceiver
import io.github.warleysr.dechainer.activities.AccessibilityRequestActivity
import io.github.warleysr.dechainer.data.AccessibilityBootProtection.Outcome
import io.github.warleysr.dechainer.notifications.AccessibilityBootReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AccessibilityBootProtectionTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val dpm: DevicePolicyManager get() = context.getSystemService(DevicePolicyManager::class.java)
    private val admin: ComponentName get() = ComponentName(context, DechainerDeviceAdminReceiver::class.java)
    private val selfService: String get() = ComponentName(context, DechainerAccessibilityService::class.java).flattenToString()
    private val otherService = "com.example.reader/com.example.reader.ReaderService"
    private val controlledApp = "com.example.social"

    @Before
    fun setUp() {
        DechainerAccessibilityService.cancelServiceDisable()
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(AccessibilityBootProtection.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences("security_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)

        shadowOf(dpm).setDeviceOwner(admin)
        shadowOf(dpm).setActiveAdmin(admin)
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = controlledApp
            applicationInfo = ApplicationInfo().apply { packageName = controlledApp }
        })
    }

    @After
    fun tearDown() {
        DechainerAccessibilityService.cancelServiceDisable()
    }

    @Test
    fun `LOCKED_BOOT_COMPLETED suspends controlled packages when accessibility is expected enabled`() {
        AccessibilityBootProtection.recordExpectedEnabled(context, true)
        AccessibilityBootProtection.updateControlledPackages(context, setOf(controlledApp))

        AccessibilityBootReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))

        assertTrue(dpm.isPackageSuspended(admin, controlledApp))
    }

    @Test
    fun `LOCKED_BOOT_COMPLETED does nothing when accessibility was legitimately disabled`() {
        AccessibilityBootProtection.recordExpectedEnabled(context, false)
        AccessibilityBootProtection.updateControlledPackages(context, setOf(controlledApp))

        AccessibilityBootReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))

        assertFalse(dpm.isPackageSuspended(admin, controlledApp))
    }

    @Test
    fun `ACTION_SHUTDOWN suspends controlled packages when accessibility is expected enabled`() {
        AccessibilityBootProtection.recordExpectedEnabled(context, true)
        AccessibilityBootProtection.updateControlledPackages(context, setOf(controlledApp))

        AccessibilityBootReceiver().onReceive(context, Intent(Intent.ACTION_SHUTDOWN))

        assertTrue(dpm.isPackageSuspended(admin, controlledApp))
    }

    @Test
    fun `BOOT_COMPLETED auto-reenables accessibility when WRITE_SECURE_SETTINGS is granted`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, otherService)
        AccessibilityBootProtection.recordExpectedEnabled(context, true)
        AccessibilityBootProtection.updateControlledPackages(context, setOf(controlledApp))

        val outcome = AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(context)

        assertEquals(Outcome.REENABLED, outcome)
        assertTrue(DechainerAccessibilityService.isEnabledInSettings(context))
        val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        assertTrue(services.contains(otherService))
        assertTrue(services.contains(selfService))
        assertEquals(1, Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0))
    }

    @Test
    fun `BOOT_COMPLETED applies disable penalty when WRITE_SECURE_SETTINGS is missing`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        AccessibilityBootProtection.recordExpectedEnabled(context, true)
        AccessibilityBootProtection.updateControlledPackages(context, setOf(controlledApp))

        val outcome = AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(context)

        assertEquals(Outcome.PENALTY_APPLIED, outcome)
        assertTrue(dpm.isPackageSuspended(admin, controlledApp))
        assertTrue(context.getSystemService(UserManager::class.java).hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
        val launched = shadowOf(context as Application).nextStartedActivity
        assertEquals(AccessibilityRequestActivity::class.java.name, launched?.component?.className)
    }

    @Test
    fun `enforceIfUnexpectedlyDisabled does nothing when service is legitimately disabled`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        AccessibilityBootProtection.recordExpectedEnabled(context, false)

        val outcome = AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(context)

        assertEquals(Outcome.NO_ACTION, outcome)
        assertFalse(DechainerAccessibilityService.isEnabledInSettings(context))
    }

    @Test
    fun `enforceIfUnexpectedlyDisabled does nothing when service is already enabled`() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, selfService)
        AccessibilityBootProtection.recordExpectedEnabled(context, true)

        val outcome = AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(context)

        assertEquals(Outcome.NO_ACTION, outcome)
    }

    @Test
    fun `shouldEnforceProtection respects prepareServiceDisable`() {
        AccessibilityBootProtection.recordExpectedEnabled(context, true)
        DechainerAccessibilityService.prepareServiceDisable()

        assertFalse(AccessibilityBootProtection.shouldEnforceProtection(context))
    }

    @Test
    fun `BOOT_COMPLETED receiver triggers enforcement when service was disabled during boot`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        AccessibilityBootProtection.recordExpectedEnabled(context, true)

        AccessibilityBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertTrue(DechainerAccessibilityService.isEnabledInSettings(context))
    }
}
