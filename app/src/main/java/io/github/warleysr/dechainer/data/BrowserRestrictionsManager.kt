package io.github.warleysr.dechainer.data

import android.content.RestrictionEntry
import android.content.RestrictionsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ResolveInfo
import android.os.Bundle
import org.json.JSONArray
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri

class BrowserRestrictionsManager(
    private val context: Context,
    private val nonCompliantPackageChecker: (String) -> Boolean = { packageName ->
        NonCompliantBrowsers.isNonCompliant(context, packageName)
    },
    private val manifestRestrictionsProvider: (String) -> List<RestrictionEntry>? = { packageName ->
        val rm = context.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager
        rm.getManifestRestrictions(packageName)
    }
) {

    companion object {
        const val PREFS_NAME = "browser_prefs"
        const val KEY_MANUAL_EXTENSION_BLOCKLIST_PACKAGES = "manual_extension_blocklist_packages"
        const val EXTENSION_INSTALL_BLOCKLIST_KEY = "ExtensionInstallBlocklist"
        const val INCOGNITO_MODE_AVAILABILITY_KEY = "IncognitoModeAvailability"
        const val INCOGNITO_MODE_DISABLED = 1
        const val DNS_OVER_HTTPS_MODE_KEY = "DnsOverHttpsMode"
        const val DNS_OVER_HTTPS_MODE_OFF = "off"

        fun isHiddenFromManagedConfigurations(key: String): Boolean {
            return key.equals("URLBlocklist", ignoreCase = true) ||
                key.equals(DNS_OVER_HTTPS_MODE_KEY, ignoreCase = true)
        }

        fun hasDefaultExtensionBlocklist(restrictions: Bundle): Boolean {
            val matchingKey = restrictions.keySet().firstOrNull {
                it.equals(EXTENSION_INSTALL_BLOCKLIST_KEY, ignoreCase = true)
            } ?: return false

            restrictions.getStringArray(matchingKey)?.let { arr ->
                return arr.size == 1 && arr[0] == "*"
            }

            val rawString = restrictions.getString(matchingKey) ?: return false
            return try {
                val arr = JSONArray(rawString)
                arr.length() == 1 && arr.optString(0) == "*"
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun isGenericWebFilter(filter: IntentFilter?): Boolean {
        if (filter == null) return false

        // Check if this intent filter is restricted to specific domains (like itau.com.br)
        // A genuine web browser does NOT restrict data authorities to specific domains.
        val hasSpecificAuthority = filter.countDataAuthorities() > 0 &&
                (0 until filter.countDataAuthorities()).none { i ->
                    val host = filter.getDataAuthority(i)?.host
                    host == null || host == "*" || host.isEmpty()
                }

        return !hasSpecificAuthority
    }

    fun getPossibleBrowsers(): List<ResolveInfo> {
        val pm = context.packageManager
        val resolvedPackages = mutableSetOf<String>()
        val results = mutableListOf<ResolveInfo>()

        // 1. Apps explicitly declared as browsers via CATEGORY_APP_BROWSER
        val browserCategoryIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_BROWSER)
        }
        pm.queryIntentActivities(browserCategoryIntent, PackageManager.MATCH_ALL).forEach { resolveInfo ->
            val packageName = resolveInfo.activityInfo?.packageName ?: return@forEach
            if (packageName != context.packageName && resolvedPackages.add(packageName)) {
                results.add(resolveInfo)
            }
        }

        // 2. Apps handling generic HTTP AND HTTPS with CATEGORY_BROWSABLE
        // In accordance with Android standards (AOSP RoleManager.ROLE_BROWSER), a genuine
        // browser must be able to handle BOTH http and https schemes without domain restrictions.
        // Apps with malformed filters handling only https (like health rationale screens) are excluded.
        val httpIntent = Intent(Intent.ACTION_VIEW, "http://www.google.com".toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val httpsIntent = Intent(Intent.ACTION_VIEW, "https://www.google.com".toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

        val httpPackages = mutableMapOf<String, ResolveInfo>()
        pm.queryIntentActivities(
            httpIntent,
            PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER
        ).forEach { resolveInfo ->
            val packageName = resolveInfo.activityInfo?.packageName ?: return@forEach
            if (packageName != context.packageName && isGenericWebFilter(resolveInfo.filter)) {
                httpPackages[packageName] = resolveInfo
            }
        }

        val httpsPackages = mutableMapOf<String, ResolveInfo>()
        pm.queryIntentActivities(
            httpsIntent,
            PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER
        ).forEach { resolveInfo ->
            val packageName = resolveInfo.activityInfo?.packageName ?: return@forEach
            if (packageName != context.packageName && isGenericWebFilter(resolveInfo.filter)) {
                httpsPackages[packageName] = resolveInfo
            }
        }

        // Only packages that support both http AND https generically qualify as web browsers
        httpPackages.keys.intersect(httpsPackages.keys).forEach { packageName ->
            if (resolvedPackages.add(packageName)) {
                results.add(httpsPackages[packageName] ?: httpPackages[packageName]!!)
            }
        }

        return results
    }

    fun isBrowser(packageName: String): Boolean {
        return getPossibleBrowsers().any { it.activityInfo?.packageName == packageName }
    }

    fun getPossibleTorrentApps(): Set<String> {
        val pm = context.packageManager

        // 1. Magnet links: magnet scheme is uniquely used by torrent clients
        val magnetIntent = Intent(Intent.ACTION_VIEW, "magnet:?xt=urn:btih:1234567890ABCDEF".toUri())
        val magnetHandlers = pm.queryIntentActivities(
            magnetIntent,
            PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER
        ).mapNotNull { it.activityInfo?.packageName }

        // 2. Torrent files: must specifically handle "application/x-bittorrent" or ".torrent" extension
        // Excludes generic file handlers that merely declare wildcards (*/* or application/*)
        val torrentIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://dummy/file.torrent"), "application/x-bittorrent")
        }
        val torrentHandlers = pm.queryIntentActivities(
            torrentIntent,
            PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER
        ).filter { resolveInfo ->
            val filter = resolveInfo.filter ?: return@filter false

            // Explicit MIME type application/x-bittorrent (not */* or application/*)
            val hasExplicitMime = filter.typesIterator()?.asSequence()?.any { type ->
                type.equals("application/x-bittorrent", ignoreCase = true)
            } == true

            // Explicit .torrent file extension in data path
            val hasTorrentPath = (0 until filter.countDataPaths()).any { i ->
                val path = filter.getDataPath(i)
                path.path.endsWith(".torrent", ignoreCase = true)
            }

            val hasMagnetScheme = filter.hasDataScheme("magnet")

            hasExplicitMime || hasTorrentPath || hasMagnetScheme
        }.mapNotNull { it.activityInfo?.packageName }

        return (magnetHandlers + torrentHandlers).toSet()
    }

    fun isTorrentApp(packageName: String): Boolean {
        return getPossibleTorrentApps().any { it == packageName }
    }

    fun supportsRestrictions(packageName: String): Boolean {
        if (nonCompliantPackageChecker(packageName)) return false
        return try {
            val restrictions = manifestRestrictionsProvider(packageName) ?: return false
            restrictions.any { it.key == "URLBlocklist" }
                    && restrictions.any { it.key == "ForceGoogleSafeSearch" }
                    && restrictions.any { it.key == EXTENSION_INSTALL_BLOCKLIST_KEY }
        } catch (_: Exception) {
            false
        }
    }

    fun getIncognitoRestrictionEntry(packageName: String): RestrictionEntry? {
        return try {
            manifestRestrictionsProvider(packageName)?.firstOrNull {
                it.key == INCOGNITO_MODE_AVAILABILITY_KEY
            }
        } catch (_: Exception) {
            null
        }
    }

    fun supportsIncognitoRestriction(packageName: String): Boolean {
        return getIncognitoRestrictionEntry(packageName) != null
    }

    private fun putIncognitoDisabled(bundle: Bundle, entry: RestrictionEntry?) {
        when (entry?.type) {
            RestrictionEntry.TYPE_CHOICE, RestrictionEntry.TYPE_STRING -> {
                bundle.putString(INCOGNITO_MODE_AVAILABILITY_KEY, INCOGNITO_MODE_DISABLED.toString())
            }
            else -> {
                bundle.putInt(INCOGNITO_MODE_AVAILABILITY_KEY, INCOGNITO_MODE_DISABLED)
            }
        }
    }

    /**
     * Disables Incognito mode (`IncognitoModeAvailability = 1`) via managed app restrictions
     * on every supported browser (or the subset in [packageNames]).
     * Returns the package names to which the policy was applied.
     */
    fun applyIncognitoRestriction(packageNames: Collection<String>? = null): List<String> {
        val targets = packageNames ?: getPossibleBrowsers().map { it.activityInfo.packageName }
        val applied = mutableListOf<String>()

        targets.forEach { packageName ->
            val entry = getIncognitoRestrictionEntry(packageName) ?: return@forEach
            val bundle = Bundle().apply {
                putIncognitoDisabled(this, entry)
            }
            try {
                AppRepository.setApplicationRestrictions(packageName, bundle, merge = true)
                applied.add(packageName)
            } catch (_: SecurityException) {
                // App is not currently Device Owner; skip silently.
            }
        }

        return applied
    }

    /**
     * Forcefully disables DNS-over-HTTPS (`DnsOverHttpsMode = "off"`) via managed app restrictions
     * on every supported browser (or the subset in [packageNames]) so browsers cannot bypass
     * Android's Private DNS.
     * Returns the package names to which the policy was applied.
     */
    fun applyDnsOverHttpsRestriction(packageNames: Collection<String>? = null): List<String> {
        val targets = packageNames ?: getPossibleBrowsers().map { it.activityInfo.packageName }
        val applied = mutableListOf<String>()

        targets.forEach { packageName ->
            if (!supportsRestrictions(packageName)) return@forEach
            val bundle = Bundle().apply {
                putString(DNS_OVER_HTTPS_MODE_KEY, DNS_OVER_HTTPS_MODE_OFF)
            }
            try {
                AppRepository.setApplicationRestrictions(packageName, bundle, merge = true)
                applied.add(packageName)
            } catch (_: SecurityException) {
                // App is not currently Device Owner; skip silently.
            }
        }

        return applied
    }

    fun isExtensionBlocklistManuallyOverridden(packageName: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val overridden = prefs.getStringSet(KEY_MANUAL_EXTENSION_BLOCKLIST_PACKAGES, emptySet())
        return overridden?.contains(packageName) == true
    }

    fun setExtensionBlocklistManualOverride(packageName: String, overridden: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = prefs.getStringSet(KEY_MANUAL_EXTENSION_BLOCKLIST_PACKAGES, emptySet())
            ?.toMutableSet() ?: mutableSetOf()
        if (overridden) {
            updated.add(packageName)
        } else {
            updated.remove(packageName)
        }
        prefs.edit { putStringSet(KEY_MANUAL_EXTENSION_BLOCKLIST_PACKAGES, updated) }
    }

    fun recordExtensionBlocklistUserChoice(packageName: String, restrictions: Bundle) {
        setExtensionBlocklistManualOverride(packageName, !hasDefaultExtensionBlocklist(restrictions))
    }

    fun applyRestrictions(
        installed: Boolean = false,
        packageNames: Collection<String>? = null,
        applyExtensionBlocklist: Boolean = true
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString("blocked_lists_json", null)
        val disableIncognito = installed && VisualBlockingSettings.isEnabled(context)

        val baseRestrictions = Bundle().apply {
            if (json != null) {
                val allSites = mutableSetOf<String>()
                try {
                    val array = JSONArray(json)
                    for (i in 0 until array.length()) {
                        val sitesArray = array.getJSONObject(i).getJSONArray("sites")
                        for (j in 0 until sitesArray.length()) {
                            allSites.add(sitesArray.getString(j))
                        }
                    }
                } catch (e: Exception) { e.printStackTrace() }
                putStringArray("URLBlocklist", allSites.toTypedArray())
            }

            putString(DNS_OVER_HTTPS_MODE_KEY, DNS_OVER_HTTPS_MODE_OFF)

            if (installed)
                putBoolean("ForceGoogleSafeSearch", true)
        }

        val targets = packageNames ?: getPossibleBrowsers().map { it.activityInfo.packageName }
        targets.forEach { packageName ->
            val browserRestrictions = Bundle(baseRestrictions)
            if (applyExtensionBlocklist && !isExtensionBlocklistManuallyOverridden(packageName)) {
                browserRestrictions.putStringArray(EXTENSION_INSTALL_BLOCKLIST_KEY, arrayOf("*"))
            }
            if (disableIncognito) {
                val incognitoEntry = getIncognitoRestrictionEntry(packageName)
                if (incognitoEntry != null) {
                    putIncognitoDisabled(browserRestrictions, incognitoEntry)
                }
            }
            AppRepository.setApplicationRestrictions(packageName, browserRestrictions, merge = true)
        }
    }
}
