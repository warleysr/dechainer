package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeviceOwnerTextManagerTest {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var admin: ComponentName

    @Before
    fun setUp() {
        dpm = mockk(relaxed = true)
        admin = ComponentName("io.github.warleysr.dechainer", "io.github.warleysr.dechainer.DechainerDeviceAdminReceiver")
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("device_owner_texts_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `normalize trims non-blank text and converts blank or null to null`() {
        assertEquals("Acme", DeviceOwnerTextManager.normalize("  Acme  "))
        assertNull(DeviceOwnerTextManager.normalize(""))
        assertNull(DeviceOwnerTextManager.normalize("   \n\t  "))
        assertNull(DeviceOwnerTextManager.normalize(null))
    }

    @Test
    fun `readAll maps all DevicePolicyManager getters and handles nulls`() {
        every { dpm.getOrganizationName(admin) } returns "My Org"
        every { dpm.deviceOwnerLockScreenInfo } returns "Lock info"
        every { dpm.getShortSupportMessage(admin) } returns null
        every { dpm.getLongSupportMessage(admin) } returns "Long support"
        every { dpm.getStartUserSessionMessage(admin) } returns "Start msg"
        every { dpm.getEndUserSessionMessage(admin) } returns null

        val texts = DeviceOwnerTextManager.readAll(dpm, admin)

        assertEquals("My Org", texts.organizationName)
        assertEquals("Lock info", texts.lockScreenInfo)
        assertEquals("", texts.shortSupportMessage)
        assertEquals("Long support", texts.longSupportMessage)
        assertEquals("Start msg", texts.startUserSessionMessage)
        assertEquals("", texts.endUserSessionMessage)
        assertTrue(texts.hasAnyCustomText)
    }

    @Test
    fun `readAll returns empty strings and hasAnyCustomText false when all null`() {
        every { dpm.getOrganizationName(admin) } returns null
        every { dpm.deviceOwnerLockScreenInfo } returns null
        every { dpm.getShortSupportMessage(admin) } returns null
        every { dpm.getLongSupportMessage(admin) } returns null
        every { dpm.getStartUserSessionMessage(admin) } returns null
        every { dpm.getEndUserSessionMessage(admin) } returns null

        val texts = DeviceOwnerTextManager.readAll(dpm, admin)

        assertFalse(texts.hasAnyCustomText)
        DeviceOwnerTextManager.Field.entries.forEach { field ->
            assertEquals("", texts.valueFor(field))
        }
    }

    @Test
    fun `updateField calls corresponding setter with trimmed value`() {
        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.ORGANIZATION_NAME, "  Dechainer  ", dpm, admin))
        verify { dpm.setOrganizationName(admin, "Dechainer") }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.LOCK_SCREEN_INFO, "Lost phone", dpm, admin))
        verify { dpm.setDeviceOwnerLockScreenInfo(admin, "Lost phone") }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.SHORT_SUPPORT_MESSAGE, "Short", dpm, admin))
        verify { dpm.setShortSupportMessage(admin, "Short") }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.LONG_SUPPORT_MESSAGE, "Long", dpm, admin))
        verify { dpm.setLongSupportMessage(admin, "Long") }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.START_USER_SESSION_MESSAGE, "Welcome", dpm, admin))
        verify { dpm.setStartUserSessionMessage(admin, "Welcome") }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.END_USER_SESSION_MESSAGE, "Goodbye", dpm, admin))
        verify { dpm.setEndUserSessionMessage(admin, "Goodbye") }
    }

    @Test
    fun `updateField passes null when blank to restore system default`() {
        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.ORGANIZATION_NAME, "   ", dpm, admin))
        verify { dpm.setOrganizationName(admin, null) }

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.LOCK_SCREEN_INFO, "", dpm, admin))
        verify { dpm.setDeviceOwnerLockScreenInfo(admin, null) }
    }

    @Test
    fun `resetAll clears every Device Owner text field to null`() {
        every { dpm.setOrganizationName(admin, null) } just runs
        every { dpm.setDeviceOwnerLockScreenInfo(admin, null) } just runs
        every { dpm.setShortSupportMessage(admin, null) } just runs
        every { dpm.setLongSupportMessage(admin, null) } just runs
        every { dpm.setStartUserSessionMessage(admin, null) } just runs
        every { dpm.setEndUserSessionMessage(admin, null) } just runs

        assertTrue(DeviceOwnerTextManager.resetAll(dpm, admin))

        verify { dpm.setOrganizationName(admin, null) }
        verify { dpm.setDeviceOwnerLockScreenInfo(admin, null) }
        verify { dpm.setShortSupportMessage(admin, null) }
        verify { dpm.setLongSupportMessage(admin, null) }
        verify { dpm.setStartUserSessionMessage(admin, null) }
        verify { dpm.setEndUserSessionMessage(admin, null) }
    }

    @Test
    fun `updateField catches SecurityException and returns false`() {
        every { dpm.setOrganizationName(admin, any()) } throws SecurityException("Not device owner")

        assertFalse(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.ORGANIZATION_NAME, "Org", dpm, admin))
    }

    @Test
    fun `organizationName falls back to persisted value when getOrganizationName throws or returns null`() {
        every { dpm.getOrganizationName(admin) } throws SecurityException("Profile owner only")

        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.ORGANIZATION_NAME, "My Org", dpm, admin))
        assertEquals("My Org", DeviceOwnerTextManager.readAll(dpm, admin).organizationName)

        // Resetting clears the persisted fallback
        assertTrue(DeviceOwnerTextManager.updateField(DeviceOwnerTextManager.Field.ORGANIZATION_NAME, null, dpm, admin))
        assertEquals("", DeviceOwnerTextManager.readAll(dpm, admin).organizationName)
    }
}
