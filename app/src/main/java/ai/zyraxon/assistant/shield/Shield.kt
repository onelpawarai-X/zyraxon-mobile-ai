// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.shield

import ai.zyraxon.assistant.radar.RadarText

enum class Risk { SAFE, CAUTION, DANGER }

/** What the shield thinks of a message: a level, a score, the reasons (stable codes) and the links it found. */
data class Verdict(val risk: Risk, val score: Int, val reasons: List<String>, val links: List<String>)

/**
 * Reads a message, call note or screen text and says whether it looks like a scam.
 *
 * It judges the way a careful person does: by what is being asked (a code, money, an install, a quick
 * decision), who claims to be asking, and where the link really goes. The word lists cover many languages
 * at once and nothing in them is tied to one country, bank or app. It uses only the JDK, so it is tested
 * on a computer.
 */
object Shield {

    private val BOUNDED = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    /** Latin words match as whole words ("pin" is not "spinning"); other scripts match as written. */
    private fun hit(t: String, w: String): Boolean {
        if (w.isEmpty()) return false
        if (!w.all { it.code < 128 }) return t.contains(w)
        val r = BOUNDED.getOrPut(w) { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])") }
        return r.containsMatchIn(t)
    }
    private fun has(t: String, words: List<String>) = words.any { hit(t, it) }
    private fun count(t: String, words: List<String>) = words.count { hit(t, it) }

    /** Phrases that say the opposite of a request ("do not share your code"): removed before reading. */
    private val NEGATED = listOf(
        "do not share", "don't share", "never share", "do not disclose", "do not give", "don't give", "never give", "do not tell", "never tell",
        "শেয়ার করবেন না", "কাউকে বলবেন না", "কাউকে দেবেন না", "किसी से साझा न करें", "किसी को न बताएं", "no compartas", "no lo compartas", "ne partagez pas", "ne communiquez jamais",
        "nicht weitergeben", "teilen sie niemals", "não compartilhe", "paylaşmayın", "не сообщайте", "не передавайте", "请勿告诉", "请勿泄露", "共有しないでください", "لا تشارك", "jangan bagikan", "non condividere"
    )

    private val URGENCY = listOf(
        "urgent", "immediately", "right now", "within 24 hours", "within 1 hour", "last warning", "final notice", "act now", "expires today", "will be suspended", "will be blocked", "will be closed", "will be deactivated",
        "জরুরি", "এখনই", "এখুনি", "ব্লক হয়ে যাবে", "বন্ধ হয়ে যাবে", "तुरंत", "अभी", "ब्लॉक हो जाएगा", "urgente", "inmediatamente", "ahora mismo", "será bloqueada", "immédiatement", "dernier avertissement", "sofort", "dringend",
        "imediatamente", "agora mesmo", "hemen", "acil", "срочно", "немедленно", "будет заблокирован", "立即", "马上", "紧急", "すぐに", "至急", "عاجل", "فورا", "فوراً", "segera", "sekarang juga", "subito"
    )

    private val CODE_WORDS = listOf(
        "otp", "pin", "password", "passcode", "cvv", "card number", "verification code", "security code", "login code", "secret code", "seed phrase", "recovery phrase", "private key", "mpin",
        "ওটিপি", "পিন", "পাসওয়ার্ড", "কোড", "ओटीपी", "पिन", "पासवर्ड", "contraseña", "código", "mot de passe", "passwort", "senha", "şifre", "пароль", "код", "密码", "验证码", "パスワード", "暗証番号", "كلمة المرور", "رمز", "kata sandi", "kode", "password dimenticata"
    )
    private val ASK_WORDS = listOf(
        "send", "share", "tell", "give", "provide", "reply with", "confirm", "enter", "read out", "forward", "verify", "update your",
        "পাঠান", "বলুন", "দিন", "জানান", "ভেরিফাই", "भेजें", "बताएं", "दें", "envía", "envie", "dime", "proporciona", "comunica", "envoyez", "donnez", "communiquez", "senden sie", "geben sie", "nennen sie", "gönder", "söyle", "verin",
        "отправьте", "сообщите", "назовите", "продиктуйте", "发送", "告诉", "提供", "送信", "教えて", "أرسل", "اعطني", "قل", "kirim", "berikan", "sebutkan", "invia", "comunica"
    )

    private val MONEY = listOf(
        "send money", "transfer", "wire", "western union", "moneygram", "gift card", "itunes card", "google play card", "steam card", "bitcoin", "btc", "usdt", "crypto", "processing fee", "customs fee", "clearance fee",
        "advance payment", "registration fee", "pay a fee", "pay the fee", "release fee", "bail", "ransom", "investment", "guaranteed return", "double your", "recharge",
        "টাকা পাঠান", "ট্রান্সফার", "ফি দিন", "ক্রিপ্টো", "বিনিয়োগ", "पैसे भेजें", "शुल्क", "envía dinero", "transferencia", "tarjeta de regalo", "tarifa", "envoyez de l'argent", "carte cadeau", "frais", "überweisen", "geschenkkarte", "gebühr",
        "transferir", "cartão presente", "taxa", "para gönder", "hediye kartı", "ücret", "переведите", "подарочная карта", "комиссия", "转账", "汇款", "礼品卡", "手续费", "振込", "ギフトカード", "手数料", "حوالة", "بطاقة هدية", "رسوم", "transfer uang", "kartu hadiah", "biaya", "bonifico", "carta regalo", "commissione"
    )

    private val PRIZE = listOf(
        "you have won", "you won", "winner", "lottery", "prize", "congratulations", "reward points", "selected for", "claim your", "free iphone", "inheritance", "unclaimed",
        "বিজয়ী", "লটারি", "পুরস্কার", "অভিনন্দন", "जीत", "इनाम", "लॉटरी", "ganaste", "ganador", "premio", "lotería", "vous avez gagné", "gagnant", "gewonnen", "gewinner", "ganhou", "prêmio", "kazandınız", "çekiliş",
        "вы выиграли", "выигрыш", "лотерея", "中奖", "恭喜", "抽奖", "当選", "おめでとう", "ربحت", "جائزة", "menang", "hadiah", "vincitore", "hai vinto"
    )

    private val IMPERSONATION = listOf(
        "your account", "your bank", "bank account", "kyc", "customer care", "customer support", "support team", "security team", "fraud department", "police", "cyber crime", "court", "tax office", "revenue", "customs",
        "courier", "parcel", "delivery failed", "package", "microsoft support", "apple support", "your card", "wallet", "your sim", "your number will", "electricity", "government", "ministry",
        "আপনার অ্যাকাউন্ট", "কাস্টমার কেয়ার", "পুলিশ", "আদালত", "কুরিয়ার", "পার্সেল", "आपका खाता", "केवाईसी", "पुलिस", "कूरियर", "su cuenta", "su banco", "policía", "paquete", "votre compte", "votre banque", "colis", "ihr konto", "ihre bank", "polizei", "paket",
        "sua conta", "seu banco", "polícia", "encomenda", "hesabınız", "bankanız", "polis", "kargo", "ваш счет", "ваша карта", "полиция", "посылка", "您的账户", "银行", "警察", "快递", "口座", "銀行", "警察", "宅配", "حسابك", "بنكك", "الشرطة", "طرد", "akun anda", "bank anda", "polisi", "paket", "il tuo conto", "la tua banca", "pacco"
    )

    private val REMOTE = listOf("anydesk", "teamviewer", "quicksupport", "rustdesk", "ammyy", "remote access", "remote support", "screen share", "install this app", "download the app", "install the apk", "অ্যাপ ইনস্টল", "ऐप इंस्टॉल", "instala la app", "installez l'application", "app installieren", "instale o aplicativo", "uygulamayı yükle", "установите приложение", "安装", "インストール", "ثبت التطبيق", "pasang aplikasi")

    private val FAMILY = listOf(
        "new number", "lost my phone", "broke my phone", "this is my new", "hi mom", "hi mum", "hi dad", "mom it's me", "i'm in trouble", "i am in trouble", "had an accident", "i was arrested", "in hospital", "don't tell anyone",
        "আমার নতুন নম্বর", "ফোন হারিয়ে", "বিপদে পড়েছি", "দুর্ঘটনা", "मेरा नया नंबर", "फोन खो गया", "मुसीबत में", "mi nuevo número", "perdí mi teléfono", "estoy en problemas", "mon nouveau numéro", "j'ai perdu mon téléphone", "meine neue nummer", "handy verloren", "meu novo número", "perdi meu celular",
        "yeni numaram", "telefonumu kaybettim", "мой новый номер", "потерял телефон", "我的新号码", "手机丢了", "新しい番号", "رقمي الجديد", "فقدت هاتفي", "nomor baru saya", "ponsel saya hilang"
    )

    private val SHORTENERS = listOf("bit.ly", "tinyurl.com", "t.co", "cutt.ly", "rb.gy", "is.gd", "ow.ly", "buff.ly", "shorturl.at", "tiny.cc", "rebrand.ly", "s.id", "t.ly", "lnkd.in", "goo.gl", "wa.me/message")
    private val BAD_TLDS = setOf("xyz", "top", "click", "icu", "cfd", "sbs", "buzz", "cam", "rest", "zip", "mov", "gq", "tk", "ml", "cf", "ga", "work", "monster", "quest", "bond", "lol", "fit", "loan", "country", "stream", "download", "men", "party", "review", "date")
    private val SLD = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go")
    private val BRANDS = listOf("paypal", "amazon", "google", "apple", "microsoft", "netflix", "facebook", "instagram", "whatsapp", "telegram", "dhl", "fedex", "usps", "ups", "visa", "mastercard", "binance", "coinbase", "alibaba", "paytm", "phonepe", "revolut", "wise", "stripe", "airbnb", "booking", "uber", "linkedin", "twitter", "tiktok", "samsung", "huawei")

    private val URL = Regex("""(?i)\b((?:https?://|www\.)[^\s<>"')]+|[a-z0-9][a-z0-9\-]*(?:\.[a-z0-9\-]+)*\.(?:com|net|org|info|xyz|top|click|icu|cfd|sbs|buzz|cam|rest|zip|mov|gq|tk|ml|cf|ga|work|site|online|link|live|me|co|io|app|shop|store|vip|club|biz|in|bd|pk|uk|us|ru|cn|ng|ke|br|mx|de|fr|es|it|tr|id|ph)(?:/[^\s<>"')]*)?)""")

    fun links(text: String): List<String> = URL.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.distinct().toList()

    /** host of a link, lower-case, without port or credentials. */
    fun host(link: String): String {
        var s = link.lowercase().removePrefix("https://").removePrefix("http://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        if (s.contains('@')) s = s.substringAfterLast('@')
        return s.substringBefore(':').removePrefix("www.")
    }

    /** The part of a host a person registers: "login.paypal.com.evil.xyz" → "evil.xyz", "shop.example.co.uk" → "example.co.uk". */
    fun registrable(host: String): String {
        val p = host.split('.').filter { it.isNotEmpty() }
        if (p.size <= 2) return host
        val n = if (p[p.size - 2] in SLD && p.last().length == 2) 3 else 2
        return p.takeLast(n).joinToString(".")
    }

    /** Reasons a single link looks wrong. */
    fun linkReasons(link: String): List<String> {
        val out = ArrayList<String>()
        val raw = link.lowercase()
        val h = host(link)
        if (h.isEmpty()) return out
        if (SHORTENERS.any { raw.contains(it) }) out += "short-link"
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)) out += "ip-link"
        if (h.contains("xn--")) out += "lookalike-characters"
        if (raw.substringBefore('?').let { it.contains('@') && it.startsWith("http") }) out += "hidden-destination"
        if (raw.substringBefore('?').endsWith(".apk")) out += "apk-download"
        val reg = registrable(h); val tld = reg.substringAfterLast('.')
        if (tld in BAD_TLDS) out += "risky-domain-ending"
        if (h.count { it == '-' } >= 3 || h.count { it.isDigit() } >= 5) out += "odd-address"
        for (b in BRANDS) {
            val label = reg.substringBefore('.')
            if (h.contains(b) && label != b && !reg.startsWith("$b.")) { out += "pretends-to-be-$b"; break }
        }
        return out
    }

    private val LABELS = mapOf(
        "urgency" to "Pushes you to act at once",
        "asks-for-code" to "Asks you to hand over a code, PIN or password",
        "asks-for-money" to "Asks for a payment, fee, gift card or crypto",
        "prize" to "Promises a prize or windfall",
        "impersonation" to "Claims to be a bank, authority or delivery service",
        "remote-access" to "Wants you to install an app or give remote access",
        "family-emergency" to "Looks like a relative in trouble from a new number",
        "unknown-sender" to "Comes from a number or name you do not know",
        "short-link" to "Hides where its link goes", "ip-link" to "Link is a bare number address", "lookalike-characters" to "Link uses look-alike characters",
        "hidden-destination" to "Link hides its real destination", "apk-download" to "Link downloads an app file", "risky-domain-ending" to "Link ends in a domain often used for scams",
        "odd-address" to "Link address looks machine-made"
    )

    /** A plain English line for a reason code (the app localizes it for the person). */
    fun label(code: String): String =
        LABELS[code] ?: if (code.startsWith("pretends-to-be-")) "Link imitates ${code.removePrefix("pretends-to-be-")} but is not its address" else code

    /** True when the text is a genuine one-time-code message: it warns against sharing, links nowhere and asks nothing. */
    private fun plainCodeMessage(raw: String, t: String, links: List<String>): Boolean =
        RadarText.isSecret(raw) && links.isEmpty() && !has(t, MONEY) && !has(t, REMOTE)

    fun analyze(text: String, sender: String = "", knownContact: Boolean = false): Verdict {
        val raw = text.take(4000)
        var t = RadarText.norm(raw)
        val links = links(raw)
        if (plainCodeMessage(raw, t, links)) return Verdict(Risk.SAFE, 0, emptyList(), links)
        for (n in NEGATED) t = t.replace(RadarText.norm(n), " ")
        val reasons = LinkedHashSet<String>()
        var score = 0
        fun add(code: String, w: Int) { if (reasons.add(code)) score += w }

        if (has(t, URGENCY)) add("urgency", 15)
        val codeAsk = has(t, CODE_WORDS) && has(t, ASK_WORDS)
        if (codeAsk) add("asks-for-code", 40)
        val money = count(t, MONEY)
        if (money > 0) add("asks-for-money", if (money >= 2) 35 else 25)
        if (has(t, PRIZE)) add("prize", 25)
        if (has(t, IMPERSONATION)) add("impersonation", 15)
        if (has(t, REMOTE)) add("remote-access", 40)
        if (has(t, FAMILY)) add("family-emergency", if (money > 0) 40 else 25)
        for (l in links) for (r in linkReasons(l)) add(r, when (r) { "apk-download" -> 35; "short-link", "ip-link", "hidden-destination", "lookalike-characters" -> 20; else -> 18 })
        if (!knownContact && sender.isNotBlank() && sender.any { it.isLetter() } && !sender.contains(' ')) add("unknown-sender", 5)
        // Messages from people you know are judged more gently, except when they ask for money or a code.
        if (knownContact && !codeAsk && money == 0) score = score / 2
        // Several weak signs together are as telling as one strong one.
        if (reasons.size >= 4) score += 15
        if ("urgency" in reasons && ("asks-for-money" in reasons || "asks-for-code" in reasons || links.isNotEmpty())) score += 15
        val s = score.coerceIn(0, 100)
        val risk = when { s >= 60 -> Risk.DANGER; s >= 30 -> Risk.CAUTION; else -> Risk.SAFE }
        return Verdict(risk, s, reasons.toList(), links)
    }

    /** One line a person can read at a glance, in English; the app localizes the labels. */
    fun summary(v: Verdict): String = v.reasons.take(3).joinToString("; ") { label(it) }
}
