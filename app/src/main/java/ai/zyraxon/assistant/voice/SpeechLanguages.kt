// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.voice

/**
 * The official speech language lists.
 *
 * [stt] is what the microphone can listen in (34 languages, one default locale
 * each). [tts] is what the website's text-to-speech endpoint can speak (75
 * languages, 322 neural voices, both genders). The pickers read these lists and
 * nothing else, so no junk entry can appear in either.
 */
object SpeechLanguages {

    data class Stt(val code: String, val locale: String, val name: String, val native: String)

    data class Voice(val id: String, val female: Boolean) {
        /** "bn-BD-NabanitaNeural" -> "Nabanita". */
        val label: String get() = id.substringAfterLast('-').removeSuffix("Neural").ifBlank { id }

        /** "zh-CN-liaoning-XiaobeiNeural" -> "zh-CN-liaoning". */
        val locale: String get() = id.substringBeforeLast('-')
    }

    data class Tts(val code: String, val name: String, val locales: List<String>, val voices: List<Voice>)

    private fun v(s: String) = s.split(';').filter { it.isNotBlank() }.map { Voice(it.dropLast(2), it.endsWith("|F")) }

    val stt: List<Stt> = listOf(
        Stt("bn", "bn-BD", "Bengali", "বাংলা"),
        Stt("en", "en-US", "English", "English"),
        Stt("hi", "hi-IN", "Hindi", "हिन्दी"),
        Stt("ur", "ur-PK", "Urdu", "اردو"),
        Stt("ar", "ar-SA", "Arabic", "العربية"),
        Stt("es", "es-ES", "Spanish", "Español"),
        Stt("fr", "fr-FR", "French", "Français"),
        Stt("de", "de-DE", "German", "Deutsch"),
        Stt("it", "it-IT", "Italian", "Italiano"),
        Stt("pt", "pt-BR", "Portuguese", "Português"),
        Stt("ru", "ru-RU", "Russian", "Русский"),
        Stt("uk", "uk-UA", "Ukrainian", "Українська"),
        Stt("nl", "nl-NL", "Dutch", "Nederlands"),
        Stt("pl", "pl-PL", "Polish", "Polski"),
        Stt("sv", "sv-SE", "Swedish", "Svenska"),
        Stt("tr", "tr-TR", "Turkish", "Türkçe"),
        Stt("fa", "fa-IR", "Persian", "فارسی"),
        Stt("he", "he-IL", "Hebrew", "עברית"),
        Stt("el", "el-GR", "Greek", "Ελληνικά"),
        Stt("th", "th-TH", "Thai", "ไทย"),
        Stt("vi", "vi-VN", "Vietnamese", "Tiếng Việt"),
        Stt("id", "id-ID", "Indonesian", "Indonesia"),
        Stt("ta", "ta-IN", "Tamil", "தமிழ்"),
        Stt("te", "te-IN", "Telugu", "తెలుగు"),
        Stt("ml", "ml-IN", "Malayalam", "മലയാളം"),
        Stt("kn", "kn-IN", "Kannada", "ಕನ್ನಡ"),
        Stt("gu", "gu-IN", "Gujarati", "ગુજરાતી"),
        Stt("pa", "pa-IN", "Punjabi", "ਪੰਜਾਬੀ"),
        Stt("mr", "mr-IN", "Marathi", "मराठी"),
        Stt("ne", "ne-NP", "Nepali", "नेपाली"),
        Stt("si", "si-LK", "Sinhala", "සිංහල"),
        Stt("zh", "zh-CN", "Chinese", "中文"),
        Stt("ja", "ja-JP", "Japanese", "日本語"),
        Stt("ko", "ko-KR", "Korean", "한국어"),
    )

