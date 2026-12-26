package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.RestrictionEntry
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class BrowserRestrictionsManagerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var manager: BrowserRestrictionsManager

    @Before
    fun setUp() {
        manager = BrowserRestrictionsManager(context)
        context.getSharedPreferences("browser_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `browser with CATEGORY_APP_BROWSER is recognized as browser`() {
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.example.browser.explicit"

        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_BROWSER)
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.MainActivity"
            }
            this.filter = filter
        }

        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            resolveInfo
        )

        assertTrue(manager.isBrowser(pkg))
    }

    @Test
    fun `genuine browser handling both generic HTTP and HTTPS is recognized as browser`() {
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.example.browser.web"

        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.BrowserActivity"
            }
            filter = IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("http")
                addDataScheme("https")
            }
        }

        val httpIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val httpsIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

        shadowPm.addResolveInfoForIntent(httpIntent, resolveInfo)
        shadowPm.addResolveInfoForIntent(httpsIntent, resolveInfo)

        assertTrue(manager.isBrowser(pkg))
    }

    @Test
    fun `app handling only HTTPS without authority like Cronometer rationale is NOT recognized as browser`() {
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.cronometer.android.gold"

        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.PermissionsRationaleActivity"
            }
            filter = IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("https")
                // Notice: no authority/host specified, reproducing Cronometer's manifest bug
            }
        }

        val httpsIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        shadowPm.addResolveInfoForIntent(httpsIntent, resolveInfo)

        // It only handles https, NOT http
        assertFalse(manager.isBrowser(pkg))
    }

    @Test
    fun `app handling deep links with specific domains is NOT recognized as browser`() {
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.itau.app"

        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.DeepLinkActivity"
            }
            filter = IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("http")
                addDataScheme("https")
                addDataAuthority("itau.com.br", null)
            }
        }

        val httpIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val httpsIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        shadowPm.addResolveInfoForIntent(httpIntent, resolveInfo)
        shadowPm.addResolveInfoForIntent(httpsIntent, resolveInfo)

        assertFalse(manager.isBrowser(pkg))
    }

    @Test
    fun `applyRestrictions pushes ExtensionInstallBlocklist wildcard even without blocked site lists`() {
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.microsoft.emmx"
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.MainActivity"
            }
            filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_BROWSER)
            }
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            resolveInfo
        )

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        manager.applyRestrictions(installed = true)

        val applied = dpm.getApplicationRestrictions(DeviceAdmin.component, pkg)
        assertArrayEquals(
            arrayOf("*"),
            applied.getStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )
        assertEquals(
            BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_OFF,
            applied.getString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )
        assertTrue(applied.getBoolean("ForceGoogleSafeSearch", false))
    }

    private fun registerBrowser(pkg: String) {
        val shadowPm = shadowOf(context.packageManager)
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.MainActivity"
            }
            filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_BROWSER)
            }
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            resolveInfo
        )
    }

    @Test
    fun `applyIncognitoRestriction applies policy to Chromium browsers and skips unsupported ones`() {
        val chromePkg = "com.android.chrome"
        val edgePkg = "com.microsoft.emmx"
        val firefoxPkg = "org.mozilla.firefox"
        registerBrowser(chromePkg)
        registerBrowser(edgePkg)
        registerBrowser(firefoxPkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        val choiceEntry = RestrictionEntry(RestrictionEntry.TYPE_CHOICE, BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        val intEntry = RestrictionEntry(RestrictionEntry.TYPE_INTEGER, BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)

        val customManager = BrowserRestrictionsManager(context) { pkg ->
            when (pkg) {
                chromePkg -> listOf(choiceEntry)
                edgePkg -> listOf(intEntry)
                else -> null
            }
        }

        val applied = customManager.applyIncognitoRestriction()

        assertEquals(listOf(chromePkg, edgePkg), applied)
        assertEquals(
            "1",
            dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
                .getString(BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        )
        assertEquals(
            1,
            dpm.getApplicationRestrictions(DeviceAdmin.component, edgePkg)
                .getInt(BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        )
        assertFalse(
            dpm.getApplicationRestrictions(DeviceAdmin.component, firefoxPkg)
                .containsKey(BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        )
    }

    @Test
    fun `applyRestrictions on browser install disables incognito only when visual blocking is enabled`() {
        val chromePkg = "com.android.chrome"
        registerBrowser(chromePkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        val intEntry = RestrictionEntry(RestrictionEntry.TYPE_INTEGER, BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        val customManager = BrowserRestrictionsManager(context) { pkg ->
            if (pkg == chromePkg) listOf(intEntry) else null
        }

        // Visual blocking disabled: should not touch IncognitoModeAvailability
        customManager.applyRestrictions(installed = true)
        assertFalse(
            dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
                .containsKey(BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        )

        // Visual blocking enabled: newly installed browser gets IncognitoModeAvailability = 1
        context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(VisualBlockingSettings.KEY_ENABLED, true)
            .commit()

        customManager.applyRestrictions(installed = true)
        assertEquals(
            1,
            dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
                .getInt(BrowserRestrictionsManager.INCOGNITO_MODE_AVAILABILITY_KEY)
        )
    }

    @Test
    fun `supportsRestrictions returns false for non-compliant browsers even when manifest declares all keys`() {
        NonCompliantBrowsers.clearMemoryCache()
        context.getSharedPreferences(NonCompliantBrowsers.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val fullRestrictions = listOf(
            RestrictionEntry(RestrictionEntry.TYPE_STRING, "URLBlocklist"),
            RestrictionEntry(RestrictionEntry.TYPE_BOOLEAN, "ForceGoogleSafeSearch"),
            RestrictionEntry(RestrictionEntry.TYPE_STRING, BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )

        val customManager = BrowserRestrictionsManager(
            context = context,
            manifestRestrictionsProvider = { fullRestrictions }
        )

        assertTrue(customManager.supportsRestrictions("com.android.chrome"))
        assertFalse(customManager.supportsRestrictions("net.quetta.browser"))
    }

    @Test
    fun `applyDnsOverHttpsRestriction disables DoH on supported browsers and skips unsupported ones`() {
        val chromePkg = "com.android.chrome"
        val firefoxPkg = "org.mozilla.firefox"
        registerBrowser(chromePkg)
        registerBrowser(firefoxPkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        // Pre-populate Chrome with an existing policy and an enabled DoH mode to verify overwrite + merge
        dpm.setApplicationRestrictions(
            DeviceAdmin.component,
            chromePkg,
            android.os.Bundle().apply {
                putBoolean("ForceGoogleSafeSearch", true)
                putString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY, "secure")
            }
        )

        val fullRestrictions = listOf(
            RestrictionEntry(RestrictionEntry.TYPE_STRING, "URLBlocklist"),
            RestrictionEntry(RestrictionEntry.TYPE_BOOLEAN, "ForceGoogleSafeSearch"),
            RestrictionEntry(RestrictionEntry.TYPE_STRING, BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY),
            RestrictionEntry(RestrictionEntry.TYPE_STRING, BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )

        val customManager = BrowserRestrictionsManager(
            context = context,
            nonCompliantPackageChecker = { false },
            manifestRestrictionsProvider = { pkg ->
                if (pkg == chromePkg) fullRestrictions else null
            }
        )

        val applied = customManager.applyDnsOverHttpsRestriction()

        assertEquals(listOf(chromePkg), applied)
        val chromeRestrictions = dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
        assertEquals(
            BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_OFF,
            chromeRestrictions.getString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )
        assertTrue(chromeRestrictions.getBoolean("ForceGoogleSafeSearch", false))
        assertFalse(
            dpm.getApplicationRestrictions(DeviceAdmin.component, firefoxPkg)
                .containsKey(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )
    }

    @Test
    fun `isHiddenFromManagedConfigurations hides URLBlocklist and DnsOverHttpsMode`() {
        assertTrue(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("URLBlocklist"))
        assertTrue(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("urlblocklist"))
        assertTrue(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("DnsOverHttpsMode"))
        assertTrue(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("dnsoverhttpsmode"))
        assertFalse(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("ForceGoogleSafeSearch"))
        assertFalse(BrowserRestrictionsManager.isHiddenFromManagedConfigurations("IncognitoModeAvailability"))
    }

    @Test
    fun `applyRestrictions respects manual ExtensionInstallBlocklist disable for overridden browser only`() {
        val vivaldiPkg = "com.vivaldi.browser"
        val chromePkg = "com.android.chrome"
        registerBrowser(vivaldiPkg)
        registerBrowser(chromePkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        // User disabled ExtensionInstallBlocklist on Vivaldi
        manager.recordExtensionBlocklistUserChoice(vivaldiPkg, android.os.Bundle())
        assertTrue(manager.isExtensionBlocklistManuallyOverridden(vivaldiPkg))
        assertFalse(manager.isExtensionBlocklistManuallyOverridden(chromePkg))

        // Saving a blocked site list triggers applyRestrictions(installed = false)
        context.getSharedPreferences(BrowserRestrictionsManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("blocked_lists_json", """[{"id":"1","title":"Test","sites":["example.com"]}]""")
            .commit()

        manager.applyRestrictions(installed = false)

        val vivaldiRestrictions = dpm.getApplicationRestrictions(DeviceAdmin.component, vivaldiPkg)
        assertFalse(vivaldiRestrictions.containsKey(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY))
        assertArrayEquals(arrayOf("example.com"), vivaldiRestrictions.getStringArray("URLBlocklist"))
        assertEquals(
            BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_OFF,
            vivaldiRestrictions.getString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )

        val chromeRestrictions = dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
        assertArrayEquals(
            arrayOf("*"),
            chromeRestrictions.getStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )
        assertArrayEquals(arrayOf("example.com"), chromeRestrictions.getStringArray("URLBlocklist"))
    }

    @Test
    fun `applyRestrictions preserves custom ExtensionInstallBlocklist and clears override when reset to wildcard`() {
        val vivaldiPkg = "com.vivaldi.browser"
        registerBrowser(vivaldiPkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        val customBundle = android.os.Bundle().apply {
            putStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY, arrayOf("bad-ext-id"))
        }
        dpm.setApplicationRestrictions(DeviceAdmin.component, vivaldiPkg, customBundle)
        manager.recordExtensionBlocklistUserChoice(vivaldiPkg, customBundle)
        assertTrue(manager.isExtensionBlocklistManuallyOverridden(vivaldiPkg))

        manager.applyRestrictions(installed = true)
        assertArrayEquals(
            arrayOf("bad-ext-id"),
            dpm.getApplicationRestrictions(DeviceAdmin.component, vivaldiPkg)
                .getStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )

        // User restores default wildcard policy -> override is cleared
        val wildcardBundle = android.os.Bundle().apply {
            putStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY, arrayOf("*"))
        }
        manager.recordExtensionBlocklistUserChoice(vivaldiPkg, wildcardBundle)
        assertFalse(manager.isExtensionBlocklistManuallyOverridden(vivaldiPkg))
    }

    @Test
    fun `hasDefaultExtensionBlocklist detects both StringArray and JSON String wildcards`() {
        val arrayWildcard = android.os.Bundle().apply {
            putStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY, arrayOf("*"))
        }
        val jsonWildcard = android.os.Bundle().apply {
            putString(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY, """["*"]""")
        }
        val customList = android.os.Bundle().apply {
            putStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY, arrayOf("abc"))
        }
        val emptyBundle = android.os.Bundle()

        assertTrue(BrowserRestrictionsManager.hasDefaultExtensionBlocklist(arrayWildcard))
        assertTrue(BrowserRestrictionsManager.hasDefaultExtensionBlocklist(jsonWildcard))
        assertFalse(BrowserRestrictionsManager.hasDefaultExtensionBlocklist(customList))
        assertFalse(BrowserRestrictionsManager.hasDefaultExtensionBlocklist(emptyBundle))
    }

    @Test
    fun `applyRestrictions on browser update does not re-enforce ExtensionInstallBlocklist or touch other browsers`() {
        val vivaldiPkg = "com.vivaldi.browser"
        val barePkg = "com.bare.browser"
        registerBrowser(vivaldiPkg)
        registerBrowser(barePkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        // Pre-existing state before Dechainer update: Vivaldi has ExtensionInstallBlocklist disabled
        // and no manual override pref recorded yet.
        dpm.setApplicationRestrictions(
            DeviceAdmin.component,
            vivaldiPkg,
            android.os.Bundle().apply {
                putString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY, BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_OFF)
            }
        )

        // Simulate Vivaldi update (isUpdate = true -> installed = false, applyExtensionBlocklist = false)
        manager.applyRestrictions(
            installed = false,
            packageNames = listOf(vivaldiPkg),
            applyExtensionBlocklist = false
        )

        val vivaldiAfterUpdate = dpm.getApplicationRestrictions(DeviceAdmin.component, vivaldiPkg)
        assertFalse(vivaldiAfterUpdate.containsKey(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY))
        assertFalse(vivaldiAfterUpdate.containsKey("ForceGoogleSafeSearch"))
        assertEquals(
            BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_OFF,
            vivaldiAfterUpdate.getString(BrowserRestrictionsManager.DNS_OVER_HTTPS_MODE_KEY)
        )
        // Bare browser was not the target of the update, so it remains untouched
        assertFalse(
            dpm.getApplicationRestrictions(DeviceAdmin.component, barePkg)
                .containsKey(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )
    }

    @Test
    fun `applyRestrictions scoped to newly installed browser does not overwrite existing browser policies`() {
        val vivaldiPkg = "com.vivaldi.browser"
        val chromePkg = "com.android.chrome"
        registerBrowser(vivaldiPkg)
        registerBrowser(chromePkg)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(DeviceAdmin.component)

        // Vivaldi has ForceGoogleSafeSearch and ExtensionInstallBlocklist disabled
        dpm.setApplicationRestrictions(DeviceAdmin.component, vivaldiPkg, android.os.Bundle())

        // Chrome is freshly installed
        manager.applyRestrictions(
            installed = true,
            packageNames = listOf(chromePkg),
            applyExtensionBlocklist = true
        )

        val chromeRestrictions = dpm.getApplicationRestrictions(DeviceAdmin.component, chromePkg)
        assertArrayEquals(
            arrayOf("*"),
            chromeRestrictions.getStringArray(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY)
        )
        assertTrue(chromeRestrictions.getBoolean("ForceGoogleSafeSearch", false))

        val vivaldiRestrictions = dpm.getApplicationRestrictions(DeviceAdmin.component, vivaldiPkg)
        assertFalse(vivaldiRestrictions.containsKey(BrowserRestrictionsManager.EXTENSION_INSTALL_BLOCKLIST_KEY))
        assertFalse(vivaldiRestrictions.containsKey("ForceGoogleSafeSearch"))
    }
}
