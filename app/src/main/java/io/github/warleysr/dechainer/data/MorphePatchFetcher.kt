package io.github.warleysr.dechainer.data

import io.github.warleysr.dechainer.utils.DexInspector
import io.github.warleysr.dechainer.utils.MppMetadataReader
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Fetches Morphe patch bundles (`.mpp`) from GitHub repositories or direct URLs and extracts
 * canonical DEX fingerprints from every `.mpe` extension bundled inside.
 */
object MorphePatchFetcher {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val MAX_MPP_BYTES = 50 * 1024 * 1024 // 50 MB safety cap (morphe-patches is ~25 MB)
    private const val USER_AGENT = "Dechainer-Android"

    data class PatchClassCandidate(
        val extensionName: String,
        val classDescriptor: String,
        val displayName: String,
        val fingerprint: String
    )

    data class BundlePatchItem(
        val id: String,
        val displayName: String,
        val description: String?,
        val compatibleApps: List<MppMetadataReader.CompatibleApp>,
        val extensionCandidates: List<PatchClassCandidate>
    ) {
        val verifiable: Boolean
            get() = extensionCandidates.isNotEmpty()
    }

    data class BundleAppGroup(
        val app: MppMetadataReader.CompatibleApp,
        val totalPatches: Int,
        val verifiablePatches: Int
    )

    data class ExtractedExtension(
        val name: String,
        val entryPath: String,
        val classFingerprints: Map<String, String>
    )

    data class FetchedBundle(
        val normalizedSourceUrl: String,
        val bundleVersion: String,
        val downloadUrl: String,
        val extensions: List<ExtractedExtension>,
        val declaredPatchClasses: List<String> = emptyList(),
        val patchMetadata: List<MppMetadataReader.PatchClassMetadata> = emptyList()
    ) {
        /**
         * Returns user-selectable patch classes across all `.mpe` extensions in this bundle,
         * excluding runtime/framework stubs (`kotlin.*`, `android.*`, etc.), generated Android
         * classes (`R`, `BuildConfig`), and inner/synthetic `$` classes.
         */
        fun listSelectablePatchClasses(): List<PatchClassCandidate> {
            val result = mutableListOf<PatchClassCandidate>()
            for (ext in extensions) {
                for ((desc, fp) in ext.classFingerprints) {
                    if (!isLikelyPatchExtensionClass(desc)) continue
                    val simple = desc.removePrefix("L").removeSuffix(";").substringAfterLast('/')
                    result.add(
                        PatchClassCandidate(
                            extensionName = ext.name,
                            classDescriptor = desc,
                            displayName = simple,
                            fingerprint = fp
                        )
                    )
                }
            }
            return result.sortedWith(compareBy({ it.extensionName }, { it.displayName }))
        }

        /**
         * Returns all patches in the bundle with their official Morphe `name`, `description`,
         * `compatibleApps`, and matched verifiable `.mpe` extension classes (if any).
         */
        fun listAllBundlePatches(): List<BundlePatchItem> {
            val candidateByDesc = listSelectablePatchClasses().associateBy { it.classDescriptor }
            val candidateBySimple = candidateByDesc.values.associateBy { it.displayName.lowercase() }

            if (patchMetadata.isNotEmpty()) {
                val items = mutableListOf<BundlePatchItem>()
                val usedDescs = HashSet<String>()

                for (meta in patchMetadata) {
                    val matched = meta.referencedExtensionDescriptors
                        .mapNotNull { candidateByDesc[it] }
                        .ifEmpty {
                            val simple = meta.fqcn.substringAfterLast('.').removeSuffix("Kt").lowercase()
                            listOfNotNull(candidateBySimple[simple])
                        }
                    matched.forEach { usedDescs.add(it.classDescriptor) }
                    items.add(
                        BundlePatchItem(
                            id = meta.fqcn,
                            displayName = meta.name,
                            description = meta.description,
                            compatibleApps = meta.compatibleApps,
                            extensionCandidates = matched
                        )
                    )
                }
                return items.sortedWith(compareByDescending<BundlePatchItem> { it.verifiable }.thenBy { it.displayName.lowercase() })
            }

            // Fallback when patch .class metadata wasn't parsed (e.g. minimal/test bundles).
            val items = mutableListOf<BundlePatchItem>()
            val matchedSimpleNames = HashSet<String>()
            for (candidate in candidateByDesc.values) {
                matchedSimpleNames.add(candidate.displayName.lowercase())
                items.add(
                    BundlePatchItem(
                        id = candidate.classDescriptor,
                        displayName = candidate.displayName,
                        description = null,
                        compatibleApps = emptyList(),
                        extensionCandidates = listOf(candidate)
                    )
                )
            }
            val customDeclared = declaredPatchClasses.filterNot { it.startsWith("app.morphe.patches.all.") }
            val effectiveDeclared = customDeclared.ifEmpty { declaredPatchClasses }
            for (fqcn in effectiveDeclared) {
                val simple = fqcn.substringAfterLast('.').removeSuffix("Kt")
                if (simple.isEmpty() || simple.lowercase() in matchedSimpleNames) continue
                items.add(
                    BundlePatchItem(
                        id = fqcn,
                        displayName = simple,
                        description = null,
                        compatibleApps = emptyList(),
                        extensionCandidates = emptyList()
                    )
                )
            }
            return items
        }

        /**
         * Groups patches in this bundle by their target Android app (`compatibleApps`).
         */
        fun listTargetApps(): List<BundleAppGroup> {
            val allPatches = listAllBundlePatches()
            val byPkg = LinkedHashMap<String, MutableList<BundlePatchItem>>()
            val appInfoByPkg = LinkedHashMap<String, MppMetadataReader.CompatibleApp>()

            for (patch in allPatches) {
                for (app in patch.compatibleApps) {
                    appInfoByPkg.putIfAbsent(app.packageName, app)
                    byPkg.getOrPut(app.packageName) { mutableListOf() }.add(patch)
                }
            }
            return byPkg.map { (pkg, patches) ->
                BundleAppGroup(
                    app = appInfoByPkg.getValue(pkg),
                    totalPatches = patches.size,
                    verifiablePatches = patches.count { it.verifiable }
                )
            }.sortedWith(compareByDescending<BundleAppGroup> { it.verifiablePatches }.thenBy { it.app.name.lowercase() })
        }

        fun listPatchesForApp(packageName: String?): List<BundlePatchItem> {
            val all = listAllBundlePatches()
            if (packageName == null) return all
            return all.filter { patch ->
                patch.compatibleApps.isEmpty() || patch.compatibleApps.any { it.packageName == packageName }
            }
        }
    }

