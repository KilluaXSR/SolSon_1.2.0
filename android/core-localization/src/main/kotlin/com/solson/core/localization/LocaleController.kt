package com.solson.core.localization

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.solson.core.model.AppLanguage
import java.text.DateFormat
import java.util.Date
import java.util.Locale

object LocaleController {
    fun applyLanguage(language: AppLanguage) {
        val targetTags = language.tag
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (!current.equals(targetTags, ignoreCase = true)) {
            AppCompatDelegate.setApplicationLocales(
                LocaleListCompat.forLanguageTags(targetTags)
            )
        }
    }

    fun formatTimestamp(epochMillis: Long, language: AppLanguage): String {
        val locale = if (language == AppLanguage.AR) Locale.forLanguageTag("ar") else Locale.US
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
            .format(Date(epochMillis))
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val mib = bytes / (1024.0 * 1024.0)
        return if (mib >= 1024.0) {
            String.format(Locale.US, "%.2f GiB", mib / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MiB", mib)
        }
    }
}
