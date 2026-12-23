package io.github.warleysr.dechainer.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NonCompliantBrowsersTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        NonCompliantBrowsers.clearMemoryCache()
        context.getSharedPreferences(NonCompliantBrowsers.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `bundled list includes net_quetta_browser by default`() {
        assertTrue(NonCompliantBrowsers.isNonCompliant(context, "net.quetta.browser"))
        assertFalse(NonCompliantBrowsers.isNonCompliant(context, "com.android.chrome"))
    }

    @Test
    fun `parseEntries parses structured objects and plain strings and deduplicates`() {
        val json = """
            {
              "version": 1,
              "packages": [
                {
                  "packageName": " net.quetta.browser ",
                  "name": "Quetta Browser",
                  "reason": "Ignores ExtensionInstallBlocklist",
                  "issue": "https://github.com/warleysr/dechainer/issues/137"
                },
                "com.example.rogue.browser",
                {
                  "packageName": "net.quetta.browser",
                  "name": "Duplicate"
                },
                {
                  "packageName": "   "
                }
              ]
            }
        """.trimIndent()

        val entries = NonCompliantBrowsers.parseEntries(json)!!
        assertEquals(2, entries.size)
        assertEquals("net.quetta.browser", entries[0].packageName)
        assertEquals("Quetta Browser", entries[0].name)
        assertEquals("Ignores ExtensionInstallBlocklist", entries[0].reason)
        assertEquals("com.example.rogue.browser", entries[1].packageName)
    }

    @Test
    fun `parseEntries rejects malformed or non-list payloads`() {
        assertNull(NonCompliantBrowsers.parseEntries("<html>404 Not Found</html>"))
        assertNull(NonCompliantBrowsers.parseEntries("""{"version": 1}"""))
        assertNull(NonCompliantBrowsers.parseEntries("""{"packages": "not-an-array"}"""))
    }

    @Test
    fun `syncIfNeeded updates packages and respects cooldown and etag`() {
        val seenEtags = mutableListOf<String?>()
        val remotePayload = """
            {
              "version": 1,
              "packages": [
                {"packageName": "net.quetta.browser"},
                {"packageName": "com.example.badbrowser"}
              ]
            }
        """.trimIndent()

        val first = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L
        ) { etag ->
            seenEtags.add(etag)
            NonCompliantBrowsers.FetchResponse.Ok(remotePayload, etag = "\"v2\"")
        }

        assertEquals(
            NonCompliantBrowsers.SyncResult.Updated(setOf("net.quetta.browser", "com.example.badbrowser")),
            first
        )
        assertEquals(listOf<String?>(null), seenEtags)
        assertTrue(NonCompliantBrowsers.isNonCompliant(context, "com.example.badbrowser"))

        // Within cooldown window -> skipped without calling fetcher
        val skipped = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L + 60_000L
        ) {
            error("Fetcher should not be called within sync interval")
        }
        assertEquals(NonCompliantBrowsers.SyncResult.Skipped, skipped)

        // After cooldown -> sends previous ETag and handles 304 Not Modified
        val notModified = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L + NonCompliantBrowsers.DEFAULT_SYNC_INTERVAL_MS + 1L
        ) { etag ->
            seenEtags.add(etag)
            NonCompliantBrowsers.FetchResponse.NotModified
        }
        assertEquals(NonCompliantBrowsers.SyncResult.UpToDate, notModified)
        assertEquals(listOf(null, "\"v2\""), seenEtags)
        assertTrue(NonCompliantBrowsers.isNonCompliant(context, "com.example.badbrowser"))
    }

    @Test
    fun `syncIfNeeded allows removing a previously listed package remotely`() {
        val emptyRemotePayload = """{"version": 2, "packages": []}"""

        val result = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            force = true,
            nowMs = 2_000_000L
        ) {
            NonCompliantBrowsers.FetchResponse.Ok(emptyRemotePayload, etag = "\"v3\"")
        }

        assertEquals(NonCompliantBrowsers.SyncResult.Updated(emptySet()), result)
        assertFalse(NonCompliantBrowsers.isNonCompliant(context, "net.quetta.browser"))

        // Reloading from SharedPreferences (simulating fresh process) preserves the synced state
        NonCompliantBrowsers.clearMemoryCache()
        assertFalse(NonCompliantBrowsers.isNonCompliant(context, "net.quetta.browser"))
    }

    @Test
    fun `syncIfNeeded keeps existing list on network error or corrupt payload`() {
        val failedNetwork = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            force = true,
            nowMs = 3_000_000L
        ) {
            NonCompliantBrowsers.FetchResponse.Error("HTTP 503")
        }
        assertTrue(failedNetwork is NonCompliantBrowsers.SyncResult.Failed)
        assertTrue(NonCompliantBrowsers.isNonCompliant(context, "net.quetta.browser"))

        val failedParse = NonCompliantBrowsers.syncIfNeeded(
            context = context,
            force = true,
            nowMs = 3_000_001L
        ) {
            NonCompliantBrowsers.FetchResponse.Ok("not json", etag = null)
        }
        assertTrue(failedParse is NonCompliantBrowsers.SyncResult.Failed)
        assertTrue(NonCompliantBrowsers.isNonCompliant(context, "net.quetta.browser"))
    }
}
