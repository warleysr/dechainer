package io.github.warleysr.dechainer.data

import android.app.Application
import android.content.Context
import android.content.IntentFilter
import android.net.Uri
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
class CuratedBlockedAppsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        CuratedBlockedApps.clearMemoryCache()
        context.getSharedPreferences(CuratedBlockedApps.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `bundled list includes Telegram X package and Telegram and Reddit deep links`() {
        assertTrue(CuratedBlockedApps.isBlockedPackage(context, "org.thunderdog.challegram"))
        assertFalse(CuratedBlockedApps.isBlockedPackage(context, "com.android.chrome"))
        val links = CuratedBlockedApps.getDeepLinks(context)
        assertTrue(links.any { it.startsWith("tg://") })
        assertTrue(links.any { it.contains("t.me") })
        assertTrue(links.any { it.startsWith("reddit://") })
        assertTrue(links.any { it.contains("reddit.com") })
        assertTrue(links.any { it.contains("redd.it") })
    }

    @Test
    fun `parseConfig parses structured objects and strings and deduplicates`() {
        val json = """
            {
              "version": 1,
              "packages": [
                {"packageName": " org.thunderdog.challegram ", "name": "Telegram X"},
                "com.example.clone",
                {"packageName": "org.thunderdog.challegram"},
                {"packageName": "   "}
              ],
              "deepLinks": [
                {"link": " tg://resolve?domain=dechainer ", "name": "Telegram"},
                "https://t.me/dechainer",
                {"link": "https://t.me/dechainer"},
                {"link": "not-a-valid-uri"}
              ]
            }
        """.trimIndent()

        val parsed = CuratedBlockedApps.parseConfig(json)!!
        assertEquals(2, parsed.packages.size)
        assertEquals("org.thunderdog.challegram", parsed.packages[0].packageName)
        assertEquals("com.example.clone", parsed.packages[1].packageName)

        assertEquals(2, parsed.deepLinks.size)
        assertEquals("tg://resolve?domain=dechainer", parsed.deepLinks[0].link)
        assertEquals("https://t.me/dechainer", parsed.deepLinks[1].link)
    }

    @Test
    fun `parseConfig rejects malformed or unrelated payloads`() {
        assertNull(CuratedBlockedApps.parseConfig("<html>404</html>"))
        assertNull(CuratedBlockedApps.parseConfig("""{"version": 1}"""))
        assertNull(CuratedBlockedApps.parseConfig("""{"packages": "invalid"}"""))
        assertNull(CuratedBlockedApps.parseConfig("""{"deepLinks": "invalid"}"""))
    }

    @Test
    fun `syncIfNeeded updates packages and deep links and respects cooldown and etag`() {
        val seenEtags = mutableListOf<String?>()
        val remotePayload = """
            {
              "version": 1,
              "packages": ["org.thunderdog.challegram", "com.example.alt"],
              "deepLinks": ["tg://resolve?domain=dechainer", "https://t.me/dechainer"]
            }
        """.trimIndent()

        val first = CuratedBlockedApps.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L
        ) { etag ->
            seenEtags.add(etag)
            CuratedBlockedApps.FetchResponse.Ok(remotePayload, etag = "\"v2\"")
        }

        assertTrue(first is CuratedBlockedApps.SyncResult.Updated)
        assertTrue(CuratedBlockedApps.isBlockedPackage(context, "com.example.alt"))
        assertEquals(listOf<String?>(null), seenEtags)

        val skipped = CuratedBlockedApps.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L + 60_000L
        ) {
            error("Should not fetch within cooldown")
        }
        assertEquals(CuratedBlockedApps.SyncResult.Skipped, skipped)

        val notModified = CuratedBlockedApps.syncIfNeeded(
            context = context,
            nowMs = 1_000_000L + CuratedBlockedApps.DEFAULT_SYNC_INTERVAL_MS + 1L
        ) { etag ->
            seenEtags.add(etag)
            CuratedBlockedApps.FetchResponse.NotModified
        }
        assertEquals(CuratedBlockedApps.SyncResult.UpToDate, notModified)
        assertEquals(listOf(null, "\"v2\""), seenEtags)
    }

    @Test
    fun `matchesFilterForDeepLink matches custom schemes and explicit hosts but excludes generic browsers`() {
        val tgUri = Uri.parse("tg://resolve?domain=dechainer")
        val tgFilter = IntentFilter().apply { addDataScheme("tg") }
        assertTrue(CuratedBlockedApps.matchesFilterForDeepLink(tgFilter, tgUri))

        val tmeUri = Uri.parse("https://t.me/dechainer")
        val explicitTmeFilter = IntentFilter().apply {
            addDataScheme("https")
            addDataAuthority("t.me", null)
        }
        assertTrue(CuratedBlockedApps.matchesFilterForDeepLink(explicitTmeFilter, tmeUri))

        val subdomainFilter = IntentFilter().apply {
            addDataScheme("https")
            addDataAuthority("*.t.me", null)
        }
        assertTrue(CuratedBlockedApps.matchesFilterForDeepLink(subdomainFilter, tmeUri))

        // Generic browser filter (no authority or wildcard '*') must NOT match
        val genericBrowserFilter = IntentFilter().apply {
            addDataScheme("https")
        }
        assertFalse(CuratedBlockedApps.matchesFilterForDeepLink(genericBrowserFilter, tmeUri))

        val wildcardBrowserFilter = IntentFilter().apply {
            addDataScheme("https")
            addDataAuthority("*", null)
        }
        assertFalse(CuratedBlockedApps.matchesFilterForDeepLink(wildcardBrowserFilter, tmeUri))

        val otherDomainFilter = IntentFilter().apply {
            addDataScheme("https")
            addDataAuthority("example.com", null)
        }
        assertFalse(CuratedBlockedApps.matchesFilterForDeepLink(otherDomainFilter, tmeUri))
    }
}
