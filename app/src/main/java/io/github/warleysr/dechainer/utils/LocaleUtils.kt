package io.github.warleysr.dechainer.utils

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import io.github.warleysr.dechainer.data.CalendarDisguiseManager
import java.util.Locale

object LocaleUtils {

    fun setLocale(context: Context, languageCode: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags(languageCode)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(languageCode))
        }
        if (CalendarDisguiseManager.isEnabled(context)) {
            CalendarDisguiseManager.syncLauncherAlias(context, languageCode)
        }
    }

    fun getLocale(context: Context): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
                .ifEmpty { Locale.getDefault().language }
        } else {
            AppCompatDelegate.getApplicationLocales().toLanguageTags()
                .ifEmpty { Locale.getDefault().language }
        }
    }
}