    internal fun isLikelyPatchExtensionClass(descriptor: String): Boolean {
        if ('$' in descriptor) return false
        for (prefix in IGNORED_CLASS_PREFIXES) {
            if (descriptor.startsWith(prefix)) return false
        }
        val simple = descriptor.removePrefix("L").removeSuffix(";").substringAfterLast('/')
        if (simple.isEmpty() || simple == "R" || simple == "BuildConfig") return false
        return true
    }

    private val IGNORED_CLASS_PREFIXES = listOf(
        "Lkotlin/",
        "Lkotlinx/",
        "Ljava/",
        "Ljavax/",
        "Landroid/",
        "Landroidx/",
        "Lcom/google/",
        "Lorg/jetbrains/",
        "Ldalvik/",
        "Lsun/"
    )

    sealed interface FetchResult {
        data class Success(val bundle: FetchedBundle) : FetchResult
        data class NoVerifiableExtensions(val bundleVersion: String) : FetchResult
        data class Error(val message: String) : FetchResult
    }

    /**
     * Normalizes user input such as:
     * - `warleysr/reddit-nsfw-blocker`
     * - `https://github.com/warleysr/reddit-nsfw-blocker`
     * - `https://github.com/warleysr/reddit-nsfw-blocker/`
     * - direct `patches-bundle.json` or `.mpp` URL
     */
    fun normalizeSourceInput(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val repoMatch = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").matchEntire(trimmed)
        if (repoMatch != null) {
            return "https://github.com/${repoMatch.groupValues[1]}/${repoMatch.groupValues[2]}"
        }
        return "https://$trimmed"
    }

    internal fun parseGitHubRepo(url: String): Pair<String, String>? {
        val cleaned = url.trim().removeSuffix(".git").trimEnd('/')
        val regex = Regex("^https?://(?:www\\.)?github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$")
        val match = regex.matchEntire(cleaned) ?: return null
        // Don't treat direct release asset URLs as repo root URLs.
        if (cleaned.endsWith(".mpp", ignoreCase = true) || cleaned.endsWith(".json", ignoreCase = true)) {
            return null
        }
        return match.groupValues[1] to match.groupValues[2]
    }

