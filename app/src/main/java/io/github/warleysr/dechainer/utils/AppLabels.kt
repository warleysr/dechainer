package io.github.warleysr.dechainer.utils

import android.content.pm.PackageManager

/** The app's display name, or [packageName] itself if it isn't installed or has no label. */
fun PackageManager.labelOrPackage(packageName: String): String =
    runCatching { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }.getOrDefault(packageName)
