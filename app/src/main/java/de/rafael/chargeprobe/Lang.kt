package de.rafael.chargeprobe

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The text in the language in use. Both languages stand side by side where the text is used. */
fun tr(en: String, de: String): String = if (Lang.german) de else en

/** German or English: what the phone is set to, unless chosen in the settings. */
object Lang {
    /** Compose state, so the screens follow at once. */
    var german by mutableStateOf(false)
        private set
    /** "" for the phone's language, else "de" or "en". */
    var choice by mutableStateOf("")
        private set

    val locale: Locale get() = if (german) Locale.GERMAN else Locale.ENGLISH
    val day: DateTimeFormatter get() = DateTimeFormatter.ofPattern(tr("EEE d MMM", "EEE d. MMM"), locale)

    private fun prefs(c: Context) = c.getSharedPreferences("language", Context.MODE_PRIVATE)

    fun load(c: Context) = use(prefs(c).getString("choice", "")!!)

    fun choose(c: Context, tag: String) {
        prefs(c).edit().putString("choice", tag).apply()
        use(tag)
    }

    fun use(tag: String) {
        choice = tag
        german = tag.ifEmpty { Resources.getSystem().configuration.locales[0].language } == "de"
    }
}

/** Sets the language before any screen or reminder needs it. */
class LangApp : Application() {
    override fun onCreate() { super.onCreate(); Lang.load(this) }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); Lang.load(this) }
}
