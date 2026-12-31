package io.github.warleysr.dechainer.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.utils.LocaleUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SuspensionNotifierTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val notificationManager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() {
        notificationManager.cancelAll()
        LocaleUtils.setLocale(context, "en")
    }

    private fun installFakeApp(packageName: String, label: String) {
        val appInfo = ApplicationInfo().apply {
            this.packageName = packageName
            this.nonLocalizedLabel = label
        }
        val pkgInfo = PackageInfo().apply {
            this.packageName = packageName
            this.applicationInfo = appInfo
        }
        shadowOf(context.packageManager).installPackage(pkgInfo)
    }

    @Test
    fun `only silent suspension reasons have shouldNotifyUser enabled`() {
        val expectedNotified = setOf(
            SuspensionReason.UNSUPPORTED_BROWSER,
            SuspensionReason.TORRENT_APP,
            SuspensionReason.RATED_18_PLUS,
            SuspensionReason.CURATED_BLOCKLIST,
            SuspensionReason.MISSING_REQUIRED_PATCH
        )
        for (reason in SuspensionReason.entries) {
            if (reason in expectedNotified) {
                assertTrue("$reason should notify user", reason.shouldNotifyUser)
            } else {
                assertFalse("$reason should not notify user", reason.shouldNotifyUser)
            }
        }
    }

    @Test
    fun `extractPatchName strips verification status suffix cleanly`() {
        assertEquals(
            "BlockNSFWContent",
            SuspensionNotifier.extractPatchName("BlockNSFWContent (MISSING_EXTENSION)")
        )
        assertEquals(
            "BlockNSFWContent (reddit.com)",
            SuspensionNotifier.extractPatchName("BlockNSFWContent (reddit.com) (BYTECODE_MISMATCH)")
        )
        assertEquals(
            "HideNsfw",
            SuspensionNotifier.extractPatchName("HideNsfw (NO_EXTERNAL_CALL_SITE)")
        )
        assertEquals(
            "CustomRule",
            SuspensionNotifier.extractPatchName("CustomRule")
        )
        assertNull(SuspensionNotifier.extractPatchName(null))
        assertNull(SuspensionNotifier.extractPatchName("   "))
    }

    @Test
    fun `notify posts localized Portuguese messages matching expected feedback`() {
        LocaleUtils.setLocale(context, "pt")
        installFakeApp("org.mozilla.firefox", "Firefox")
        installFakeApp("com.reddit.morphe", "Reddit Morphe")
        installFakeApp("com.twitter.android", "X")

        SuspensionNotifier.notify(context, "org.mozilla.firefox", SuspensionReason.UNSUPPORTED_BROWSER)
        SuspensionNotifier.notify(
            context,
            "com.reddit.morphe",
            SuspensionReason.MISSING_REQUIRED_PATCH,
            details = "BlockNSFWContent (MISSING_EXTENSION)"
        )
        SuspensionNotifier.notify(context, "com.twitter.android", SuspensionReason.RATED_18_PLUS)

        val shadowNm = shadowOf(notificationManager)
        val channel = notificationManager.getNotificationChannel(SuspensionNotifier.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)

        val firefoxNotif = shadowNm.getNotification(
            SuspensionNotifier.NOTIFICATION_TAG,
            "org.mozilla.firefox".hashCode()
        )
        assertNotNull(firefoxNotif)
        assertEquals("App suspenso", firefoxNotif.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(
            "O app Firefox foi suspenso por não ser um navegador suportado",
            firefoxNotif.extras.getCharSequence(Notification.EXTRA_TEXT)
        )
        assertTrue((firefoxNotif.flags and Notification.FLAG_AUTO_CANCEL) != 0)

        val redditNotif = shadowNm.getNotification(
            SuspensionNotifier.NOTIFICATION_TAG,
            "com.reddit.morphe".hashCode()
        )
        assertNotNull(redditNotif)
        assertEquals(
            "O app Reddit Morphe foi suspenso por não possuir o patch BlockNSFWContent",
            redditNotif.extras.getCharSequence(Notification.EXTRA_TEXT)
        )

        val xNotif = shadowNm.getNotification(
            SuspensionNotifier.NOTIFICATION_TAG,
            "com.twitter.android".hashCode()
        )
        assertNotNull(xNotif)
        assertEquals(
            "O app X foi suspenso por possuir conteúdo explícito",
            xNotif.extras.getCharSequence(Notification.EXTRA_TEXT)
        )
    }

    @Test
    fun `notify posts messages for torrent, curated blocklist, and missing patch without details`() {
        installFakeApp("com.utorrent.client", "uTorrent")
        installFakeApp("com.blocked.app", "BlockedApp")
        installFakeApp("com.unpatched.app", "UnpatchedApp")

        SuspensionNotifier.notify(context, "com.utorrent.client", SuspensionReason.TORRENT_APP)
        SuspensionNotifier.notify(context, "com.blocked.app", SuspensionReason.CURATED_BLOCKLIST)
        SuspensionNotifier.notify(context, "com.unpatched.app", SuspensionReason.MISSING_REQUIRED_PATCH)

        val shadowNm = shadowOf(notificationManager)
        assertEquals(
            "The app uTorrent was suspended because it is a torrent / P2P app",
            shadowNm.getNotification(SuspensionNotifier.NOTIFICATION_TAG, "com.utorrent.client".hashCode())
                .extras.getCharSequence(Notification.EXTRA_TEXT)
        )
        assertEquals(
            "The app BlockedApp was suspended because it is on the blocklist",
            shadowNm.getNotification(SuspensionNotifier.NOTIFICATION_TAG, "com.blocked.app".hashCode())
                .extras.getCharSequence(Notification.EXTRA_TEXT)
        )
        assertEquals(
            "The app UnpatchedApp was suspended because it is missing a required Morphe patch",
            shadowNm.getNotification(SuspensionNotifier.NOTIFICATION_TAG, "com.unpatched.app".hashCode())
                .extras.getCharSequence(Notification.EXTRA_TEXT)
        )
    }

    @Test
    fun `notify does not post notifications for activity-backed or user-initiated suspensions`() {
        installFakeApp("com.example.app", "Example")
        val nonNotifiedReasons = listOf(
            SuspensionReason.VISUAL_BLOCKING,
            SuspensionReason.BLOCKED_WORDS,
            SuspensionReason.IMPULSE_LOCK,
            SuspensionReason.FOCUS_MODE,
            SuspensionReason.ACCESSIBILITY_DISABLED,
            SuspensionReason.MANUAL
        )
        for (reason in nonNotifiedReasons) {
            SuspensionNotifier.notify(context, "com.example.app", reason)
        }
        assertEquals(0, shadowOf(notificationManager).size())
    }
}
