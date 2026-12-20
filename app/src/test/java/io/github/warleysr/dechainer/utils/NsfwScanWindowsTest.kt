package io.github.warleysr.dechainer.utils

import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
import io.github.warleysr.dechainer.utils.NsfwScanWindows.ScanWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which windows and regions a visual-blocking scan looks at. */
@RunWith(RobolectricTestRunner::class)
class NsfwScanWindowsTest {

    private val feed = "com.example.feed"
    private val chat = "com.example.chat"
    private val own = "com.example.self"
    private val keyboard = "com.example.keyboard"
    private val fullScreen = Rect(0, 0, 1000, 2000)

    private fun window(
        pkg: String?, type: Int = TYPE_APPLICATION, bounds: Rect = fullScreen, layer: Int = 0,
        pip: Boolean = false, focused: Boolean = false, id: Int = layer
    ) = ScanWindow(id, type, pkg, bounds, layer, pip, focused)

    private fun select(vararg windows: ScanWindow) =
        NsfwScanWindows.select(windows.toList(), setOf(feed, chat), own, setOf(keyboard), minSidePx = 100)

    @Test
    fun `app windows and overlays of target apps are scanned, others aren't`() {
        val selected = select(
            window(feed),
            window(chat, type = TYPE_SYSTEM, bounds = Rect(0, 0, 400, 300), layer = 2),
            window("com.example.other", layer = 1),
            window(keyboard, type = TYPE_INPUT_METHOD, layer = 3),
            window(null, layer = 4),
            window(own, layer = 5),
        )
        assertEquals(listOf(chat, feed), selected.map { it.pkg })
    }

    @Test
    fun `a target window whose type Android reports as unknown is still scanned`() {
        // Android reports some split-screen halves with an unknown type.
        assertEquals(listOf(feed), select(window(feed, type = -1)).map { it.pkg })
    }

    @Test
    fun `windows too small to hold media are skipped`() {
        assertTrue(select(window(feed, type = TYPE_SYSTEM, bounds = Rect(0, 0, 99, 500))).isEmpty())
    }

    @Test
    fun `floating windows come first, then the focused one, then from the top down`() {
        val selected = select(
            window(feed, bounds = Rect(0, 0, 1000, 1000), layer = 1, id = 1),
            window(chat, bounds = Rect(0, 1000, 1000, 2000), layer = 0, focused = true, id = 2),
            window(feed, bounds = Rect(600, 1500, 1000, 1800), layer = 2, pip = true, id = 3),
            window(chat, bounds = Rect(0, 0, 500, 500), layer = 3, id = 4),
        )
        assertEquals(listOf(3, 2, 4, 1), selected.map { it.id })
    }

    @Test
    fun `picture-in-picture and overlays are floating, split-screen halves aren't`() {
        assertTrue(window(feed, pip = true).isFloating)
        assertTrue(window(feed, type = TYPE_SYSTEM).isFloating)
        assertFalse(window(feed, bounds = Rect(0, 0, 1000, 1000)).isFloating)
    }

    @Test
    fun `regions are clipped to their window`() {
        val half = window(feed, bounds = Rect(0, 0, 1000, 1000))
        val regions = NsfwScanWindows.clipToWindow(listOf(Rect(0, 800, 1000, 1200), Rect(0, 1100, 500, 1500)), half)
        assertEquals(listOf(Rect(0, 800, 1000, 1000)), regions)
    }

    @Test
    fun `regions reduced below minSidePx by clipping are dropped and don't trigger rescan`() {
        val half = window(feed, bounds = Rect(0, 0, 1000, 1000), focused = true)
        val sliver = NsfwScanWindows.Regions(listOf(Rect(0, 950, 1000, 1400)), videoLike = true)
        val plan = NsfwScanWindows.plan(
            targets = select(half),
            front = half,
            regionsOf = { sliver },
            fallbackPkg = null,
            fallback = { null },
            minSidePx = 100
        )
        assertTrue(plan.crops.isEmpty())
        assertFalse(plan.rescan)
    }

    private fun regions(n: Int, videoLike: Boolean = false) =
        NsfwScanWindows.Regions((0 until n).map { Rect(0, it * 200, 1000, it * 200 + 150) }, videoLike)

