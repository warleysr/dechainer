package io.github.warleysr.dechainer.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeScreenDetectorTest {

    @Test
    fun `detects recents from activity class name`() {
        assertTrue(
            HomeScreenDetector.isRecentsSignal(
                className = "com.android.quickstep.RecentsActivity",
                texts = emptyList(),
                contentDescription = null,
                recentsLabel = null,
                overviewVisible = false
            )
        )
    }

    @Test
    fun `detects recents from launcher accessibility label in text or contentDescription`() {
        assertTrue(
            HomeScreenDetector.isRecentsSignal(
                className = "com.android.launcher3.uioverrides.QuickstepLauncher",
                texts = listOf("Recent apps"),
                contentDescription = null,
                recentsLabel = "Recent apps",
                overviewVisible = false
            )
        )
        assertTrue(
            HomeScreenDetector.isRecentsSignal(
                className = "com.android.launcher3.uioverrides.QuickstepLauncher",
                texts = emptyList(),
                contentDescription = "Recent apps",
                recentsLabel = "Recent apps",
                overviewVisible = false
            )
        )
    }

    @Test
    fun `detects recents when overview panel is visible`() {
        assertTrue(
            HomeScreenDetector.isRecentsSignal(
                className = "com.android.launcher3.uioverrides.QuickstepLauncher",
                texts = listOf("Home screen"),
                contentDescription = null,
                recentsLabel = "Recent apps",
                overviewVisible = true
            )
        )
    }

    @Test
    fun `does not flag normal home screen as recents`() {
        assertFalse(
            HomeScreenDetector.isRecentsSignal(
                className = "com.android.launcher3.uioverrides.QuickstepLauncher",
                texts = listOf("Home screen"),
                contentDescription = "Home screen",
                recentsLabel = "Recent apps",
                overviewVisible = false
            )
        )
    }
}
