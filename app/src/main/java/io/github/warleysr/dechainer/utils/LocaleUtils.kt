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

    /** True for an app locale saved as Arabic without a numbering system (before Western digits). */
    fun needsWesternDigits(appLocaleTags: String): Boolean {
        val primary = appLocaleTags.substringBefore(',').trim()
        return Locale.forLanguageTag(primary).language == "ar" && "-u-nu-" !in primary
    }

    /**
     * Moves an app locale saved as plain Arabic (picked before Western digits, or in Android's per-app
     * language settings) to [appLocaleTag], so numbers match the strings. A phone just following an
     * Arabic system language is left alone, since pinning the app to Arabic would change behaviour.
     */
    fun ensureWesternDigits(context: Context) {
        val saved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags().orEmpty()
        } else {
            AppCompatDelegate.getApplicationLocales().toLanguageTags()
        }
        if (needsWesternDigits(saved)) setLocale(context, "ar")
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
