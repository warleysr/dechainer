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

    /**
     * The app locale tag for a language picked in the app. Arabic uses Western digits (1, 2, 3), as the
     * Arabic strings do, so numbers Android formats into them match.
     */
    fun appLocaleTag(languageCode: String): String = if (languageCode == "ar") "ar-u-nu-latn" else languageCode

    fun setLocale(context: Context, languageCode: String) {
        val tag = appLocaleTag(languageCode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags(tag)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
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
