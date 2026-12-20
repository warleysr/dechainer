package io.github.warleysr.dechainer.utils

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import timber.log.Timber

/**
 * Full-screen, non-interactive `FLAG_SECURE` accessibility overlay used while a visual-blocking
 * target app is in the foreground. Because it is a separate overlay window, the system blocks user
 * screenshots and screen recordings of the display while Android 14+'s
 * [AccessibilityService.takeScreenshotOfWindow] can still capture the underlying app window cleanly.
 */
class SecureScreenOverlay(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: View? = null

    val isShowing: Boolean
        get() = view != null

    fun show() {
        if (view != null) return
        val overlay = View(service).apply {
            // Minimal non-zero alpha so SurfaceFlinger doesn't cull the secure layer as empty.
            setBackgroundColor(Color.argb(1, 0, 0, 0))
        }
        val params = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_SECURE or
                LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        runCatching {
            windowManager.addView(overlay, params)
            view = overlay
        }.onFailure {
            Timber.w(it, "Failed to attach SecureScreenOverlay")
        }
    }

    fun hide() {
        val current = view ?: return
        view = null
        runCatching {
            windowManager.removeView(current)
        }.onFailure {
            Timber.w(it, "Failed to remove SecureScreenOverlay")
        }
    }
}
