package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import io.github.warleysr.dechainer.utils.DexInspector
import io.github.warleysr.dechainer.utils.DexInspector.ApkVerificationResult
import io.github.warleysr.dechainer.utils.DexInspector.ApkVerificationStatus
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Enforces that any installed app handling specific domains (e.g., `reddit.com`) — regardless of
 * its package name — contains a genuine Morphe patch extension (e.g., `reddit-nsfw-blocker`)
 * whose canonical DEX bytecode matches the official `.mpp` bundle from GitHub and has active
 * external call sites.
 */
object PatchedApkEnforcer {

    internal const val PREFS_NAME = "patched_apk_enforcer_prefs"
    private const val KEY_ENABLED = "patched_apk_enforcer_enabled"
    private const val KEY_AUTO_SYNC = "patched_apk_enforcer_auto_sync"
    private const val KEY_RULES = "patched_apk_enforcer_rules"
    private const val KEY_LAST_SYNC = "patched_apk_enforcer_last_sync"

    private const val SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_ACCEPTED_VERSIONS = 10
    private const val CANARY_URL = "https://canary-nonexistent-dechainer.invalid/"

    private val rulesRevision = AtomicLong(1L)
    private val compliantCache = ConcurrentHashMap<String, Pair<Long, Long>>() // pkg -> (lastUpdateTime, rulesRevision)

    fun invalidatePackageCache(packageName: String) {
        compliantCache.remove(packageName)
    }

    fun invalidateAllCache() {
        rulesRevision.incrementAndGet()
        compliantCache.clear()
    }

    /**
     * Fast in-memory check used on foreground transitions so already-verified compliant or
     * non-matching apps are not re-scanned on every launch.
     */
    fun isCachedCompliant(context: Context, packageName: String): Boolean {
        val cached = compliantCache[packageName] ?: return false
        if (cached.second != rulesRevision.get()) return false
        val currentUpdateTime = getLastUpdateTime(context, packageName) ?: return false
        return cached.first == currentUpdateTime
    }

    fun markCachedCompliant(context: Context, packageName: String) {
        val updateTime = getLastUpdateTime(context, packageName) ?: return
        compliantCache[packageName] = updateTime to rulesRevision.get()
    }

    private fun getLastUpdateTime(context: Context, packageName: String): Long? {
        return runCatching {
            context.packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        }.getOrNull()
    }

    data class PatchVersionFingerprint(
        val version: String,
        val classFingerprints: Map<String, String>
    )

    data class PatchedApkRule(
        val id: String = UUID.randomUUID().toString(),
        val name: String,
        val targetDomains: List<String>,
        val fallbackDexStrings: List<String> = emptyList(),
        val sourceUrl: String,
        val extensionName: String,
        val requiredClassDescriptors: List<String> = emptyList(),
        val acceptedVersions: List<PatchVersionFingerprint>,
        val lastSyncedAtMs: Long = System.currentTimeMillis()
    ) {
        val latestVersion: String
            get() = acceptedVersions.firstOrNull()?.version ?: ""

        val effectiveRequiredClasses: List<String>
            get() = requiredClassDescriptors.ifEmpty {
                acceptedVersions.firstOrNull()?.classFingerprints?.keys?.toList().orEmpty()
            }
    }

