package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.warleysr.dechainer.BuildConfig
import org.json.JSONObject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * Maintains the curated list of app packages and supported deep links (URI schemes / web hosts)
 * whose handling apps should be suspended automatically.
 *
 * The canonical list lives in this repository at `app/src/main/assets/curated_blocked_apps.json`
 * so it is both bundled into the APK (working offline out of the box) and updatable remotely
 * from GitHub without requiring an APK update.
 */
object CuratedBlockedApps {

    const val ASSET_FILE_NAME = "curated_blocked_apps.json"
    const val REMOTE_LIST_URL =
        "https://raw.githubusercontent.com/warleysr/dechainer/main/app/src/main/assets/$ASSET_FILE_NAME"

    internal const val PREFS_NAME = "curated_blocked_apps_prefs"
    private const val KEY_CACHED_PACKAGES = "cached_packages"
    private const val KEY_CACHED_DEEP_LINKS = "cached_deep_links"
    private const val KEY_HAS_SYNCED = "has_synced"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val KEY_ETAG = "etag"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    internal const val DEFAULT_SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val FALLBACK_PACKAGES = setOf(
        "org.thunderdog.challegram"
    )
    private val FALLBACK_DEEP_LINKS = setOf(
        "tg://resolve?domain=dechainer",
        "https://t.me/dechainer",
        "https://telegram.me/dechainer"
    )

    data class PackageEntry(
        val packageName: String,
        val name: String? = null,
        val reason: String? = null,
        val issue: String? = null
    )

    data class DeepLinkEntry(
        val link: String,
        val name: String? = null,
        val reason: String? = null,
        val issue: String? = null
    )

    data class CuratedConfig(
        val packages: Set<String>,
        val deepLinks: Set<String>
    )

    data class ParsedConfig(
        val packages: List<PackageEntry>,
        val deepLinks: List<DeepLinkEntry>
    ) {
        fun toCuratedConfig(): CuratedConfig = CuratedConfig(
            packages = packages.map { it.packageName }.toSet(),
            deepLinks = deepLinks.map { it.link }.toSet()
        )
    }

    sealed interface FetchResponse {
        data class Ok(val body: String, val etag: String?) : FetchResponse
        data object NotModified : FetchResponse
        data class Error(val message: String?) : FetchResponse
    }

    sealed interface SyncResult {
        data class Updated(val config: CuratedConfig) : SyncResult
        data object UpToDate : SyncResult
        data object Skipped : SyncResult
        data class Failed(val message: String?) : SyncResult
    }

    @Volatile
    private var cachedConfig: CuratedConfig? = null

    @Volatile
    private var bundledConfig: CuratedConfig? = null

    fun getConfig(context: Context): CuratedConfig {
        cachedConfig?.let { return it }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val resolved = if (prefs.getBoolean(KEY_HAS_SYNCED, false)) {
            val packages = prefs.getStringSet(KEY_CACHED_PACKAGES, emptySet())
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
            val deepLinks = prefs.getStringSet(KEY_CACHED_DEEP_LINKS, emptySet())
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
            CuratedConfig(packages = packages, deepLinks = deepLinks)
        } else {
            loadBundledConfig(context)
        }

        cachedConfig = resolved
        return resolved
    }

    fun getPackages(context: Context): Set<String> = getConfig(context).packages

    fun getDeepLinks(context: Context): Set<String> = getConfig(context).deepLinks

    fun isBlockedPackage(context: Context, packageName: String): Boolean {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return false
        return normalized in getPackages(context)
    }

    /**
     * Returns all installed packages that declare an explicit intent filter handling at least one
     * curated deep link (custom URI scheme or specific HTTP/HTTPS host).
     *
     * Generic web browsers (which declare wildcard or empty-authority http/https filters) are
     * excluded by requiring an explicit host match for http/https deep links.
     */
    fun getMatchingDeepLinkPackages(context: Context): Set<String> {
        val deepLinks = getDeepLinks(context)
        if (deepLinks.isEmpty()) return emptySet()

        val pm = context.packageManager
        val matched = mutableSetOf<String>()
        val selfPkg = context.packageName

        for (rawLink in deepLinks) {
            val uri = normalizeLinkUri(rawLink) ?: continue
            val scheme = uri.scheme?.lowercase() ?: continue
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (scheme == "http" || scheme == "https") {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
            }
            val resolved = try {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER
                )
            } catch (_: Exception) {
                emptyList()
            }

            for (resolveInfo in resolved) {
                val pkg = resolveInfo.activityInfo?.packageName ?: continue
                if (pkg == selfPkg) continue
                if (matchesFilterForDeepLink(resolveInfo.filter, uri)) {
                    matched.add(pkg)
                }
            }
        }

