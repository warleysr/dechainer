package io.github.warleysr.dechainer.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.screens.common.ApkUpdateDialog
import io.github.warleysr.dechainer.ui.theme.DechainerTheme

/**
 * Handles APK VIEW intents from external apps (such as Obtainium or file managers) using the same
 * update-only installer and confirmation dialog as the lock screen's "Update apps" button.
 *
 * Always requires explicit user confirmation (with tapjacking protection) so a third-party app
 * cannot silently invoke Device Owner package installation or replacement.
 */
class ApkInstallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        ApkUpdateInstaller.restoreUnknownSourcesRestrictionsIfIdle(this)

        val uri = extractApkUri(intent)
        if (uri == null) {
            finish()
            return
        }

        setContent {
            DechainerTheme {
                ApkUpdateDialog(
                    uri = uri,
                    onFinish = { finish() }
                )
            }
        }
    }

    companion object {
        internal fun extractApkUri(intent: Intent?): Uri? {
            if (intent?.action != Intent.ACTION_VIEW) return null
            val uri = intent.data ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "content" && scheme != "file") return null
            return uri
        }
    }
}
