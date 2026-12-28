package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.content.res.Resources
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.YtLocale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What YouTube Music answers with: its language and country (the phone's unless picked) and
 * Restricted mode. Read once off the main thread; [loaded] completes then.
 */
class ContentPrefs(context: Context, private val api: InnerTube) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("content", Context.MODE_PRIVATE) }
    val loaded = CompletableDeferred<Unit>()

    /** The picked language code, or "" for the phone's. */
    private val _language = MutableStateFlow("")
    val language: StateFlow<String> = _language.asStateFlow()

    /** The picked country code, or "" for the phone's. */
    private val _country = MutableStateFlow("")
    val country: StateFlow<String> = _country.asStateFlow()

    private val _restricted = MutableStateFlow(false)
    val restricted: StateFlow<Boolean> = _restricted.asStateFlow()

    private val _podcasts = MutableStateFlow(false)

    /** Podcasts are listed: a feed of them on Home, shows and episodes in search, saved shows in the Library. */
    val podcasts: StateFlow<Boolean> = _podcasts.asStateFlow()

    /** Bumped when a change means pages should load again. */
    private val _epoch = MutableStateFlow(0)
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    init {
        scope.launch {
            _language.value = prefs.getString(LANGUAGE, "").orEmpty()
            _country.value = prefs.getString(COUNTRY, "").orEmpty()
            _restricted.value = prefs.getBoolean(RESTRICTED, false)
            _podcasts.value = prefs.getBoolean(PODCASTS, false)
            apply()
            loaded.complete(Unit)
        }
    }

    /** The phone's own language and country, as YouTube Music codes. */
    fun system(): YtLocale {
        val l = Resources.getSystem().configuration.locales[0]
        return YtLocale.fromSystem(l.language, l.country, l.script)
    }

    private fun apply() {
        val sys = system()
        api.locale = YtLocale.fromCodes(_language.value.ifEmpty { sys.hl }, _country.value.ifEmpty { sys.gl })
        api.restricted = _restricted.value
        Podcasts.shown = _podcasts.value
    }

    fun setLanguage(code: String) = set(_language, code, LANGUAGE)

    fun setCountry(code: String) = set(_country, code, COUNTRY)

    private fun set(flow: MutableStateFlow<String>, code: String, key: String) {
        if (flow.value == code) return
        flow.value = code
        apply()
        _epoch.value++
        scope.launch { prefs.edit { putString(key, code) } }
    }

    fun setRestricted(on: Boolean) {
        if (_restricted.value == on) return
        _restricted.value = on
        apply()
        _epoch.value++
        scope.launch { prefs.edit { putBoolean(RESTRICTED, on) } }
    }

    fun setPodcasts(on: Boolean) {
        if (_podcasts.value == on) return
        _podcasts.value = on
        apply()
        _epoch.value++
        scope.launch { prefs.edit { putBoolean(PODCASTS, on) } }
    }

    companion object {
        private const val LANGUAGE = "language"
        private const val COUNTRY = "country"
        private const val RESTRICTED = "restricted"
        private const val PODCASTS = "podcasts"

        /** The languages offered, as YouTube Music codes (the names come from the system). */
        val LANGUAGES = listOf(
            "ar", "bn", "cs", "da", "de", "el", "en", "en-GB", "es", "es-419", "fa", "fi", "fil", "fr", "hi", "hu", "id",
            "it", "iw", "ja", "ko", "ms", "nl", "no", "pl", "pt", "pt-PT", "ro", "ru", "sv", "sw", "ta", "th", "tr",
            "uk", "ur", "vi", "zh-CN", "zh-TW",
        )

        val COUNTRIES = listOf(
            "AR", "AU", "AT", "BE", "BR", "CA", "CL", "CO", "CZ", "DE", "DK", "EG", "ES", "FI", "FR", "GB", "GR", "HK",
            "HU", "ID", "IE", "IL", "IN", "IT", "JP", "KE", "KR", "MX", "MY", "NG", "NL", "NO", "NZ", "PE", "PH", "PK",
            "PL", "PT", "RO", "RU", "SA", "SE", "SG", "TH", "TR", "TW", "UA", "US", "VN", "ZA",
        )
    }
}