    @Test
    fun `the window in front gets every region, other windows at most three crops`() {
        val front = window(feed, focused = true, layer = 0, id = 1)
        val floating = (2..5).map {
            window(chat, type = TYPE_SYSTEM, bounds = Rect(0, 0, 300, 300), layer = it, id = it)
        }
        val targets = select(front, *floating.toTypedArray())
        val plan = NsfwScanWindows.plan(targets, NsfwScanWindows.front(targets, feed), { regions(5) }, null) { null }
        assertEquals(3, plan.crops.count { it.pkg == chat })
        assertEquals(5, plan.crops.count { it.pkg == feed })
        assertTrue(plan.rescan)
    }

    @Test
    fun `a region covered by a full-screen window on top is still cropped`() {
        // The window on top may be see-through; skipping covered media would let it hide what's below.
        val app = window(feed, focused = true, layer = 0, id = 1)
        val overlay = window(chat, type = TYPE_SYSTEM, layer = 1, id = 2)
        val targets = select(app, overlay)
        val plan = NsfwScanWindows.plan(targets, NsfwScanWindows.front(targets, feed), { regions(1) }, null) { null }
        assertEquals(setOf(feed, chat), plan.crops.map { it.pkg }.toSet())
        assertEquals(Rect(0, 0, 1000, 150), plan.crops.first { it.pkg == feed }.rect)
    }

    @Test
    fun `with another app focused, the largest window of the app in front is the front`() {
        val small = window(feed, bounds = Rect(0, 0, 1000, 600), layer = 1, id = 1)
        val large = window(feed, bounds = Rect(0, 600, 1000, 2000), layer = 0, id = 2)
        assertEquals(2, NsfwScanWindows.front(select(small, large), feed)?.id)
        assertEquals(null, NsfwScanWindows.front(select(small, large), chat))
    }

    @Test
    fun `the active window is scanned only when no target window is in front`() {
        var used = false
        val fallback = { used = true; regions(2) }
        val none = NsfwScanWindows.plan(emptyList(), null, { null }, feed, fallback = fallback)
        assertTrue(used)
        assertEquals(2, none.crops.size)

        used = false
        val front = window(feed, focused = true)
        NsfwScanWindows.plan(select(front), front, { regions(1) }, feed, fallback = fallback)
        assertFalse(used)
    }

    @Test
    fun `a still screen only rescans when a region looks like a video`() {
        val front = window(feed, focused = true)
        assertFalse(NsfwScanWindows.plan(select(front), front, { regions(1) }, null) { null }.rescan)
        assertTrue(NsfwScanWindows.plan(select(front), front, { regions(1, videoLike = true) }, null) { null }.rescan)
    }

    @Test
    fun `a region covering a third of its window or more counts as large`() {
        val window = Rect(0, 1200, 1080, 2400)
        assertTrue(NsfwScanWindows.isLargeRegion(Rect(0, 1429, 1080, 2036), window))
        assertFalse(NsfwScanWindows.isLargeRegion(Rect(0, 1300, 540, 1600), window))
        assertFalse(NsfwScanWindows.isLargeRegion(Rect(0, 0, 1080, 1000), window))
    }

    @Test
    fun `a second hit confirms only for the same app and within the window`() {
        assertTrue(NsfwScanWindows.isConfirmed(feed, 1_000, feed, 5_000, 4_000))
        assertFalse(NsfwScanWindows.isConfirmed(feed, 1_000, feed, 5_001, 4_000))
        assertFalse(NsfwScanWindows.isConfirmed(chat, 1_000, feed, 2_000, 4_000))
        assertFalse(NsfwScanWindows.isConfirmed(null, 0, feed, 0, 4_000))
    }

    @Test
    fun `planned crops carry their window id and translate cleanly to window-local coordinates`() {
        val bottomHalf = window(feed, bounds = Rect(100, 1000, 1000, 2000), focused = true, id = 42)
        val region = NsfwScanWindows.Regions(listOf(Rect(200, 1200, 700, 1700)), videoLike = false)
        val plan = NsfwScanWindows.plan(
            targets = select(bottomHalf),
            front = bottomHalf,
            regionsOf = { region },
            fallbackPkg = null,
            fallback = { null }
        )
        assertEquals(1, plan.crops.size)
        val crop = plan.crops.single()
        assertEquals(42, crop.windowId)
        assertEquals(Rect(100, 200, 600, 700), crop.toWindowLocalRect())
    }
}
