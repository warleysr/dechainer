package io.github.warleysr.dechainer.utils

import android.app.AppOpsManager
import android.content.Context
import android.os.Process

/** The "usage access" special permission, needed to read which app is in the foreground. */
object UsageAccess {

    fun isGranted(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        return appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    /** Grants it through Shizuku if needed. Blocking: call off the main thread. */
    fun grantViaShizuku(context: Context): Boolean {
        if (isGranted(context)) return true
        runCatching { ShizukuRunner.exec("appops", "set", context.packageName, "GET_USAGE_STATS", "allow") }
        return isGranted(context)
    }
}
