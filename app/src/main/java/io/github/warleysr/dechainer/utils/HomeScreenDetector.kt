package io.github.warleysr.dechainer.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * Quickstep launchers (Pixel and other Launcher3 forks) show recents inside the home activity, so each
 * check below catches recents on some launchers; a launcher event none of them flags counts as home.
 */
class HomeScreenDetector(private val context: Context) {
    private var recentsLabelCache: Pair<String, String?>? = null
    private var cachedHomePackages: Set<String>? = null
    private var homePackagesCachedAtMs: Long = 0L

    fun isHomeScreen(event: AccessibilityEvent, root: AccessibilityNodeInfo?): Boolean {
        val pkg = event.packageName?.toString() ?: return false
        if (pkg !in homePackages()) return false
        return !isRecentsLauncherEvent(pkg, event) { root }
    }

    /**
     * Whether [event] is a launcher window-state change showing Recents/Overview rather than Home.
     * [rootProvider] is only invoked for launcher events that aren't already identified by class or label.
     */
    fun isRecents(event: AccessibilityEvent, rootProvider: () -> AccessibilityNodeInfo?): Boolean {
        val pkg = event.packageName?.toString() ?: return false
        if (pkg !in homePackages()) return false
        return isRecentsLauncherEvent(pkg, event, rootProvider)
    }

    private fun isRecentsLauncherEvent(
        pkg: String,
        event: AccessibilityEvent,
        rootProvider: () -> AccessibilityNodeInfo?
    ): Boolean {
        val className = event.className?.toString()
        val recentsLabel = recentsLabel(pkg)
        if (isRecentsSignal(className, event.text, event.contentDescription, recentsLabel, overviewVisible = false)) {
            return true
        }

        val root = rootProvider()?.takeIf { it.packageName == pkg } ?: return false
        val overviewVisible = RECENTS_VIEW_IDS.any { viewId ->
            root.findAccessibilityNodeInfosByViewId("$pkg:id/$viewId").orEmpty().any { it.isVisibleToUser }
        }
        return overviewVisible
    }

    // With no default launcher chosen the resolver comes back, so every launcher counts then.
    // Settings is left out: its FallbackHome only covers the moments before the user unlocks.
    private fun homePackages(): Set<String> {
        val now = SystemClock.elapsedRealtime()
        cachedHomePackages?.let { cached ->
            if (now - homePackagesCachedAtMs < HOME_PACKAGES_CACHE_MS) return cached
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = context.packageManager
        val resolved = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?.takeIf { it != "android" }
            ?.let { setOf(it) }
            ?: (pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet() - SETTINGS_PACKAGE)
        cachedHomePackages = resolved
        homePackagesCachedAtMs = now
        return resolved
    }

    @SuppressLint("DiscouragedApi")
    private fun recentsLabel(pkg: String): String? {
        val key = "$pkg|${Locale.getDefault()}"
        recentsLabelCache?.let { (cachedKey, label) -> if (cachedKey == key) return label }
        val label = runCatching {
            val resources = context.packageManager.getResourcesForApplication(pkg)
            val id = resources.getIdentifier("accessibility_recent_apps", "string", pkg)
            if (id != 0) resources.getString(id) else null
        }.getOrNull()
        recentsLabelCache = key to label
        return label
    }

    internal companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        private const val HOME_PACKAGES_CACHE_MS = 30_000L
        private val RECENTS_VIEW_IDS = listOf("overview_panel", "recents_view")

        internal fun isRecentsSignal(
            className: String?,
            texts: List<CharSequence?>,
            contentDescription: CharSequence?,
            recentsLabel: String?,
            overviewVisible: Boolean
        ): Boolean {
            if (className?.contains("Recents", ignoreCase = true) == true) return true
            if (recentsLabel != null &&
                (texts.any { it?.toString() == recentsLabel } || contentDescription?.toString() == recentsLabel)
            ) {
                return true
            }
            return overviewVisible
        }
    }
}
