package io.github.warleysr.dechainer.tiles

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.DechainerDeviceAdminReceiver
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.FocusMode
import io.github.warleysr.dechainer.security.SecurityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDevicePolicyManager
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class QuickSettingsTilesTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var shadowDpm: ShadowDevicePolicyManager

    @Before
    fun setUp() {
        context.getSharedPreferences("recovery_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(FocusMode.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowDpm = shadowOf(dpm)
    }

    private fun grantSetupAndDeviceOwner() {
        SecurityManager.saveRecoveryCode(context, "ABCDEFGHIJKLMNOP")
        shadowDpm.setDeviceOwner(ComponentName(context, DechainerDeviceAdminReceiver::class.java))
    }

    @Test
    fun `impulse lock tile is unavailable until recovery and device owner are ready`() {
        val service = Robolectric.buildService(ImpulseLockTileService::class.java).create().get()
        service.onStartListening()

        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)
    }

    @Test
    fun `impulse lock tile requires two taps to activate and cannot be cancelled early`() {
        grantSetupAndDeviceOwner()
        val service = Robolectric.buildService(ImpulseLockTileService::class.java).create().get()

        service.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)

        // First tap only arms confirmation so an accidental tap doesn't trigger the lock.
        service.onClick()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(SecurityManager.getImpulseBlockRemainingTime(context) <= 0L)
        assertEquals(context.getString(R.string.tile_impulse_tap_again), service.qsTile.subtitle)

        // Second tap within the confirmation window activates the impulse block.
        service.onClick()
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        assertTrue(SecurityManager.getImpulseBlockRemainingTime(context) > 0L)

        // Subsequent tap must not cancel the active impulse block.
        service.onClick()
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        assertTrue(SecurityManager.getImpulseBlockRemainingTime(context) > 0L)
    }

    @Test
    fun `impulse lock tile disarms confirmation after timeout or closing panel`() {
        grantSetupAndDeviceOwner()
        val service = Robolectric.buildService(ImpulseLockTileService::class.java).create().get()

        service.onStartListening()
        service.onClick()
        assertEquals(context.getString(R.string.tile_impulse_tap_again), service.qsTile.subtitle)

        // Letting the confirmation window expire disarms it.
        shadowOf(Looper.getMainLooper()).idleFor(ImpulseLockTileService.CONFIRM_WINDOW_MS + 100L, TimeUnit.MILLISECONDS)
        service.onClick()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(SecurityManager.getImpulseBlockRemainingTime(context) <= 0L)

        // Closing the shade (onStopListening) also disarms it.
        service.onStopListening()
        service.onStartListening()
        service.onClick()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(SecurityManager.getImpulseBlockRemainingTime(context) <= 0L)
    }

    @Test
    fun `focus mode tile requires two taps to start pause and resume`() {
        grantSetupAndDeviceOwner()
        val service = Robolectric.buildService(FocusModeTileService::class.java).create().get()

        service.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)

        // First tap arms start without starting focus
        service.onClick()
        assertNull(FocusMode.getStatus(context))
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertEquals(context.getString(R.string.tile_focus_tap_again_start), service.qsTile.subtitle)

        // Second tap starts focus
        service.onClick()
        val started = FocusMode.getStatus(context)
        assertNotNull(started)
        assertEquals(FocusMode.Phase.FOCUS, started!!.phase)
        assertFalse(started.paused)
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)

        // First tap while running arms pause without pausing yet
        service.onClick()
        assertFalse(FocusMode.getStatus(context)!!.paused)
        assertEquals(context.getString(R.string.tile_tap_again_confirm), service.qsTile.subtitle)

        // Second tap pauses (apps stay suspended)
        service.onClick()
        val paused = FocusMode.getStatus(context)!!
        assertTrue(paused.paused)
        assertFalse(paused.releasedApps)
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)

        // Two taps resume focus
        service.onClick()
        assertTrue(FocusMode.getStatus(context)!!.paused)
        service.onClick()
        val resumed = FocusMode.getStatus(context)!!
        assertFalse(resumed.paused)
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
    }

    @Test
    fun `focus mode tile disarms confirmation after timeout or closing panel`() {
        grantSetupAndDeviceOwner()
        val service = Robolectric.buildService(FocusModeTileService::class.java).create().get()

        service.onStartListening()
        service.onClick()
        assertEquals(context.getString(R.string.tile_focus_tap_again_start), service.qsTile.subtitle)

        // Timeout disarms confirmation
        shadowOf(Looper.getMainLooper()).idleFor(FocusModeTileService.CONFIRM_WINDOW_MS + 100L, TimeUnit.MILLISECONDS)
        service.onClick()
        assertNull(FocusMode.getStatus(context))
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)

        // Closing the panel disarms confirmation
        service.onStopListening()
        service.onStartListening()
        service.onClick()
        assertNull(FocusMode.getStatus(context))
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
    }
}