    val tts: List<Tts> = listOf(
        Tts("af", "Afrikaans", listOf("af-ZA"), v("af-ZA-AdriNeural|F;af-ZA-WillemNeural|M")),
        Tts("am", "Amharic", listOf("am-ET"), v("am-ET-AmehaNeural|M;am-ET-MekdesNeural|F")),
        Tts("ar", "Arabic", listOf("ar-AE", "ar-BH", "ar-DZ", "ar-EG", "ar-IQ", "ar-JO", "ar-KW", "ar-LB", "ar-LY", "ar-MA", "ar-OM", "ar-QA", "ar-SA", "ar-SY", "ar-TN", "ar-YE"), v("ar-AE-FatimaNeural|F;ar-AE-HamdanNeural|M;ar-BH-AliNeural|M;ar-BH-LailaNeural|F;ar-DZ-AminaNeural|F;ar-DZ-IsmaelNeural|M;ar-EG-SalmaNeural|F;ar-EG-ShakirNeural|M;ar-IQ-BasselNeural|M;ar-IQ-RanaNeural|F;ar-JO-SanaNeural|F;ar-JO-TaimNeural|M;ar-KW-FahedNeural|M;ar-KW-NouraNeural|F;ar-LB-LaylaNeural|F;ar-LB-RamiNeural|M;ar-LY-ImanNeural|F;ar-LY-OmarNeural|M;ar-MA-JamalNeural|M;ar-MA-MounaNeural|F;ar-OM-AbdullahNeural|M;ar-OM-AyshaNeural|F;ar-QA-AmalNeural|F;ar-QA-MoazNeural|M;ar-SA-HamedNeural|M;ar-SA-ZariyahNeural|F;ar-SY-AmanyNeural|F;ar-SY-LaithNeural|M;ar-TN-HediNeural|M;ar-TN-ReemNeural|F;ar-YE-MaryamNeural|F;ar-YE-SalehNeural|M")),
        Tts("az", "Azerbaijani", listOf("az-AZ"), v("az-AZ-BabekNeural|M;az-AZ-BanuNeural|F")),
        Tts("bg", "Bulgarian", listOf("bg-BG"), v("bg-BG-BorislavNeural|M;bg-BG-KalinaNeural|F")),
        Tts("bn", "Bengali", listOf("bn-BD", "bn-IN"), v("bn-BD-NabanitaNeural|F;bn-BD-PradeepNeural|M;bn-IN-BashkarNeural|M;bn-IN-TanishaaNeural|F")),
        Tts("bs", "Bosnian", listOf("bs-BA"), v("bs-BA-GoranNeural|M;bs-BA-VesnaNeural|F")),
        Tts("ca", "Catalan", listOf("ca-ES"), v("ca-ES-EnricNeural|M;ca-ES-JoanaNeural|F")),
        Tts("cs", "Czech", listOf("cs-CZ"), v("cs-CZ-AntoninNeural|M;cs-CZ-VlastaNeural|F")),
        Tts("cy", "Welsh", listOf("cy-GB"), v("cy-GB-AledNeural|M;cy-GB-NiaNeural|F")),
        Tts("da", "Danish", listOf("da-DK"), v("da-DK-ChristelNeural|F;da-DK-JeppeNeural|M")),
        Tts("de", "German", listOf("de-AT", "de-CH", "de-DE"), v("de-AT-IngridNeural|F;de-AT-JonasNeural|M;de-CH-JanNeural|M;de-CH-LeniNeural|F;de-DE-ChristophNeural|M;de-DE-TanjaNeural|F")),
        Tts("el", "Greek", listOf("el-GR"), v("el-GR-AthinaNeural|F;el-GR-NestorasNeural|M")),
        Tts("en", "English", listOf("en-AU", "en-CA", "en-GB", "en-HK", "en-IE", "en-IN", "en-KE", "en-NG", "en-NZ", "en-PH", "en-SG", "en-TZ", "en-US", "en-ZA"), v("en-AU-NatashaNeural|F;en-AU-WilliamMultilingualNeural|M;en-CA-ClaraNeural|F;en-CA-LiamNeural|M;en-GB-LibbyNeural|F;en-GB-MaisieNeural|F;en-GB-RyanNeural|M;en-GB-SoniaNeural|F;en-GB-ThomasNeural|M;en-HK-SamNeural|M;en-HK-YanNeural|F;en-IE-ConnorNeural|M;en-IE-EmilyNeural|F;en-IN-NeerjaExpressiveNeural|F;en-IN-NeerjaNeural|F;en-IN-PrabhatNeural|M;en-KE-AsiliaNeural|F;en-KE-ChilembaNeural|M;en-NG-AbeoNeural|M;en-NG-EzinneNeural|F;en-NZ-MitchellNeural|M;en-NZ-MollyNeural|F;en-PH-JamesNeural|M;en-PH-RosaNeural|F;en-SG-LunaNeural|F;en-SG-WayneNeural|M;en-TZ-ElimuNeural|M;en-TZ-ImaniNeural|F;en-US-AnaNeural|F;en-US-AndrewMultilingualNeural|M;en-US-AndrewNeural|M;en-US-AriaNeural|F;en-US-AvaMultilingualNeural|F;en-US-AvaNeural|F;en-US-BrianMultilingualNeural|M;en-US-BrianNeural|M;en-US-ChristopherNeural|M;en-US-EmmaMultilingualNeural|F;en-US-EmmaNeural|F;en-US-EricNeural|M;en-US-GuyNeural|M;en-US-JennyNeural|F;en-US-MichelleNeural|F;en-US-RogerNeural|M;en-US-SteffanNeural|M;en-ZA-LeahNeural|F;en-ZA-LukeNeural|M")),
        Tts("es", "Spanish", listOf("es-AR", "es-BO", "es-CL", "es-CO", "es-CR", "es-CU", "es-DO", "es-EC", "es-ES", "es-GQ", "es-GT", "es-HN", "es-MX", "es-NI", "es-PA", "es-PE", "es-PR", "es-PY", "es-SV", "es-US", "es-UY", "es-VE"), v("es-AR-ElenaNeural|F;es-AR-TomasNeural|M;es-BO-MarceloNeural|M;es-BO-SofiaNeural|F;es-CL-CatalinaNeural|F;es-CL-LorenzoNeural|M;es-CO-GonzaloNeural|M;es-CO-SalomeNeural|F;es-CR-JuanNeural|M;es-CR-MariaNeural|F;es-CU-BelkysNeural|F;es-CU-ManuelNeural|M;es-DO-EmilioNeural|M;es-DO-RamonaNeural|F;es-EC-AndreaNeural|F;es-EC-LuisNeural|M;es-ES-AlvaroNeural|M;es-ES-ElviraNeural|F;es-ES-XimenaNeural|F;es-GQ-JavierNeural|M;es-GQ-TeresaNeural|F;es-GT-AndresNeural|M;es-GT-MartaNeural|F;es-HN-CarlosNeural|M;es-HN-KarlaNeural|F;es-MX-DaliaNeural|F;es-MX-JorgeNeural|M;es-NI-FedericoNeural|M;es-NI-YolandaNeural|F;es-PA-MargaritaNeural|F;es-PA-RobertoNeural|M;es-PE-AlexNeural|M;es-PE-CamilaNeural|F;es-PR-KarinaNeural|F;es-PR-VictorNeural|M;es-PY-MarioNeural|M;es-PY-TaniaNeural|F;es-SV-LorenaNeural|F;es-SV-RodrigoNeural|M;es-US-AlonsoNeural|M;es-US-PalomaNeural|F;es-UY-MateoNeural|M;es-UY-ValentinaNeural|F;es-VE-PaolaNeural|F;es-VE-SebastianNeural|M")),
        Tts("et", "Estonian", listOf("et-EE"), v("et-EE-AnuNeural|F;et-EE-KertNeural|M")),
        Tts("fa", "Persian", listOf("fa-IR"), v("fa-IR-DilaraNeural|F;fa-IR-FaridNeural|M")),
        Tts("fi", "Finnish", listOf("fi-FI"), v("fi-FI-HarriNeural|M;fi-FI-NooraNeural|F")),
        Tts("fil", "Filipino", listOf("fil-PH"), v("fil-PH-AngeloNeural|M;fil-PH-BlessicaNeural|F")),
        Tts("fr", "French", listOf("fr-BE", "fr-CA", "fr-CH", "fr-FR"), v("fr-BE-CharlineNeural|F;fr-BE-GerardNeural|M;fr-CA-AntoineNeural|M;fr-CA-JeanNeural|M;fr-CA-SylvieNeural|F;fr-CA-ThierryNeural|M;fr-CH-ArianeNeural|F;fr-CH-FabriceNeural|M;fr-FR-YvesNeural|M;fr-FR-YvetteNeural|F")),
        Tts("ga", "Irish", listOf("ga-IE"), v("ga-IE-ColmNeural|M;ga-IE-OrlaNeural|F")),
        Tts("gl", "Galician", listOf("gl-ES"), v("gl-ES-RoiNeural|M;gl-ES-SabelaNeural|F")),
        Tts("gu", "Gujarati", listOf("gu-IN"), v("gu-IN-DhwaniNeural|F;gu-IN-NiranjanNeural|M")),
        Tts("he", "Hebrew", listOf("he-IL"), v("he-IL-AvriNeural|M;he-IL-HilaNeural|F")),
        Tts("hi", "Hindi", listOf("hi-IN"), v("hi-IN-MadhurNeural|M;hi-IN-SwaraNeural|F")),
        Tts("hr", "Croatian", listOf("hr-HR"), v("hr-HR-GabrijelaNeural|F;hr-HR-SreckoNeural|M")),
        Tts("hu", "Hungarian", listOf("hu-HU"), v("hu-HU-NoemiNeural|F;hu-HU-TamasNeural|M")),
        Tts("id", "Indonesian", listOf("id-ID"), v("id-ID-ArdiNeural|M;id-ID-GadisNeural|F")),
        Tts("is", "Icelandic", listOf("is-IS"), v("is-IS-GudrunNeural|F;is-IS-GunnarNeural|M")),
        Tts("it", "Italian", listOf("it-IT"), v("it-IT-DiegoNeural|M;it-IT-ElsaNeural|F;it-IT-GiuseppeMultilingualNeural|M;it-IT-IsabellaNeural|F")),
        Tts("iu", "Inuktitut", listOf("iu-Cans-CA", "iu-Latn-CA"), v("iu-Cans-CA-SiqiniqNeural|F;iu-Cans-CA-TaqqiqNeural|M;iu-Latn-CA-SiqiniqNeural|F;iu-Latn-CA-TaqqiqNeural|M")),
        Tts("ja", "Japanese", listOf("ja-JP"), v("ja-JP-KeitaNeural|M;ja-JP-NanamiNeural|F")),
        Tts("jv", "Javanese", listOf("jv-ID"), v("jv-ID-DimasNeural|M;jv-ID-SitiNeural|F")),
        Tts("ka", "Georgian", listOf("ka-GE"), v("ka-GE-EkaNeural|F;ka-GE-GiorgiNeural|M")),
        Tts("kk", "Kazakh", listOf("kk-KZ"), v("kk-KZ-AigulNeural|F;kk-KZ-DauletNeural|M")),
        Tts("km", "Khmer", listOf("km-KH"), v("km-KH-PisethNeural|M;km-KH-SreymomNeural|F")),
        Tts("kn", "Kannada", listOf("kn-IN"), v("kn-IN-GaganNeural|M;kn-IN-SapnaNeural|F")),
        Tts("ko", "Korean", listOf("ko-KR"), v("ko-KR-HyunsuMultilingualNeural|M;ko-KR-InJoonNeural|M;ko-KR-SunHiNeural|F")),
        Tts("lo", "Lao", listOf("lo-LA"), v("lo-LA-ChanthavongNeural|M;lo-LA-KeomanyNeural|F")),
        Tts("lt", "Lithuanian", listOf("lt-LT"), v("lt-LT-LeonasNeural|M;lt-LT-OnaNeural|F")),
        Tts("lv", "Latvian", listOf("lv-LV"), v("lv-LV-EveritaNeural|F;lv-LV-NilsNeural|M")),
        Tts("mk", "Macedonian", listOf("mk-MK"), v("mk-MK-AleksandarNeural|M;mk-MK-MarijaNeural|F")),
        Tts("ml", "Malayalam", listOf("ml-IN"), v("ml-IN-MidhunNeural|M;ml-IN-SobhanaNeural|F")),
        Tts("mn", "Mongolian", listOf("mn-MN"), v("mn-MN-BataaNeural|M;mn-MN-YesuiNeural|F")),
        Tts("mr", "Marathi", listOf("mr-IN"), v("mr-IN-AarohiNeural|F;mr-IN-ManoharNeural|M")),
        Tts("ms", "Malay", listOf("ms-MY"), v("ms-MY-OsmanNeural|M;ms-MY-YasminNeural|F")),
        Tts("mt", "Maltese", listOf("mt-MT"), v("mt-MT-GraceNeural|F;mt-MT-JosephNeural|M")),
        Tts("my", "Burmese", listOf("my-MM"), v("my-MM-NilarNeural|F;my-MM-ThihaNeural|M")),
        Tts("nb", "Norwegian", listOf("nb-NO"), v("nb-NO-FinnNeural|M;nb-NO-PernilleNeural|F")),
        Tts("ne", "Nepali", listOf("ne-NP"), v("ne-NP-HemkalaNeural|F;ne-NP-SagarNeural|M")),
        Tts("nl", "Dutch", listOf("nl-BE", "nl-NL"), v("nl-BE-ArnaudNeural|M;nl-BE-DenaNeural|F;nl-NL-ColetteNeural|F;nl-NL-FennaNeural|F;nl-NL-MaartenNeural|M")),
        Tts("pl", "Polish", listOf("pl-PL"), v("pl-PL-MarekNeural|M;pl-PL-ZofiaNeural|F")),
        Tts("ps", "Pashto", listOf("ps-AF"), v("ps-AF-GulNawazNeural|M;ps-AF-LatifaNeural|F")),
        Tts("pt", "Portuguese", listOf("pt-BR", "pt-PT"), v("pt-BR-AntonioNeural|M;pt-BR-FranciscaNeural|F;pt-BR-ThalitaMultilingualNeural|F;pt-PT-DuarteNeural|M;pt-PT-RaquelNeural|F")),
        Tts("ro", "Romanian", listOf("ro-RO"), v("ro-RO-AlinaNeural|F;ro-RO-EmilNeural|M")),
        Tts("ru", "Russian", listOf("ru-RU"), v("ru-RU-DmitryNeural|M;ru-RU-SvetlanaNeural|F")),
        Tts("si", "Sinhala", listOf("si-LK"), v("si-LK-SameeraNeural|M;si-LK-ThiliniNeural|F")),
        Tts("sk", "Slovak", listOf("sk-SK"), v("sk-SK-LukasNeural|M;sk-SK-ViktoriaNeural|F")),
        Tts("sl", "Slovenian", listOf("sl-SI"), v("sl-SI-PetraNeural|F;sl-SI-RokNeural|M")),
        Tts("so", "Somali", listOf("so-SO"), v("so-SO-MuuseNeural|M;so-SO-UbaxNeural|F")),
        Tts("sq", "Albanian", listOf("sq-AL"), v("sq-AL-AnilaNeural|F;sq-AL-IlirNeural|M")),
        Tts("sr", "Serbian", listOf("sr-RS"), v("sr-RS-NicholasNeural|M;sr-RS-SophieNeural|F")),
        Tts("su", "Sundanese", listOf("su-ID"), v("su-ID-JajangNeural|M;su-ID-TutiNeural|F")),
        Tts("sv", "Swedish", listOf("sv-SE"), v("sv-SE-MattiasNeural|M;sv-SE-SofieNeural|F")),
        Tts("sw", "Swahili", listOf("sw-KE", "sw-TZ"), v("sw-KE-RafikiNeural|M;sw-KE-ZuriNeural|F;sw-TZ-DaudiNeural|M;sw-TZ-RehemaNeural|F")),
        Tts("ta", "Tamil", listOf("ta-IN", "ta-LK", "ta-MY", "ta-SG"), v("ta-IN-PallaviNeural|F;ta-IN-ValluvarNeural|M;ta-LK-KumarNeural|M;ta-LK-SaranyaNeural|F;ta-MY-KaniNeural|F;ta-MY-SuryaNeural|M;ta-SG-AnbuNeural|M;ta-SG-VenbaNeural|F")),
        Tts("te", "Telugu", listOf("te-IN"), v("te-IN-MohanNeural|M;te-IN-ShrutiNeural|F")),
        Tts("th", "Thai", listOf("th-TH"), v("th-TH-NiwatNeural|M;th-TH-PremwadeeNeural|F")),
        Tts("tr", "Turkish", listOf("tr-TR"), v("tr-TR-AhmetNeural|M;tr-TR-EmelNeural|F")),
        Tts("uk", "Ukrainian", listOf("uk-UA"), v("uk-UA-OstapNeural|M;uk-UA-PolinaNeural|F")),
        Tts("ur", "Urdu", listOf("ur-IN", "ur-PK"), v("ur-IN-GulNeural|F;ur-IN-SalmanNeural|M;ur-PK-AsadNeural|M;ur-PK-UzmaNeural|F")),
        Tts("uz", "Uzbek", listOf("uz-UZ"), v("uz-UZ-MadinaNeural|F;uz-UZ-SardorNeural|M")),
        Tts("vi", "Vietnamese", listOf("vi-VN"), v("vi-VN-HoaiMyNeural|F;vi-VN-NamMinhNeural|M")),
        Tts("zh", "Chinese", listOf("zh-CN", "zh-CN-liaoning", "zh-CN-shaanxi", "zh-HK", "zh-TW"), v("zh-CN-XiaoxiaoNeural|F;zh-CN-XiaoyiNeural|F;zh-CN-YunjianNeural|M;zh-CN-YunxiNeural|M;zh-CN-YunxiaNeural|M;zh-CN-YunyangNeural|M;zh-CN-liaoning-XiaobeiNeural|F;zh-CN-shaanxi-XiaoniNeural|F;zh-HK-HiuGaaiNeural|F;zh-HK-HiuMaanNeural|F;zh-HK-WanLungNeural|M;zh-TW-HsiaoChenNeural|F;zh-TW-HsiaoYuNeural|F;zh-TW-YunJheNeural|M")),
        Tts("zu", "Zulu", listOf("zu-ZA"), v("zu-ZA-ThandoNeural|F;zu-ZA-ThembaNeural|M")),
    )

    /** The default listening locale for a language code or tag, or null when the mic cannot listen in it. */
    fun sttLocaleFor(tag: String): String? {
        val lang = tag.substringBefore('-').lowercase()
        return stt.firstOrNull { it.locale.equals(tag, true) }?.locale ?: stt.firstOrNull { it.code == lang }?.locale
    }

    /** The speaking language for a code or tag, or null. */
    fun ttsFor(tag: String): Tts? {
        val lang = tag.substringBefore('-').lowercase()
        return tts.firstOrNull { it.code == lang }
    }

    /** Every official voice, flattened. */
    val allVoices: List<Pair<Tts, Voice>> by lazy { tts.flatMap { l -> l.voices.map { l to it } } }
}