    fun fetch(rawSourceUrl: String): FetchResult {
        val normalized = normalizeSourceInput(rawSourceUrl)
        if (normalized.isEmpty()) return FetchResult.Error("Empty source URL")

        return try {
            val (version, mppUrl) = resolveDownloadUrl(normalized)
                ?: return FetchResult.Error("Could not locate .mpp bundle at $normalized")

            val mppBytes = downloadBytes(mppUrl)
                ?: return FetchResult.Error("Failed to download $mppUrl")

            val inspected = inspectMppContents(mppBytes)
            val bundle = FetchedBundle(
                normalizedSourceUrl = normalized,
                bundleVersion = version,
                downloadUrl = mppUrl,
                extensions = inspected.extensions,
                declaredPatchClasses = inspected.declaredPatchClasses,
                patchMetadata = inspected.patchMetadata
            )
            if (bundle.listSelectablePatchClasses().isEmpty()) {
                return FetchResult.NoVerifiableExtensions(version)
            }

            FetchResult.Success(bundle)
        } catch (e: Exception) {
            Timber.w(e, "MorphePatchFetcher: error fetching $normalized")
            FetchResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    internal data class InspectedMpp(
        val extensions: List<ExtractedExtension>,
        val declaredPatchClasses: List<String>,
        val patchMetadata: List<MppMetadataReader.PatchClassMetadata>
    )

    /**
     * Parses a `.mpp` ZIP byte array and extracts canonical fingerprints for every `.mpe`
     * extension DEX inside it.
     */
    fun extractExtensionsFromMpp(mppBytes: ByteArray): List<ExtractedExtension> {
        return inspectMppContents(mppBytes).extensions
    }

    internal fun inspectMppContents(mppBytes: ByteArray): InspectedMpp {
        val extensions = mutableListOf<ExtractedExtension>()
        val declaredPatchClasses = mutableListOf<String>()
        val classFiles = HashMap<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(mppBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                if (!entry.isDirectory) {
                    when {
                        name.endsWith(".mpe", ignoreCase = true) -> {
                            val mpeBytes = zis.readBytes()
                            if (DexInspector.isValidDex(mpeBytes)) {
                                val fingerprints = DexInspector.extractExtensionFingerprints(mpeBytes)
                                if (fingerprints.isNotEmpty()) {
                                    val extName = name.substringAfterLast('/').removeSuffix(".mpe")
                                    extensions.add(
                                        ExtractedExtension(
                                            name = extName,
                                            entryPath = name,
                                            classFingerprints = fingerprints
                                        )
                                    )
                                }
                            }
                        }
                        name == "META-INF/morphe/patch-classes" -> {
                            val text = String(zis.readBytes(), Charsets.UTF_8)
                            text.lineSequence()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() && '=' !in it && !it.startsWith("#") }
                                .forEach { declaredPatchClasses.add(it) }
                        }
                        name.endsWith(".class") && !name.startsWith("com/google/") && !name.startsWith("kotlin/") -> {
                            classFiles[name] = zis.readBytes()
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        val knownExtDescriptors = extensions
            .flatMap { it.classFingerprints.keys }
            .filter { isLikelyPatchExtensionClass(it) }
            .toSet()

        val metadata = if (declaredPatchClasses.isNotEmpty() && classFiles.isNotEmpty()) {
            MppMetadataReader.extractPatchMetadata(
                classFiles = classFiles,
                declaredPatchClasses = declaredPatchClasses,
                knownExtensionDescriptors = knownExtDescriptors
            )
        } else {
            emptyList()
        }

        return InspectedMpp(
            extensions = extensions.sortedBy { it.name },
            declaredPatchClasses = declaredPatchClasses,
            patchMetadata = metadata
        )
    }

    private fun resolveDownloadUrl(normalized: String): Pair<String, String>? {
        if (normalized.endsWith(".mpp", ignoreCase = true)) {
            val fileName = normalized.substringAfterLast('/')
            val version = Regex("([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)").find(fileName)?.groupValues?.get(1)
                ?: fileName.removeSuffix(".mpp")
            return version to normalized
        }

        if (normalized.endsWith(".json", ignoreCase = true)) {
            val json = downloadText(normalized) ?: return null
            return parseBundleJson(json)
        }

        val repo = parseGitHubRepo(normalized) ?: return null
        val (owner, name) = repo

        // 1. Fast path: Morphe's standard patches-bundle.json on default branch (no GitHub API rate limit).
        val bundleJsonUrl = "https://raw.githubusercontent.com/$owner/$name/HEAD/patches-bundle.json"
        downloadText(bundleJsonUrl)?.let { json ->
            parseBundleJson(json)?.let { return it }
        }

        // 2. Fallback: GitHub Releases API latest release asset ending with .mpp.
        val releaseApiUrl = "https://api.github.com/repos/$owner/$name/releases/latest"
        val releaseJson = downloadText(releaseApiUrl) ?: return null
        return parseGitHubReleaseJson(releaseJson)
    }

    internal fun parseBundleJson(rawJson: String): Pair<String, String>? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val downloadUrl = obj.optString("download_url").trim()
        if (downloadUrl.isEmpty()) return null
        val version = obj.optString("version").trim().ifEmpty { "latest" }
        return version to downloadUrl
    }

    internal fun parseGitHubReleaseJson(rawJson: String): Pair<String, String>? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val tag = obj.optString("tag_name").trim().removePrefix("v").ifEmpty { "latest" }
        val assets = obj.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (name.endsWith(".mpp", ignoreCase = true)) {
                val url = asset.optString("browser_download_url").trim()
                if (url.isNotEmpty()) return tag to url
            }
        }
        return null
    }

    private fun downloadText(urlStr: String): String? {
        val bytes = downloadBytes(urlStr, maxBytes = 2 * 1024 * 1024) ?: return null
        return String(bytes, Charsets.UTF_8)
    }

    private fun downloadBytes(urlStr: String, maxBytes: Int = MAX_MPP_BYTES): ByteArray? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                Timber.d("MorphePatchFetcher: HTTP $code for $urlStr")
                return null
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        Timber.w("MorphePatchFetcher: response exceeded $maxBytes bytes for $urlStr")
                        return null
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}
