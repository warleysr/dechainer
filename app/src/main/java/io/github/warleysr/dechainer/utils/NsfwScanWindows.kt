package io.github.warleysr.dechainer.utils

import android.annotation.SuppressLint
import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo
import io.github.warleysr.dechainer.DechainerAccessibilityService

/**
 * Which windows a visual-blocking scan looks at, and which parts of them, kept free of accessibility
 * calls so the rules can be tested.
 */
object NsfwScanWindows {

    /**
     * At most this many crops come from windows other than the one in front (floating, picture-in-picture,
     * split screen) per scan, so a busy screen can't make scans expensive.
     */
    const val MAX_EXTRA_CROPS = 3

    /** A region covering at least this share of its window may be a video even without a video class name. */
    private const val LARGE_REGION_FRACTION = 1.0 / 3

    /**
     * Window types that never show an app's content; anything else of a target app is scanned.
     * TYPE_MAGNIFICATION_OVERLAY is an API 33 constant inlined at compile time, and such windows only
     * exist from API 33.
     */
    @SuppressLint("InlinedApi")
    private val NEVER_CONTENT_TYPES = setOf(
        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
        AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY
    )

    /** A plain copy of an on-screen window: [layer] is higher for windows on top. */
    data class ScanWindow(
        val id: Int,
        val type: Int,
        val pkg: String?,
        val bounds: Rect,
        val layer: Int,
        val isPip: Boolean,
        val isFocused: Boolean
    ) {
        /**
         * Picture-in-picture, or another app's overlay (a floating player drawn over other apps reports
         * as [AccessibilityWindowInfo.TYPE_SYSTEM]). Scanned as a whole: players expose few nodes.
         */
        val isFloating: Boolean get() = isPip || type == AccessibilityWindowInfo.TYPE_SYSTEM
    }

    /**
     * The windows of [targets] worth scanning, in a fixed order (floating first, then the focused one,
     * then from the top down) so a confirmation rescan sees the same first hit. Any window of a target
     * counts, including types Android reports as unknown (as some split-screen halves are), except
     * [NEVER_CONTENT_TYPES]; keyboards, System UI, Déchaîner's own windows and windows smaller than
     * [minSidePx] don't.
     */
    fun select(
        all: List<ScanWindow>,
        targets: Set<String>,
        ownPkg: String,
        inputMethodPkgs: Set<String>,
        minSidePx: Int
    ): List<ScanWindow> = all
        .filter { w ->
            val pkg = w.pkg ?: return@filter false
            val isTargetContent = w.type !in NEVER_CONTENT_TYPES && pkg in targets
            val isExcluded = pkg == ownPkg || pkg in inputMethodPkgs ||
                pkg == DechainerAccessibilityService.SYSTEM_UI_PACKAGE
            isTargetContent && !isExcluded && w.bounds.width() >= minSidePx && w.bounds.height() >= minSidePx
        }
        .sortedWith(
            compareByDescending<ScanWindow> { it.isFloating }
                .thenByDescending { it.isFocused }
                .thenByDescending { it.layer }
        )

    /** Whether [region] covers at least [LARGE_REGION_FRACTION] of [window]. */
    fun isLargeRegion(region: Rect, window: Rect): Boolean {
        val visible = Rect(region)
        if (!visible.intersect(window)) return false
        val windowArea = window.width().toLong() * window.height()
        return windowArea > 0 && visible.width().toLong() * visible.height() >= windowArea * LARGE_REGION_FRACTION
    }

    /** [regions] found in [window], clipped to it; regions outside it or smaller than [minSidePx] are dropped. */
    fun clipToWindow(regions: List<Rect>, window: ScanWindow, minSidePx: Int = 0): List<Rect> =
        regions.mapNotNull { region ->
            Rect(region).takeIf {
                it.intersect(window.bounds) && it.width() >= minSidePx && it.height() >= minSidePx
            }
        }

    /** One crop to classify: [rect] in screen pixels, attributed to [pkg]. */
    data class Crop(
        val pkg: String,
        val rect: Rect,
        val windowId: Int? = null,
        val windowOriginX: Int = 0,
        val windowOriginY: Int = 0
    ) {
        /** Translates [rect] from screen coordinates into coordinates relative to its window. */
        fun toWindowLocalRect(): Rect = Rect(
            rect.left - windowOriginX,
            rect.top - windowOriginY,
            rect.right - windowOriginX,
            rect.bottom - windowOriginY
        )
    }

    /** Media regions found in one window's tree, and whether one of them looks like a video player. */
    data class Regions(val rects: List<Rect>, val videoLike: Boolean)

    /** What one scan classifies, and whether to scan again soon (a floating window or a video is visible). */
    data class Plan(val crops: List<Crop>, val rescan: Boolean)

    /**
     * The target window in front: the focused one, or, when another app holds focus (e.g. a chat head
     * in use), the largest window of [currentPackage]. Floating windows are never "in front".
     */
    fun front(targets: List<ScanWindow>, currentPackage: String?): ScanWindow? =
        targets.firstOrNull { it.isFocused && !it.isFloating }
            ?: targets.filter { !it.isFloating && it.pkg == currentPackage }
                .maxByOrNull { it.bounds.width().toLong() * it.bounds.height() }

    /**
     * Which regions to classify, from [targets] in [select] order. The window in [front] gets every media
     * region; other windows add at most [MAX_EXTRA_CROPS] crops, floating ones whole. Regions are clipped to
     * their window but never dropped for being covered: a see-through overlay on top must not hide the media
     * below. With no [front], [fallback] (the active window's regions) is scanned for [fallbackPkg], since a
     * target in front may be missing from the list. [regionsOf] reads a window's tree; null means it couldn't
     * be read.
     */
    fun plan(
        targets: List<ScanWindow>,
        front: ScanWindow?,
        regionsOf: (ScanWindow) -> Regions?,
        fallbackPkg: String?,
        minSidePx: Int = 0,
        fallback: () -> Regions?
    ): Plan {
        val frontCrops = mutableListOf<Crop>()
        val extraCrops = mutableListOf<Crop>()
        var rescan = false
        for (window in targets) {
            val pkg = window.pkg ?: continue
            val isFront = window === front
            if (!isFront && extraCrops.size >= MAX_EXTRA_CROPS) continue
            val rects = if (window.isFloating) {
                rescan = true
                listOf(window.bounds)
            } else {
                val found = regionsOf(window) ?: continue
                val clipped = clipToWindow(found.rects, window, minSidePx)
                if (clipped.isNotEmpty() && found.videoLike) rescan = true
                clipped
            }
            (if (isFront) frontCrops else extraCrops) += rects.map {
                Crop(pkg, it, windowId = window.id, windowOriginX = window.bounds.left, windowOriginY = window.bounds.top)
            }
        }
        if (front == null && fallbackPkg != null) {
            fallback()?.let { found ->
                if (found.rects.isNotEmpty() && found.videoLike) rescan = true
                frontCrops += found.rects.map { Crop(fallbackPkg, it) }
            }
        }
        return Plan(extraCrops.take(MAX_EXTRA_CROPS) + frontCrops, rescan)
    }

    /**
     * A second hit on the same package within [windowMs] of the first confirms it; different packages
     * never do.
     */
    fun isConfirmed(pendingPkg: String?, pendingAtMs: Long, pkg: String, nowMs: Long, windowMs: Long): Boolean =
        pendingPkg == pkg && nowMs - pendingAtMs <= windowMs
}
