package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.core.content.edit
import io.github.warleysr.dechainer.BuildConfig
import org.json.JSONObject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * Maintains the list of browser/app packages known to declare managed restriction keys
 * in their manifest while ignoring or failing to enforce them at runtime.
 *
 * The canonical list lives in this repository at `app/src/main/assets/non_compliant_browsers.json`
 * so it is both bundled into the APK (working offline out of the box) and updatable remotely
 * from GitHub without requiring an APK update.
 */
object NonCompliantBrowsers {

    const val ASSET_FILE_NAME = "non_compliant_browsers.json"
    const val REMOTE_LIST_URL =
        "https://raw.githubusercontent.com/warleysr/dechainer/main/app/src/main/assets/$ASSET_FILE_NAME"

    internal const val PREFS_NAME = "non_compliant_browsers_prefs"
    private const val KEY_CACHED_PACKAGES = "cached_packages"
    private const val KEY_HAS_SYNCED = "has_synced"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val KEY_ETAG = "etag"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    internal const val DEFAULT_SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val FALLBACK_PACKAGES = setOf(
        "net.quetta.browser"
    )

    data class Entry(
        val packageName: String,
        val name: String? = null,
        val reason: String? = null,
        val issue: String? = null
    )

    sealed interface FetchResponse {
        data class Ok(val body: String, val etag: String?) : FetchResponse
        data object NotModified : FetchResponse
        data class Error(val message: String?) : FetchResponse
    }

    sealed interface SyncResult {
        data class Updated(val packages: Set<String>) : SyncResult
        data object UpToDate : SyncResult
        data object Skipped : SyncResult
        data class Failed(val message: String?) : SyncResult
    }

    @Volatile
    private var cachedPackages: Set<String>? = null

    @Volatile
    private var bundledPackages: Set<String>? = null

    fun isNonCompliant(context: Context, packageName: String): Boolean {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return false
        return normalized in getPackages(context)
    }

    fun getPackages(context: Context): Set<String> {
        cachedPackages?.let { return it }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val resolved = if (prefs.getBoolean(KEY_HAS_SYNCED, false)) {
            prefs.getStringSet(KEY_CACHED_PACKAGES, emptySet())
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
        } else {
            loadBundledPackages(context)
        }

        cachedPackages = resolved
        return resolved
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
                val parsed = parseEntries(response.body)
                    ?: return SyncResult.Failed("Invalid JSON payload")
                val newPackages = parsed.map { it.packageName }.toSet()
                val previousPackages = getPackages(context)
                prefs.edit {
                    putStringSet(KEY_CACHED_PACKAGES, newPackages)
                    putBoolean(KEY_HAS_SYNCED, true)
                    putLong(KEY_LAST_SYNC_AT, nowMs)
                    if (!response.etag.isNullOrBlank()) {
                        putString(KEY_ETAG, response.etag)
                    } else {
                        remove(KEY_ETAG)
                    }
                }
                cachedPackages = newPackages
                if (newPackages != previousPackages) {
                    SyncResult.Updated(newPackages)
                } else {
                    SyncResult.UpToDate
                }
            }
            is FetchResponse.Error -> {
                Timber.d("Failed to sync non-compliant browsers list: ${response.message}")
                SyncResult.Failed(response.message)
            }
        }
    }

    internal fun loadBundledPackages(context: Context): Set<String> {
        bundledPackages?.let { return it }
        val loaded = try {
            val raw = context.assets.open(ASSET_FILE_NAME).bufferedReader().use { it.readText() }
            parseEntries(raw)?.map { it.packageName }?.toSet() ?: FALLBACK_PACKAGES
        } catch (e: Exception) {
            Timber.w(e, "Failed to read bundled $ASSET_FILE_NAME, using fallback list")
            FALLBACK_PACKAGES
        }
        bundledPackages = loaded
        return loaded
    }

    /**
     * Parses a non-compliant browsers JSON document.
     * Returns `null` if the payload is malformed or missing the top-level `packages` array,
     * so corrupt responses (e.g. HTML error pages) never overwrite a valid cached list.
     */
    internal fun parseEntries(rawJson: String): List<Entry>? {
        return try {
            val root = JSONObject(rawJson)
            if (!root.has("packages")) return null
            val array = root.optJSONArray("packages") ?: return null
            val entries = mutableListOf<Entry>()
            val seen = mutableSetOf<String>()

            for (i in 0 until array.length()) {
                val item = array.opt(i) ?: continue
                val entry = when (item) {
                    is String -> {
                        val pkg = item.trim()
                        if (pkg.isNotEmpty()) Entry(packageName = pkg) else null
                    }
                    is JSONObject -> {
                        val pkg = item.optString("packageName").trim()
                        if (pkg.isNotEmpty()) {
                            Entry(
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
                if (entry != null && seen.add(entry.packageName)) {
                    entries.add(entry)
                }
            }
            entries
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
        cachedPackages = null
        bundledPackages = null
    }
}
