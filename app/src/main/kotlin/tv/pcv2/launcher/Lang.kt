package tv.pcv2.launcher

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** The language of whoever is signed in. "" follows the TV. */
object Lang {
    val CHOICES = listOf("", "tr", "en")
    var tag = ""

    /** [base] with texts in the current language. */
    fun of(base: Context): Context =
        if (tag.isEmpty()) base
        else base.createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
}
