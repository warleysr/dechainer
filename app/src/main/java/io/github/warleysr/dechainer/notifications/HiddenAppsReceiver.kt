package io.github.warleysr.dechainer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.warleysr.dechainer.data.HiddenAppsManager

class HiddenAppsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ACTION_HIDE_APPS) {
            HiddenAppsManager.setHidingActive(context, true)
        }
    }

    companion object {
        const val ACTION_HIDE_APPS = "io.github.warleysr.dechainer.action.HIDE_APPS"
    }
}
