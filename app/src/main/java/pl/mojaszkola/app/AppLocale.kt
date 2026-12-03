package pl.mojaszkola.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

internal object AppLocale {
    private const val PREFS = "mojaszkola_language"
    private const val KEY_LANGUAGE = "language"
    const val POLISH = "pl"
    const val UKRAINIAN = "uk"
    fun language(context: Context): String = resolveLanguage(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null))

    internal fun resolveLanguage(storedLanguage: String?): String =
        if (storedLanguage == UKRAINIAN) UKRAINIAN else POLISH

    internal fun isSupportedLanguage(language: String): Boolean =
        language == POLISH || language == UKRAINIAN
    fun setLanguage(context: Context, language: String) {
        require(isSupportedLanguage(language))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANGUAGE, language).apply()
        Locale.setDefault(Locale(language))
        (context as? Activity)?.recreate()
    }
    fun wrap(context: Context): Context {
        val locale = Locale(language(context))
        Locale.setDefault(locale)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }
}
