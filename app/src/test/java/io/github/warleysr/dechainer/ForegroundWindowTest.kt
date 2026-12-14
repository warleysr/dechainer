package io.github.warleysr.dechainer

import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
import io.github.warleysr.dechainer.DechainerAccessibilityService.Companion.isAppSwitchWindow
import io.github.warleysr.dechainer.DechainerAccessibilityService.Companion.isColorFilterSwitchWindow
import io.github.warleysr.dechainer.DechainerAccessibilityService.Companion.isPrivateDisplay
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which window-state changes move the tracked foreground app (visual scans, time limits, colour filters). */
class ForegroundWindowTest {

    private fun switch(
        onPrivateDisplay: Boolean = false,
        windowType: Int? = TYPE_APPLICATION,
        windowFocused: Boolean = false,
        isInputMethodPackage: Boolean = false
    ) = isAppSwitchWindow(onPrivateDisplay, windowType, windowFocused, isInputMethodPackage)

    private fun colorFilterSwitch(
        onPrivateDisplay: Boolean = false,
        windowType: Int? = TYPE_APPLICATION,
        isFullScreen: Boolean = true,
        isInputMethodPackage: Boolean = false
    ) = isColorFilterSwitchWindow(onPrivateDisplay, windowType, isFullScreen, isInputMethodPackage)

    @Test
    fun `an app window is a switch, on the main or any public display`() {
        assertTrue(switch())
    }

    @Test
    fun `an unfocused overlay such as a chat head is not a switch`() {
        assertFalse(switch(windowType = TYPE_SYSTEM))
        assertFalse(switch(windowType = TYPE_ACCESSIBILITY_OVERLAY))
    }

    @Test
    fun `an overlay the user is using is a switch`() {
        // e.g. a floating browser: it must not escape time limits.
        assertTrue(switch(windowType = TYPE_SYSTEM, windowFocused = true))
    }

    @Test
    fun `a window on a private virtual display is never a switch`() {
        // e.g. a hidden 1x1 Presentation.
        assertFalse(switch(onPrivateDisplay = true))
        assertFalse(switch(onPrivateDisplay = true, windowType = null, windowFocused = true))
    }

    @Test
    fun `a keyboard window is never a switch, even before it's listed`() {
        assertFalse(switch(windowType = TYPE_INPUT_METHOD, windowFocused = true))
        assertFalse(switch(windowType = TYPE_INPUT_METHOD, windowFocused = true, isInputMethodPackage = true))
        assertFalse(switch(windowType = null, isInputMethodPackage = true))
    }

    @Test
    fun `a keyboard app's own app window is a switch`() {
        // e.g. an app that is also a keyboard, opened for its search or settings.
        assertTrue(switch(isInputMethodPackage = true))
    }

    @Test
    fun `a window of a type Android reports as unknown counts, like an app window`() {
        assertTrue(switch(windowType = -1))
    }

    @Test
    fun `an app window that can't be found yet still counts`() {
        assertTrue(switch(windowType = null))
    }

    private val otherDisplay = 3

    @Test
    fun `a display flagged private is private`() {
        assertTrue(isPrivateDisplay(otherDisplay) { Display.FLAG_PRIVATE })
        assertTrue(isPrivateDisplay(otherDisplay) { Display.FLAG_PRIVATE or Display.FLAG_PRESENTATION })
    }

    @Test
    fun `a display Android won't describe is private`() {
        // Android hides other apps' private displays, e.g. a hidden 1x1 Presentation.
        assertTrue(isPrivateDisplay(otherDisplay) { null })
    }

    @Test
    fun `a public display is not private`() {
        // e.g. desktop mode, an external or a cover screen.
        assertFalse(isPrivateDisplay(otherDisplay) { 0 })
        assertFalse(isPrivateDisplay(otherDisplay) { Display.FLAG_PRESENTATION })
    }

    @Test
    fun `the main display and events without a display are public`() {
        assertFalse(isPrivateDisplay(Display.DEFAULT_DISPLAY) { null })
        assertFalse(isPrivateDisplay(Display.INVALID_DISPLAY) { null })
    }

    @Test
    fun `colour filter switches on real app and split-screen windows`() {
        assertTrue(colorFilterSwitch(windowType = TYPE_APPLICATION, isFullScreen = true))
        assertTrue(colorFilterSwitch(windowType = TYPE_APPLICATION, isFullScreen = false))
        assertTrue(colorFilterSwitch(windowType = -1, isFullScreen = false))
    }

    @Test
    fun `colour filter ignores system, accessibility, divider and IME overlays`() {
        assertFalse(colorFilterSwitch(windowType = TYPE_SYSTEM, isFullScreen = false))
        assertFalse(colorFilterSwitch(windowType = TYPE_SYSTEM, isFullScreen = true))
        assertFalse(colorFilterSwitch(windowType = TYPE_ACCESSIBILITY_OVERLAY, isFullScreen = false))
        assertFalse(colorFilterSwitch(windowType = TYPE_SPLIT_SCREEN_DIVIDER, isFullScreen = false))
        assertFalse(colorFilterSwitch(windowType = TYPE_INPUT_METHOD, isFullScreen = false))
        assertFalse(colorFilterSwitch(windowType = TYPE_INPUT_METHOD, isFullScreen = true))
    }

    @Test
    fun `colour filter ignores unlisted transient non-fullscreen popups but allows fullscreen launches`() {
        assertFalse(colorFilterSwitch(windowType = null, isFullScreen = false))
        assertTrue(colorFilterSwitch(windowType = null, isFullScreen = true))
    }

    @Test
    fun `colour filter ignores keyboard overlays and unlisted keyboard windows, but allows fullscreen keyboard settings`() {
        assertFalse(colorFilterSwitch(windowType = null, isFullScreen = true, isInputMethodPackage = true))
        assertFalse(colorFilterSwitch(windowType = null, isFullScreen = false, isInputMethodPackage = true))
        assertFalse(colorFilterSwitch(windowType = TYPE_APPLICATION, isFullScreen = false, isInputMethodPackage = true))
        assertTrue(colorFilterSwitch(windowType = TYPE_APPLICATION, isFullScreen = true, isInputMethodPackage = true))
    }

    @Test
    fun `colour filter ignores private virtual displays`() {
        assertFalse(colorFilterSwitch(onPrivateDisplay = true, windowType = TYPE_APPLICATION, isFullScreen = true))
        assertFalse(colorFilterSwitch(onPrivateDisplay = true, windowType = null, isFullScreen = true))
    }
}
