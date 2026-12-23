package io.github.warleysr.dechainer.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.json.JSONObject
import org.json.JSONException

data class AppRatingInfo(
    val packageName: String,
    val title: String?,
    val contentRating: String?,
    val descriptorLines: List<String>,
    val descriptorsAvailable: Boolean,
    val hasExplicitContent: Boolean,
    val hasUnrestrictedInternet: Boolean = false,
    val applicationCategory: String? = null,
    val hasQuarantineDescriptor: Boolean = false
) {
    val isGame: Boolean
        get() = applicationCategory?.trim()?.uppercase()?.startsWith("GAME") == true

    val isRated14Plus: Boolean
        get() = PlayStoreRatingFetcher.isRatedAtLeast(contentRating, 14)
}

object PlayStoreRatingFetcher {

    private val BLOCKED_CONTENTS = arrayOf("Nudity", "Explicit Sex", "Sexual Content")
    private val UNRESTRICTED_INTERNET_VARIANTS = arrayOf("Unrestricted Internet")
    internal val QUARANTINE_DESCRIPTORS = arrayOf(
        "Impacting Content",
        "Inappropriate Language",
        "Users Interact"
    )
    private val AGE_RATING_REGEX = Regex("""(\d+)\+""")

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

    private const val HL = "en"
    private const val GL = "BR"

    internal fun isRatedAtLeast(contentRating: String?, minAge: Int): Boolean {
        if (contentRating.isNullOrBlank()) return false
        val age = AGE_RATING_REGEX.find(contentRating)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return false
        return age >= minAge
    }

    internal fun hasExplicitSexualContent(contentRating: String?, descriptors: List<String>): Boolean {
        if (!isRatedAtLeast(contentRating, 18)) return false
        return descriptors.any { desc ->
            BLOCKED_CONTENTS.any { desc.contains(it, ignoreCase = true) }
        }
    }

    internal fun matchesQuarantineDescriptors(descriptors: List<String>): Boolean {
        return descriptors.any { desc ->
            QUARANTINE_DESCRIPTORS.any { desc.contains(it, ignoreCase = true) } ||
                BLOCKED_CONTENTS.any { desc.contains(it, ignoreCase = true) }
        }
    }

    fun fetch(packageName: String): AppRatingInfo {
        val url = "https://play.google.com/store/apps/details?id=$packageName&hl=$HL&gl=$GL"

        val doc = Jsoup.connect(url)
            .userAgent(USER_AGENT)
            .timeout(15_000)
            .get()

        var title: String? = null
        var contentRating: String? = null
        var applicationCategory: String? = null

        for (script in doc.select("script[type=application/ld+json]")) {
            val raw = script.data()
            if (raw.isBlank()) continue
            try {
                val json = JSONObject(raw)
                if (contentRating == null && json.has("contentRating")) {
                    contentRating = json.optString("contentRating").ifBlank { null }
                }
                if (title == null && json.has("name")) {
                    title = json.optString("name").ifBlank { null }
                }
                if (applicationCategory == null && json.has("applicationCategory")) {
                    applicationCategory = json.optString("applicationCategory").ifBlank { null }
                }
                if (contentRating != null && applicationCategory != null) break
            } catch (e: JSONException) {
                continue
            }
        }

        if (contentRating == null) {
            contentRating = doc.select("span[itemprop=contentRating]").firstOrNull()?.text()
        }
        if (contentRating == null) {
            val img = doc.select("img[itemprop=image][alt=Content rating]")
                .firstOrNull { it.nextElementSibling()?.tagName() == "div" }
            val box = img?.nextElementSibling()
            contentRating = box?.children()?.firstOrNull()?.text()
        }

        val descriptors = extractContentRatingDescriptors(doc)
        val hasExplicitContent = hasExplicitSexualContent(contentRating, descriptors)
        val hasUnrestrictedInternet = descriptors.any { desc ->
            UNRESTRICTED_INTERNET_VARIANTS.any { desc.contains(it, ignoreCase = true) }
        }
        val hasQuarantineDescriptor = matchesQuarantineDescriptors(descriptors)

        return AppRatingInfo(
            packageName = packageName,
            title = title,
            contentRating = contentRating,
            descriptorLines = descriptors,
            descriptorsAvailable = descriptors.isNotEmpty(),
            hasExplicitContent = hasExplicitContent,
            hasUnrestrictedInternet = hasUnrestrictedInternet,
            applicationCategory = applicationCategory,
            hasQuarantineDescriptor = hasQuarantineDescriptor
        )
    }

    private fun extractContentRatingDescriptors(doc: Document): List<String> {
        val img = doc.select("img[itemprop=image][alt=Content rating]")
            .firstOrNull { it.nextElementSibling()?.tagName() == "div" }
            ?: return emptyList()

        val box = img.nextElementSibling() ?: return emptyList()
        val children = box.children()
        if (children.size <= 1) return emptyList()

        return children
            .drop(1)
            .filter { it.tagName() == "div" }
            .map { it.text() }
            .filter { it.isNotBlank() }
    }
}
