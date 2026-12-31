package io.github.warleysr.dechainer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.warleysr.dechainer.DechainerAccessibilityService
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.data.AccessibilityBootProtection

/**
 * Direct-boot-aware receiver that:
 * - Suspends controlled packages on `LOCKED_BOOT_COMPLETED` (before user unlock, covering hard
 *   reboots) and on `ACTION_SHUTDOWN`.
 * - Verifies Accessibility state on `BOOT_COMPLETED` and auto-reenables or applies the disable
 *   penalty if it was turned off during the boot window.
 */
class AccessibilityBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                if (!DechainerAccessibilityService.isRunning) {
                    AccessibilityBootProtection.suspendControlledForBoot(context)
                }
            }
            Intent.ACTION_SHUTDOWN -> {
                AccessibilityBootProtection.suspendControlledForBoot(context)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                (context.applicationContext as? DechainerApplication)?.ensureUnlockedInitialized()
                AccessibilityBootProtection.enforceIfUnexpectedlyDisabled(context)
            }
        }
    }
}
