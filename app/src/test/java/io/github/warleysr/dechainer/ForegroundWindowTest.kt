package io.github.warleysr.dechainer

import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
import io.github.warleysr.dechainer.DechainerAccessibilityService.Companion.isAppSwitchWindow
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
}
