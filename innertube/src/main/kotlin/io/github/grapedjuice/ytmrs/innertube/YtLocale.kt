package io.github.grapedjuice.ytmrs.innertube

/** The language (`hl`) and country (`gl`) YouTube Music answers in. */
data class YtLocale(val hl: String = "en", val gl: String = "US") {
    companion object {
        val ENGLISH = YtLocale("en", "US")

        private val LANGUAGES = setOf(
            "af", "am", "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "da", "de", "el", "en", "en-GB", "en-IN",
            "es", "es-419", "es-US", "et", "eu", "fa", "fi", "fil", "fr", "fr-CA", "gl", "gu", "hi", "hr", "hu", "hy",
            "id", "is", "it", "iw", "ja", "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn", "mr",
            "ms", "my", "ne", "nl", "no", "or", "pa", "pl", "pt", "pt-PT", "ro", "ru", "si", "sk", "sl", "sq", "sr",
            "sr-Latn", "sv", "sw", "ta", "te", "th", "tr", "uk", "ur", "uz", "vi", "zh-CN", "zh-HK", "zh-TW", "zu",
        )

        private val COUNTRIES = setOf(
            "AE", "AR", "AT", "AU", "AZ", "BA", "BD", "BE", "BG", "BH", "BO", "BR", "BY", "CA", "CH", "CL", "CO", "CR",
            "CY", "CZ", "DE", "DK", "DO", "DZ", "EC", "EE", "EG", "ES", "FI", "FR", "GB", "GE", "GH", "GR", "GT", "HK",
            "HN", "HR", "HU", "ID", "IE", "IL", "IN", "IQ", "IS", "IT", "JM", "JO", "JP", "KE", "KH", "KR", "KW", "KZ",
            "LA", "LB", "LI", "LK", "LT", "LU", "LV", "LY", "MA", "ME", "MK", "MT", "MX", "MY", "NG", "NI", "NL", "NO",
            "NP", "NZ", "OM", "PA", "PE", "PG", "PH", "PK", "PL", "PR", "PT", "PY", "QA", "RO", "RS", "RU", "SA", "SE",
            "SG", "SI", "SK", "SN", "SV", "TH", "TN", "TR", "TW", "TZ", "UA", "UG", "US", "UY", "VE", "VN", "YE", "ZA",
            "ZW",
        )

        /** Codes YouTube Music does not know fall back to English / United States, each on its own. */
        fun fromCodes(hl: String?, gl: String?): YtLocale = YtLocale(
            hl = hl?.takeIf { it in LANGUAGES } ?: "en",
            gl = gl?.takeIf { it in COUNTRIES } ?: "US",
        )

        /**
         * From a system language and country ("pt", "BR"; "zh", "TW"; "he", "IL"), mapped to
         * the codes YouTube Music uses.
         */
        fun fromSystem(language: String, country: String, script: String = ""): YtLocale {
            val lang = when (language) {
                "he" -> "iw"
                "nb", "nn" -> "no"
                "tl" -> "fil"
                "in" -> "id"
                else -> language
            }
            val candidates = buildList {
                if (lang == "zh") {
                    add(
                        when {
                            script == "Hant" || country == "TW" -> "zh-TW"
                            country == "HK" || country == "MO" -> "zh-HK"
                            else -> "zh-CN"
                        },
                    )
                }
                if (lang == "sr" && script == "Latn") add("sr-Latn")
                if (lang == "pt" && country != "BR" && country.isNotEmpty()) add("pt-PT")
                if (lang == "es" && country != "ES" && country.isNotEmpty()) add(if (country == "US") "es-US" else "es-419")
                if (country.isNotEmpty()) add("$lang-$country")
                add(lang)
            }
            return fromCodes(candidates.firstOrNull { it in LANGUAGES }, country)
        }
    }
}