    data class PackageEvaluation(
        val packageName: String,
        val rule: PatchedApkRule,
        val result: ApkVerificationResult
    ) {
        val isCompliant: Boolean
            get() = result.status == ApkVerificationStatus.COMPLIANT
    }

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_ENABLED, enabled) }
        invalidateAllCache()
    }

    fun isAutoSyncEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SYNC, true)
    }

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_AUTO_SYNC, enabled) }
    }

    fun getRules(context: Context): List<PatchedApkRule> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RULES, null)
            ?: return emptyList()
        return parseRules(raw)
    }

    @Synchronized
    fun addOrUpdateRule(context: Context, rule: PatchedApkRule) {
        val rules = getRules(context).toMutableList()
        val idx = rules.indexOfFirst { it.id == rule.id }
        if (idx >= 0) {
            rules[idx] = rule
        } else {
            rules.add(rule)
        }
        saveRules(context, rules)
        invalidateAllCache()
    }

    @Synchronized
    fun removeRule(context: Context, ruleId: String) {
        val rules = getRules(context).filterNot { it.id == ruleId }
        saveRules(context, rules)
        invalidateAllCache()
    }

    fun normalizeDomains(rawInput: String): List<String> {
        return rawInput.split(',', '\n', ';', ' ')
            .map { token ->
                token.trim()
                    .lowercase()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .substringBefore('/')
                    .trimEnd('.')
            }
            .filter { it.isNotEmpty() && '.' in it }
            .distinct()
    }

    fun normalizeDexStrings(rawInput: String): List<String> {
        return rawInput.split(',', '\n', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * Builds a [PatchedApkRule] from a [MorphePatchFetcher.FetchedBundle] and one or more
     * user-selected [MorphePatchFetcher.PatchClassCandidate]s (from the same `.mpe` or across
     * multiple `.mpe` extensions inside the bundle).
     */
    fun createRuleFromSelectedClasses(
        name: String,
        domains: List<String>,
        fallbackDexStrings: List<String>,
        bundle: MorphePatchFetcher.FetchedBundle,
        selectedClasses: List<MorphePatchFetcher.PatchClassCandidate>,
        nowMs: Long = System.currentTimeMillis()
    ): PatchedApkRule {
        val extSummary = selectedClasses.map { it.extensionName }.distinct().joinToString(", ")
        val effectiveName = name.trim().ifEmpty {
            val patchLabel = if (selectedClasses.size == 1) {
                selectedClasses.first().displayName
            } else {
                "$extSummary (${selectedClasses.size})"
            }
            "$patchLabel (${domains.firstOrNull().orEmpty()})"
        }
        val fpMap = LinkedHashMap<String, String>()
        selectedClasses.forEach { fpMap[it.classDescriptor] = it.fingerprint }
        return PatchedApkRule(
            name = effectiveName,
            targetDomains = domains,
            fallbackDexStrings = fallbackDexStrings,
            sourceUrl = bundle.normalizedSourceUrl,
            extensionName = extSummary,
            requiredClassDescriptors = selectedClasses.map { it.classDescriptor },
            acceptedVersions = listOf(
                PatchVersionFingerprint(
                    version = bundle.bundleVersion,
                    classFingerprints = fpMap
                )
            ),
            lastSyncedAtMs = nowMs
        )
    }

    /**
     * Builds a [PatchedApkRule] from a [MorphePatchFetcher.FetchedBundle] and a chosen extension.
     */
    fun createRuleFromFetched(
        name: String,
        domains: List<String>,
        fallbackDexStrings: List<String>,
        bundle: MorphePatchFetcher.FetchedBundle,
        extension: MorphePatchFetcher.ExtractedExtension,
        nowMs: Long = System.currentTimeMillis()
    ): PatchedApkRule {
        val effectiveName = name.trim().ifEmpty {
            "${extension.name} (${domains.firstOrNull().orEmpty()})"
        }
        return PatchedApkRule(
            name = effectiveName,
            targetDomains = domains,
            fallbackDexStrings = fallbackDexStrings,
            sourceUrl = bundle.normalizedSourceUrl,
            extensionName = extension.name,
            requiredClassDescriptors = extension.classFingerprints.keys.toList(),
            acceptedVersions = listOf(
                PatchVersionFingerprint(
                    version = bundle.bundleVersion,
                    classFingerprints = extension.classFingerprints
                )
            ),
            lastSyncedAtMs = nowMs
        )
    }

    /**
     * Refreshes all configured rules from their GitHub `.mpp` sources if more than 24h have
     * elapsed since the last sync. Newly released patch versions are prepended while preserving
     * previously accepted versions so already-installed patched APKs keep working.
     */
    fun syncRulesIfNeeded(context: Context, force: Boolean = false): Int {
        if (!force && !isAutoSyncEnabled(context)) return 0
        val rules = getRules(context)
        if (rules.isEmpty()) return 0

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastSync = prefs.getLong(KEY_LAST_SYNC, 0L)
        if (!force && now - lastSync < SYNC_INTERVAL_MS) return 0

        var updatedCount = 0
        for (rule in rules) {
            if (syncSingleRule(context, rule.id, now)) {
                updatedCount++
            }
        }
        prefs.edit { putLong(KEY_LAST_SYNC, now) }
        return updatedCount
    }

    fun syncSingleRule(
        context: Context,
        ruleId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val rule = getRules(context).firstOrNull { it.id == ruleId } ?: return false
        val fetched = MorphePatchFetcher.fetch(rule.sourceUrl)
        if (fetched !is MorphePatchFetcher.FetchResult.Success) {
            Timber.d("PatchedApkEnforcer: sync failed for ${rule.name}: $fetched")
            return false
        }
        val allFingerprints = LinkedHashMap<String, String>()
        fetched.bundle.extensions.forEach { ext ->
            allFingerprints.putAll(ext.classFingerprints)
        }
        val requiredClasses = rule.effectiveRequiredClasses
        val matchedFingerprints = LinkedHashMap<String, String>()
        for (cls in requiredClasses) {
            val fp = allFingerprints[cls] ?: return false
            matchedFingerprints[cls] = fp
        }
        if (matchedFingerprints.isEmpty()) return false

        val newEntry = PatchVersionFingerprint(
            version = fetched.bundle.bundleVersion,
            classFingerprints = matchedFingerprints
        )
        val mergedVersions = buildList {
            add(newEntry)
            for (existing in rule.acceptedVersions) {
                if (existing.version != newEntry.version &&
                    existing.classFingerprints != newEntry.classFingerprints
                ) {
                    add(existing)
                }
            }
        }.take(MAX_ACCEPTED_VERSIONS)

        addOrUpdateRule(
            context,
            rule.copy(
                acceptedVersions = mergedVersions,
                lastSyncedAtMs = nowMs
            )
        )
        return true
    }

    /**
     * Returns the set of package names that claim to handle any arbitrary `https://` URL
     * (i.e. generic web browsers), using a nonexistent canary domain.
     */
    fun getGenericBrowserPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val canaryIntent = Intent(Intent.ACTION_VIEW, Uri.parse(CANARY_URL))
        return runCatching {
            pm.queryIntentActivities(canaryIntent, PackageManager.MATCH_ALL)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * Returns non-browser packages declaring an `<intent-filter>` that handles any of [domains].
     */
    fun findPackagesHandlingDomains(
        context: Context,
        domains: List<String>,
        genericBrowsers: Set<String> = getGenericBrowserPackages(context)
    ): Set<String> {
        if (domains.isEmpty()) return emptySet()
        val pm = context.packageManager
        val matched = HashSet<String>()
        for (domain in domains) {
            val hosts = buildList {
                add(domain)
                if (!domain.startsWith("www.")) add("www.$domain")
            }
            for (host in hosts) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://$host/"))
                runCatching {
                    pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                        .forEach { resolveInfo ->
                            val pkg = resolveInfo.activityInfo?.packageName ?: return@forEach
                            if (pkg != context.packageName && pkg !in genericBrowsers) {
                                matched.add(pkg)
                            }
                        }
                }
            }
        }
        return matched
    }

    /**
     * Checks whether [packageName] matches [rule] either via supported domain deep links or
     * (if configured) via fallback DEX string markers.
     */
    fun packageMatchesRule(
        context: Context,
        packageName: String,
        rule: PatchedApkRule,
        genericBrowsers: Set<String> = getGenericBrowserPackages(context)
    ): Boolean {
        if (packageName == context.packageName) return false
        if (packageName in genericBrowsers) return false

        val domainMatches = findPackagesHandlingDomains(context, rule.targetDomains, genericBrowsers)
        if (packageName in domainMatches) return true

        if (rule.fallbackDexStrings.isNotEmpty()) {
            val apkFiles = getApkFiles(context, packageName)
            if (apkFiles.isNotEmpty() &&
                DexInspector.apkContainsAnyDexString(apkFiles, rule.fallbackDexStrings)
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Evaluates a single installed [packageName] against all configured rules.
     * Returns all matching rules together with their verification results.
     */
    fun evaluatePackage(
        context: Context,
        packageName: String,
        rules: List<PatchedApkRule> = getRules(context),
        genericBrowsers: Set<String> = getGenericBrowserPackages(context)
    ): List<PackageEvaluation> {
        if (rules.isEmpty() || packageName == context.packageName) return emptyList()
        if (packageName in genericBrowsers) return emptyList()

        val apkFiles by lazy { getApkFiles(context, packageName) }
        val results = mutableListOf<PackageEvaluation>()

        for (rule in rules) {
            val domainMatches = findPackagesHandlingDomains(context, rule.targetDomains, genericBrowsers)
            val matchedByDomain = packageName in domainMatches
            val matchedByDex = !matchedByDomain &&
                rule.fallbackDexStrings.isNotEmpty() &&
                DexInspector.apkContainsAnyDexString(apkFiles, rule.fallbackDexStrings)

            if (!matchedByDomain && !matchedByDex) continue

            val verification = verifyApkAgainstRule(apkFiles, rule)
            results.add(PackageEvaluation(packageName, rule, verification))
        }
        return results
    }

    /**
     * Evaluates all matching installed user apps against every active rule.
     */
    fun evaluateAllInstalledApps(
        context: Context,
        rules: List<PatchedApkRule> = getRules(context)
    ): List<PackageEvaluation> {
        if (rules.isEmpty()) return emptyList()

        val genericBrowsers = getGenericBrowserPackages(context)
        val pm = context.packageManager
        val installedUserPackages = runCatching {
            pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
                .filter { app ->
                    app.packageName != context.packageName &&
                        app.packageName !in genericBrowsers &&
                        ((app.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                            (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
                }
                .map { it.packageName }
                .toSet()
        }.getOrDefault(emptySet())

        val results = mutableListOf<PackageEvaluation>()
        for (rule in rules) {
            val domainCandidates = findPackagesHandlingDomains(context, rule.targetDomains, genericBrowsers)
            val candidates = if (rule.fallbackDexStrings.isNotEmpty()) {
                domainCandidates + installedUserPackages
            } else {
                domainCandidates
            }

            for (pkg in candidates) {
                val apkFiles = getApkFiles(context, pkg)
                val isMatch = pkg in domainCandidates ||
                    (rule.fallbackDexStrings.isNotEmpty() &&
                        DexInspector.apkContainsAnyDexString(apkFiles, rule.fallbackDexStrings))
                if (!isMatch) continue

                val verification = verifyApkAgainstRule(apkFiles, rule)
                results.add(PackageEvaluation(pkg, rule, verification))
            }
        }
        return results
    }

    fun verifyApkAgainstRule(apkFiles: List<File>, rule: PatchedApkRule): ApkVerificationResult {
        val versions = rule.acceptedVersions.map { it.version to it.classFingerprints }
        return DexInspector.verifyApkMatchesAnyVersion(apkFiles, versions)
    }

    fun getApkFiles(context: Context, packageName: String): List<File> {
        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
        }.getOrNull() ?: return emptyList()

        val files = mutableListOf<File>()
        appInfo.publicSourceDir?.let { files.add(File(it)) }
        appInfo.splitPublicSourceDirs?.forEach { files.add(File(it)) }
        if (files.isEmpty()) {
            appInfo.sourceDir?.let { files.add(File(it)) }
            appInfo.splitSourceDirs?.forEach { files.add(File(it)) }
        }
        return files.distinctBy { it.absolutePath }
    }

    private fun saveRules(context: Context, rules: List<PatchedApkRule>) {
        val array = JSONArray()
        for (rule in rules) {
            val versionsArr = JSONArray()
            for (v in rule.acceptedVersions) {
                val fpObj = JSONObject()
                for ((cls, fp) in v.classFingerprints) {
                    fpObj.put(cls, fp)
                }
                versionsArr.put(
                    JSONObject().apply {
                        put("version", v.version)
                        put("classFingerprints", fpObj)
                    }
                )
            }
            array.put(
                JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("targetDomains", JSONArray(rule.targetDomains))
                    put("fallbackDexStrings", JSONArray(rule.fallbackDexStrings))
                    put("sourceUrl", rule.sourceUrl)
                    put("extensionName", rule.extensionName)
                    put("requiredClassDescriptors", JSONArray(rule.effectiveRequiredClasses))
                    put("acceptedVersions", versionsArr)
                    put("lastSyncedAtMs", rule.lastSyncedAtMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_RULES, array.toString()) }
    }

    internal fun parseRules(raw: String): List<PatchedApkRule> {
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<PatchedApkRule>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
                val name = obj.optString("name").trim()
                val sourceUrl = obj.optString("sourceUrl").trim()
                val extensionName = obj.optString("extensionName").trim()
                if (name.isEmpty() || sourceUrl.isEmpty() || extensionName.isEmpty()) continue

                val domains = jsonArrayToStringList(obj.optJSONArray("targetDomains"))
                val fallbackDex = jsonArrayToStringList(obj.optJSONArray("fallbackDexStrings"))
                if (domains.isEmpty() && fallbackDex.isEmpty()) continue

                val versionsArr = obj.optJSONArray("acceptedVersions") ?: continue
                val versions = mutableListOf<PatchVersionFingerprint>()
                for (j in 0 until versionsArr.length()) {
                    val vObj = versionsArr.optJSONObject(j) ?: continue
                    val ver = vObj.optString("version").trim()
                    val fpObj = vObj.optJSONObject("classFingerprints") ?: continue
                    val fpMap = LinkedHashMap<String, String>()
                    val keys = fpObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = fpObj.optString(k).trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) fpMap[k] = v
                    }
                    if (fpMap.isNotEmpty()) {
                        versions.add(PatchVersionFingerprint(ver.ifEmpty { "unknown" }, fpMap))
                    }
                }
                if (versions.isEmpty()) continue

                val requiredClasses = jsonArrayToStringList(obj.optJSONArray("requiredClassDescriptors"))
                result.add(
                    PatchedApkRule(
                        id = id,
                        name = name,
                        targetDomains = domains,
                        fallbackDexStrings = fallbackDex,
                        sourceUrl = sourceUrl,
                        extensionName = extensionName,
                        requiredClassDescriptors = requiredClasses.ifEmpty {
                            versions.first().classFingerprints.keys.toList()
                        },
                        acceptedVersions = versions,
                        lastSyncedAtMs = obj.optLong("lastSyncedAtMs", 0L)
                    )
                )
            }
            result
        } catch (e: Exception) {
            Timber.w(e, "PatchedApkEnforcer: failed to parse rules")
            emptyList()
        }
    }

    private fun jsonArrayToStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list
    }
}
