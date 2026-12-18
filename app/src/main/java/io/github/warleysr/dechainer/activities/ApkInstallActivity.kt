package io.github.warleysr.dechainer.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ApkUpdateInstaller
import io.github.warleysr.dechainer.data.ApkUpdateInstaller.Inspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles APK VIEW intents from external apps (such as Obtainium or file managers) using the same
 * update-only installer as the lock screen's "Update apps" button, without a confirmation dialog
 * so updates run silently in the background.
 */
class ApkInstallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ApkUpdateInstaller.restoreUnknownSourcesRestrictionsIfIdle(this)

        val uri = extractApkUri(intent)
        if (uri == null) {
            finish()
            return
        }

        val appContext = applicationContext
        lifecycleScope.launch {
            val errorMessage = withContext(Dispatchers.IO) {
                when (val inspection = ApkUpdateInstaller.inspect(appContext, uri)) {
                    is Inspection.Update -> {
                        if (ApkUpdateInstaller.install(appContext, inspection)) null
                        else appContext.getString(R.string.apk_update_failed)
                    }
                    is Inspection.UpdateBlocked -> appContext.getString(R.string.apk_update_blocked, inspection.label)
                    Inspection.NewApp -> appContext.getString(R.string.apk_update_new_app)
                    Inspection.Invalid -> appContext.getString(R.string.apk_update_invalid)
                }
            }
            if (errorMessage != null) {
                Toast.makeText(appContext, errorMessage, Toast.LENGTH_LONG).show()
            }
            finish()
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