        return matched
    }

    fun matchesBlockedDeepLink(context: Context, packageName: String): Boolean {
        val normalized = packageName.trim()
        if (normalized.isEmpty() || normalized == context.packageName) return false
        return normalized in getMatchingDeepLinkPackages(context)
    }

    fun isCuratedBlocked(context: Context, packageName: String): Boolean {
        return isBlockedPackage(context, packageName) || matchesBlockedDeepLink(context, packageName)
    }

    /**
     * Returns all currently blocked packages from both the curated package list and installed
     * apps matching any curated deep link.
     */
    fun getAllBlockedPackages(context: Context): Set<String> {
        return getPackages(context) + getMatchingDeepLinkPackages(context)
    }

    internal fun normalizeLinkUri(rawLink: String): Uri? {
        val trimmed = rawLink.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.endsWith("://")) "${trimmed}dechainer" else trimmed
        val uri = runCatching { normalized.toUri() }.getOrNull() ?: return null
        if (uri.scheme.isNullOrBlank()) return null
        return uri
    }

    internal fun matchesFilterForDeepLink(filter: IntentFilter?, targetUri: Uri): Boolean {
        if (filter == null) return false
        val scheme = targetUri.scheme?.lowercase() ?: return false
        if (!filter.hasDataScheme(scheme)) return false

        if (scheme == "http" || scheme == "https") {
            val targetHost = targetUri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            if (filter.countDataAuthorities() == 0) return false
            return (0 until filter.countDataAuthorities()).any { i ->
                val filterHost = filter.getDataAuthority(i)?.host?.lowercase()?.trim()
                matchesExplicitHost(filterHost, targetHost)
            }
        }

        // Custom scheme (e.g. tg://): having the scheme explicitly declared is sufficient.
        return true
    }

    internal fun matchesExplicitHost(filterHost: String?, targetHost: String): Boolean {
        if (filterHost.isNullOrEmpty() || filterHost == "*") return false
        if (filterHost == targetHost) return true
        if (filterHost.startsWith("*.")) {
            val suffix = filterHost.removePrefix("*.")
            if (suffix.isEmpty()) return false
            return targetHost == suffix || targetHost.endsWith(".$suffix")
        }
        return false
    }

    /**
     * Fetches the latest list from GitHub if at least [syncIntervalMs] has elapsed since the
     * last successful sync (or if [force] is true). Safe to call from a background thread.
     */
    fun syncIfNeeded(
        context: Context,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        syncIntervalMs: Long = DEFAULT_SYNC_INTERVAL_MS,
        fetcher: (etag: String?) -> FetchResponse = ::fetchRemoteList
    ): SyncResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSyncAt = prefs.getLong(KEY_LAST_SYNC_AT, 0L)
        if (!force && lastSyncAt > 0L && nowMs - lastSyncAt < syncIntervalMs) {
            return SyncResult.Skipped
        }

        val currentEtag = prefs.getString(KEY_ETAG, null)
        return when (val response = fetcher(currentEtag)) {
            is FetchResponse.NotModified -> {
                prefs.edit { putLong(KEY_LAST_SYNC_AT, nowMs) }
                SyncResult.UpToDate
            }
            is FetchResponse.Ok -> {
                val parsed = parseConfig(response.body)
                    ?: return SyncResult.Failed("Invalid JSON payload")
                val newConfig = parsed.toCuratedConfig()
                val previousConfig = getConfig(context)
                prefs.edit {
                    putStringSet(KEY_CACHED_PACKAGES, newConfig.packages)
                    putStringSet(KEY_CACHED_DEEP_LINKS, newConfig.deepLinks)
                    putBoolean(KEY_HAS_SYNCED, true)
                    putLong(KEY_LAST_SYNC_AT, nowMs)
                    if (!response.etag.isNullOrBlank()) {
                        putString(KEY_ETAG, response.etag)
                    } else {
                        remove(KEY_ETAG)
                    }
                }
                cachedConfig = newConfig
                if (newConfig != previousConfig) {
                    SyncResult.Updated(newConfig)
                } else {
                    SyncResult.UpToDate
                }
            }
            is FetchResponse.Error -> {
                Timber.d("Failed to sync curated blocked apps list: ${response.message}")
                SyncResult.Failed(response.message)
            }
        }
    }

    internal fun loadBundledConfig(context: Context): CuratedConfig {
        bundledConfig?.let { return it }
        val loaded = try {
            val raw = context.assets.open(ASSET_FILE_NAME).bufferedReader().use { it.readText() }
            parseConfig(raw)?.toCuratedConfig()
                ?: CuratedConfig(FALLBACK_PACKAGES, FALLBACK_DEEP_LINKS)
        } catch (e: Exception) {
            Timber.w(e, "Failed to read bundled $ASSET_FILE_NAME, using fallback list")
            CuratedConfig(FALLBACK_PACKAGES, FALLBACK_DEEP_LINKS)
        }
        bundledConfig = loaded
        return loaded
    }

    /**
     * Parses a curated blocked apps JSON document containing `packages` and/or `deepLinks`.
     * Returns `null` if the payload is malformed or contains neither array, so corrupt responses
     * never overwrite a valid cached list.
     */
    internal fun parseConfig(rawJson: String): ParsedConfig? {
        return try {
            val root = JSONObject(rawJson)
            val hasPackages = root.has("packages")
            val hasDeepLinks = root.has("deepLinks")
            if (!hasPackages && !hasDeepLinks) return null

            val packagesArray = if (hasPackages) root.optJSONArray("packages") ?: return null else null
            val deepLinksArray = if (hasDeepLinks) root.optJSONArray("deepLinks") ?: return null else null

            val packageEntries = mutableListOf<PackageEntry>()
            val seenPackages = mutableSetOf<String>()
            if (packagesArray != null) {
                for (i in 0 until packagesArray.length()) {
                    val item = packagesArray.opt(i) ?: continue
                    val entry = when (item) {
                        is String -> {
                            val pkg = item.trim()
                            if (pkg.isNotEmpty()) PackageEntry(packageName = pkg) else null
                        }
                        is JSONObject -> {
                            val pkg = item.optString("packageName").trim()
                            if (pkg.isNotEmpty()) {
                                PackageEntry(
                                    packageName = pkg,
                                    name = item.optString("name").trim().ifEmpty { null },
                                    reason = item.optString("reason").trim().ifEmpty { null },
                                    issue = item.optString("issue").trim().ifEmpty { null }
                                )
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
                    if (entry != null && seenPackages.add(entry.packageName)) {
                        packageEntries.add(entry)
                    }
                }
            }

            val deepLinkEntries = mutableListOf<DeepLinkEntry>()
            val seenLinks = mutableSetOf<String>()
            if (deepLinksArray != null) {
                for (i in 0 until deepLinksArray.length()) {
                    val item = deepLinksArray.opt(i) ?: continue
                    val entry = when (item) {
                        is String -> {
                            val link = item.trim()
                            if (link.isNotEmpty() && normalizeLinkUri(link) != null) {
                                DeepLinkEntry(link = link)
                            } else {
                                null
                            }
                        }
                        is JSONObject -> {
                            val link = item.optString("link").trim()
                            if (link.isNotEmpty() && normalizeLinkUri(link) != null) {
                                DeepLinkEntry(
                                    link = link,
                                    name = item.optString("name").trim().ifEmpty { null },
                                    reason = item.optString("reason").trim().ifEmpty { null },
                                    issue = item.optString("issue").trim().ifEmpty { null }
                                )
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
                    if (entry != null && seenLinks.add(entry.link)) {
                        deepLinkEntries.add(entry)
                    }
                }
            }

            ParsedConfig(packages = packageEntries, deepLinks = deepLinkEntries)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchRemoteList(etag: String?): FetchResponse {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(REMOTE_LIST_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Dechainer/${BuildConfig.VERSION_NAME}")
                if (!etag.isNullOrBlank()) {
                    setRequestProperty("If-None-Match", etag)
                }
            }

            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> FetchResponse.NotModified
                in 200..299 -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    FetchResponse.Ok(body, connection.getHeaderField("ETag"))
                }
                else -> FetchResponse.Error("HTTP $code")
            }
        } catch (e: Exception) {
            FetchResponse.Error(e.localizedMessage ?: e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    internal fun clearMemoryCache() {
        cachedConfig = null
        bundledConfig = null
    }
}
