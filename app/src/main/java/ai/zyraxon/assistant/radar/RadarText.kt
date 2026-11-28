// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.radar

import java.util.Calendar
import java.util.TimeZone

/**
 * Reading a message for the things that matter in time — a date, a clock time, an amount of money —
 * without knowing which country, bank or language it came from.
 *
 * The signals used here are the ones every language shares: digits (in any script), a month name,
 * a currency sign or code, a word like "tomorrow". Nothing in this file names a bank or a wallet.
 * What a sentence *means* is left to the agent, which reads every language; this file finds the
 * numbers and the calendar so the agent starts from facts rather than from raw text.
 *
 * It uses only the JDK, so it is tested on a computer.
 */
object RadarText {

    /** Every Unicode decimal digit (Bangla, Arabic-Indic, Devanagari, Thai, …) becomes 0-9. */
    fun ascii(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (ch in '0'..'9') sb.append(ch)
            else if (Character.isDigit(ch)) sb.append(('0' + Character.digit(ch, 10)))
            else sb.append(ch)
        }
        return sb.toString()
    }

    /** Lower-case, digits unified, zero-width marks removed, whitespace collapsed. */
    fun norm(s: String): String =
        ascii(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC))
            .lowercase()
            .replace("‌", "").replace("‍", "").replace("‎", "").replace("‏", "")
            .replace(Regex("\\s+"), " ")
            .trim()

    // ------------------------------------------------------------------ calendar words

    /** Month names in many languages → month number. Longer names are listed first so "mars" is not read as "mar". */
    private val MONTHS: List<Pair<String, Int>> = run {
        val m = ArrayList<Pair<String, Int>>()
        fun add(n: Int, vararg names: String) { for (x in names) m += x to n }
        add(1, "january", "jan", "enero", "janvier", "januar", "janeiro", "gennaio", "januari", "ocak", "styczeń", "stycznia", "январь", "января", "জানুয়ারি", "জানুয়ারী", "जनवरी", "يناير", "كانون الثاني")
        add(2, "february", "feb", "febrero", "février", "fevrier", "februar", "fevereiro", "febbraio", "februari", "şubat", "luty", "lutego", "февраль", "февраля", "ফেব্রুয়ারি", "ফেব্রুয়ারী", "फरवरी", "فبراير", "شباط")
        add(3, "march", "mar", "marzo", "mars", "märz", "março", "maret", "mart", "marzec", "marca", "март", "марта", "মার্চ", "मार्च", "مارس", "آذار")
        add(4, "april", "apr", "abril", "avril", "aprile", "nisan", "kwiecień", "kwietnia", "апрель", "апреля", "এপ্রিল", "अप्रैल", "أبريل", "نيسان")
        add(5, "may", "mayo", "mai", "maio", "maggio", "mei", "mayıs", "maj", "maja", "май", "мая", "মে", "मई", "مايو", "أيار")
        add(6, "june", "jun", "junio", "juin", "juni", "junho", "giugno", "haziran", "czerwiec", "czerwca", "июнь", "июня", "জুন", "जून", "يونيو", "حزيران")
        add(7, "july", "jul", "julio", "juillet", "julho", "luglio", "juli", "temmuz", "lipiec", "lipca", "июль", "июля", "জুলাই", "जुलाई", "يوليو", "تموز")
        add(8, "august", "aug", "agosto", "août", "aout", "ağustos", "sierpień", "sierpnia", "агуст", "август", "августа", "আগস্ট", "अगस्त", "أغسطس", "آب")
        add(9, "september", "sep", "sept", "septiembre", "septembre", "setembro", "settembre", "eylül", "wrzesień", "września", "сентябрь", "сентября", "সেপ্টেম্বর", "सितंबर", "सितम्बर", "سبتمبر", "أيلول")
        add(10, "october", "oct", "octubre", "octobre", "oktober", "outubro", "ottobre", "ekim", "październik", "października", "октябрь", "октября", "অক্টোবর", "अक्टूबर", "أكتوبر", "تشرين الأول")
        add(11, "november", "nov", "noviembre", "novembre", "novembro", "kasım", "listopad", "listopada", "ноябрь", "ноября", "নভেম্বর", "नवंबर", "नवम्बर", "نوفمبر", "تشرين الثاني")
        add(12, "december", "dec", "diciembre", "décembre", "decembre", "dezember", "dezembro", "dicembre", "desember", "aralık", "grudzień", "grudnia", "декабрь", "декабря", "ডিসেম্বর", "दिसंबर", "दिसम्बर", "ديسمبر", "كانون الأول")
        m.sortedByDescending { it.first.length }
    }

    private fun monthPattern(): String = MONTHS.joinToString("|") { Regex.escape(it.first) }
    private val monthRe = monthPattern()
    private val monthMap: Map<String, Int> = MONTHS.toMap()

    /** Words for "today", "tomorrow" and "the day after tomorrow" in many languages. */
    private val TODAY = listOf("today", "tonight", "aaj", "আজ", "आज", "hoy", "aujourd'hui", "aujourd’hui", "heute", "hoje", "oggi", "bugün", "bu gün", "hari ini", "сегодня", "今天", "今日", "本日", "اليوم", "dziś", "dzisiaj", "vandaag")
    private val TOMORROW = listOf("tomorrow", "tmrw", "tmr", "আগামীকাল", "আগামি কাল", "কাল", "कल", "mañana", "manana", "demain", "morgen", "amanhã", "amanha", "domani", "yarın", "yarin", "besok", "завтра", "明天", "明日", "あした", "غدا", "غداً", "بكرة", "jutro", "morgen")
    private val DAY_AFTER = listOf("day after tomorrow", "পরশু", "परसों", "pasado mañana", "après-demain", "apres-demain", "übermorgen", "depois de amanhã", "dopodomani", "послезавтра", "后天", "後天", "明後日", "بعد غد", "pojutrze", "lusa")

    private val WEEKDAYS: Map<String, Int> = mapOf(
        "sunday" to Calendar.SUNDAY, "monday" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY, "wednesday" to Calendar.WEDNESDAY,
        "thursday" to Calendar.THURSDAY, "friday" to Calendar.FRIDAY, "saturday" to Calendar.SATURDAY,
        "domingo" to Calendar.SUNDAY, "lunes" to Calendar.MONDAY, "martes" to Calendar.TUESDAY, "miércoles" to Calendar.WEDNESDAY, "jueves" to Calendar.THURSDAY,
        "viernes" to Calendar.FRIDAY, "sábado" to Calendar.SATURDAY,
        "dimanche" to Calendar.SUNDAY, "lundi" to Calendar.MONDAY, "mardi" to Calendar.TUESDAY, "mercredi" to Calendar.WEDNESDAY, "jeudi" to Calendar.THURSDAY,
        "vendredi" to Calendar.FRIDAY, "samedi" to Calendar.SATURDAY,
        "sonntag" to Calendar.SUNDAY, "montag" to Calendar.MONDAY, "dienstag" to Calendar.TUESDAY, "mittwoch" to Calendar.WEDNESDAY, "donnerstag" to Calendar.THURSDAY,
        "freitag" to Calendar.FRIDAY, "samstag" to Calendar.SATURDAY,
        "segunda" to Calendar.MONDAY, "terça" to Calendar.TUESDAY, "quarta" to Calendar.WEDNESDAY, "quinta" to Calendar.THURSDAY, "sexta" to Calendar.FRIDAY,
        "রবিবার" to Calendar.SUNDAY, "সোমবার" to Calendar.MONDAY, "মঙ্গলবার" to Calendar.TUESDAY, "বুধবার" to Calendar.WEDNESDAY, "বৃহস্পতিবার" to Calendar.THURSDAY,
        "শুক্রবার" to Calendar.FRIDAY, "শনিবার" to Calendar.SATURDAY,
        "रविवार" to Calendar.SUNDAY, "सोमवार" to Calendar.MONDAY, "मंगलवार" to Calendar.TUESDAY, "बुधवार" to Calendar.WEDNESDAY, "गुरुवार" to Calendar.THURSDAY,
        "शुक्रवार" to Calendar.FRIDAY, "शनिवार" to Calendar.SATURDAY
    )

    private val MORNING = listOf("morning", "am", "সকাল", "भोर", "सुबह", "mañana por la", "matin", "morgens", "manhã", "mattina", "sabah", "pagi", "утра", "утро", "早上", "上午", "朝", "صباح", "صباحا")
    private val AFTERNOON = listOf("afternoon", "দুপুর", "दोपहर", "tarde", "après-midi", "nachmittag", "pomeriggio", "öğleden", "siang", "днём", "днем", "下午", "午後", "ظهر", "بعد الظهر", "বিকেল", "বিকাল")
    private val EVENING = listOf("evening", "সন্ধ্যা", "शाम", "noche", "soir", "abend", "sera", "akşam", "sore", "вечера", "вечер", "晚上", "夕方", "مساء", "مساءً", "tonight")
    private val NIGHT = listOf("night", "রাত", "रात", "nacht", "notte", "gece", "malam", "ночи", "夜", "凌晨", "ليل")

    /** A moment found in text. [allDay] means only the day was named, not a clock time. */
    data class Moment(val ms: Long, val allDay: Boolean)

    private fun cal(zone: TimeZone, ms: Long): Calendar = Calendar.getInstance(zone).also { it.timeInMillis = ms; it.firstDayOfWeek = Calendar.MONDAY }

    private fun startOfDay(zone: TimeZone, ms: Long): Long = cal(zone, ms).also {
        it.set(Calendar.HOUR_OF_DAY, 0); it.set(Calendar.MINUTE, 0); it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dayAt(zone: TimeZone, dayStart: Long, hour: Int, minute: Int): Long = cal(zone, dayStart).also {
        it.set(Calendar.HOUR_OF_DAY, hour); it.set(Calendar.MINUTE, minute); it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun hasWord(t: String, word: String): Boolean {
        if (word.any { it.code in 0x3040..0x30ff || it.code in 0x4e00..0x9fff }) return t.contains(word)
        var from = 0
        while (true) {
            val i = t.indexOf(word, from)
            if (i < 0) return false
            val before = if (i == 0) ' ' else t[i - 1]
            val after = if (i + word.length >= t.length) ' ' else t[i + word.length]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return true
            from = i + 1
        }
    }

    private data class DayHit(val dayStart: Long, val pos: Int)

    /** The day named in [t] (already normalised), or null. A written date outranks a word like "tomorrow". */
    private fun findDay(t: String, now: Long, zone: TimeZone): DayHit? {
        val today = startOfDay(zone, now)
        val c = cal(zone, now)

        // 2025-12-31
        Regex("(?<![\\d])(\\d{4})-(\\d{1,2})-(\\d{1,2})(?![\\d])").find(t)?.let { m ->
            val y = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt(); val d = m.groupValues[3].toInt()
            validDay(zone, y, mo, d)?.let { return DayHit(it, m.range.first) }
        }
        // 31/12/2025, 31-12-25, 31.12.2025   (day first unless the second number cannot be a month)
        Regex("(?<![\\d])(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})(?![\\d])").find(t)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
            val (d, mo) = if (b > 12 && a <= 12) b to a else a to b
            validDay(zone, y, mo, d)?.let { return DayHit(it, m.range.first) }
        }
        // 12 December 2025 / 12th Dec / 12 de diciembre de 2025
        Regex("(?<![\\d])(\\d{1,2})(?:st|nd|rd|th|er|º|ª|\\.)?\\s*(?:of|de|del|di|da|do)?\\s*($monthRe)(?![\\p{L}])(?:\\s*(?:,|de|del)?\\s*(\\d{4}))?").find(t)?.let { m ->
            val mo = monthMap[m.groupValues[2]] ?: 0
            val yr = m.groupValues[3].toIntOrNull()
            resolve(zone, now, yr, mo, m.groupValues[1].toInt())?.let { return DayHit(it, m.range.first) }
        }
        // December 12, 2025 / Dec 12
        Regex("(?<![\\p{L}])($monthRe)\\s*(\\d{1,2})(?:st|nd|rd|th)?(?![\\d])(?:\\s*,?\\s*(\\d{4}))?").find(t)?.let { m ->
            val mo = monthMap[m.groupValues[1]] ?: 0
            val yr = m.groupValues[3].toIntOrNull()
            resolve(zone, now, yr, mo, m.groupValues[2].toInt())?.let { return DayHit(it, m.range.first) }
        }
        // 12月5日 (Chinese / Japanese)
        Regex("(\\d{1,2})月(\\d{1,2})[日号號]").find(t)?.let { m ->
            resolve(zone, now, null, m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { return DayHit(it, m.range.first) }
        }
        // 31/12 (no year)
        Regex("(?<![\\d/.\\-])(\\d{1,2})/(\\d{1,2})(?![\\d/.\\-])").find(t)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            val (d, mo) = if (b > 12 && a <= 12) b to a else a to b
            if (mo in 1..12 && d in 1..31) resolve(zone, now, null, mo, d)?.let { return DayHit(it, m.range.first) }
        }

        for (w in DAY_AFTER) { val i = indexOfWord(t, w); if (i >= 0) return DayHit(addDays(zone, today, 2), i) }
        for (w in TOMORROW) { val i = indexOfWord(t, w); if (i >= 0) return DayHit(addDays(zone, today, 1), i) }
        for (w in TODAY) { val i = indexOfWord(t, w); if (i >= 0) return DayHit(today, i) }
        // a weekday: the next one (today counts only when no earlier hit exists)
        var best: DayHit? = null
        for ((name, dow) in WEEKDAYS) {
            val i = indexOfWord(t, name)
            if (i >= 0 && (best == null || i < best.pos)) {
                var delta = (dow - c.get(Calendar.DAY_OF_WEEK) + 7) % 7
                if (delta == 0) delta = 7
                best = DayHit(addDays(zone, today, delta), i)
            }
        }
        return best
    }

    private fun indexOfWord(t: String, word: String): Int {
        if (word.any { it.code in 0x3040..0x30ff || it.code in 0x4e00..0x9fff }) return t.indexOf(word)
        var from = 0
        while (true) {
            val i = t.indexOf(word, from)
            if (i < 0) return -1
            val before = if (i == 0) ' ' else t[i - 1]
            val after = if (i + word.length >= t.length) ' ' else t[i + word.length]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return i
            from = i + 1
        }
    }

    private fun addDays(zone: TimeZone, dayStart: Long, n: Int): Long = cal(zone, dayStart).also { it.add(Calendar.DAY_OF_MONTH, n) }.timeInMillis

    private fun validDay(zone: TimeZone, y: Int, mo: Int, d: Int): Long? {
        if (mo !in 1..12 || d !in 1..31 || y !in 2000..2100) return null
        val c = Calendar.getInstance(zone); c.isLenient = false
        return try { c.clear(); c.set(y, mo - 1, d, 0, 0, 0); c.timeInMillis } catch (_: Exception) { null }
    }

    /**
     * A day with a month but maybe no year. Without a year the nearest sensible one is taken: this year,
     * unless that is more than 30 days gone, in which case next year. A bill that was due two weeks ago
     * stays "overdue" instead of jumping to next year.
     */
    private fun resolve(zone: TimeZone, now: Long, year: Int?, mo: Int, d: Int): Long? {
        if (mo !in 1..12 || d !in 1..31) return null
        if (year != null) return validDay(zone, year, mo, d)
        val y = cal(zone, now).get(Calendar.YEAR)
        val thisYear = validDay(zone, y, mo, d) ?: return null
        return if (thisYear < now - 30L * 86_400_000L) (validDay(zone, y + 1, mo, d) ?: thisYear) else thisYear
    }

    /** A clock time near [pos]: "17:30", "5pm", "বিকেল ৫টা", "17h", "17 Uhr", "下午5点". Returns minutes since midnight. */
    private fun findClock(t: String): Int? {
        fun period(): Int { // 0 none, 1 morning, 2 afternoon/evening/night
            for (w in AFTERNOON) if (hasWord(t, w)) return 2
            for (w in EVENING) if (hasWord(t, w)) return 2
            for (w in NIGHT) if (hasWord(t, w)) return 2
            for (w in MORNING) if (w != "am" && hasWord(t, w)) return 1
            return 0
        }
        // 17:30, 5:30pm, 5.30 pm
        Regex("(?<![\\d:./\\-])(\\d{1,2})[:.](\\d{2})(?![\\d])\\s*(a\\.?m\\.?|p\\.?m\\.?)?").find(t)?.let { m ->
            var h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
            if (h in 0..23 && mi in 0..59) {
                val ap = m.groupValues[3].replace(".", "")
                if (ap == "pm" && h < 12) h += 12
                if (ap == "am" && h == 12) h = 0
                if (ap.isEmpty()) {
                    val p = period()
                    if (p == 2 && h in 1..11) h += 12
                    if (p == 1 && h == 12) h = 0
                }
                return h * 60 + mi
            }
        }
        // 5pm, 5 p.m.
        Regex("(?<![\\d:./\\-])(\\d{1,2})\\s*(a\\.?m\\.?|p\\.?m\\.?)(?![\\p{L}])").find(t)?.let { m ->
            var h = m.groupValues[1].toInt()
            if (h in 1..12) {
                val ap = m.groupValues[2].replace(".", "")
                if (ap == "pm" && h < 12) h += 12
                if (ap == "am" && h == 12) h = 0
                return h * 60
            }
        }
        // 5টা, 5 बजे, 17h, 17 uhr, 5点, 5時, 5 saat
        Regex("(?<![\\d:./\\-])(\\d{1,2})\\s*(টায়|টা|ঘটিকায়|ঘটিকা|बजे|बजकर|uhr|h(?![\\p{L}])|点|點|時|时|ч(?![\\p{L}]))").find(t)?.let { m ->
            var h = m.groupValues[1].toInt()
            if (h in 0..24) {
                val p = period()
                if (p == 2 && h in 1..11) h += 12
                if (p == 1 && h == 12) h = 0
                return (h % 24) * 60
            }
        }
        return null
    }

    /**
     * The moment a message points at, or null when it names none.
     * A day with no clock time comes back [Moment.allDay]. A clock time with no day means the next time
     * that clock reads that hour.
     */
    fun findMoment(text: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Moment? {
        val t = norm(text)
        val day = findDay(t, nowMs, zone)
        val clock = findClock(t)
        if (day == null && clock == null) return null
        if (day == null) {
            val today = startOfDay(zone, nowMs)
            val c = clock!!
            val at = dayAt(zone, today, c / 60, c % 60)
            return Moment(if (at > nowMs) at else addDays(zone, at, 1), false)
        }
        if (clock == null) return Moment(day.dayStart, true)
        return Moment(dayAt(zone, day.dayStart, clock / 60, clock % 60), false)
    }

    // ------------------------------------------------------------------ money

    /** An amount of money found in text: the number as written and its currency as written. */
    data class Money(val amount: String, val currency: String)

    private val SYMBOLS = "\\$€£¥₹৳₽₺₩₫₦₱₪฿₴₸₼₾֏₲₡₭₮₨₿"

    /** ISO codes of the currencies people actually transact in; a three-letter word that is not here is not money. */
    private val CODES = setOf(
        "USD", "EUR", "GBP", "JPY", "CNY", "RMB", "INR", "BDT", "PKR", "LKR", "NPR", "AED", "SAR", "QAR", "KWD", "BHD", "OMR", "JOD", "ILS", "EGP", "TRY", "RUB", "UAH",
        "KZT", "PLN", "CZK", "HUF", "RON", "BGN", "SEK", "NOK", "DKK", "CHF", "ISK", "CAD", "AUD", "NZD", "SGD", "HKD", "TWD", "KRW", "THB", "VND", "IDR", "MYR", "PHP",
        "BRL", "MXN", "ARS", "CLP", "COP", "PEN", "UYU", "NGN", "KES", "GHS", "ZAR", "TZS", "UGX", "ETB", "MAD", "DZD", "TND", "XOF", "XAF", "IRR", "IQD", "AFN", "MMK",
        "KHR", "LAK", "MNT", "UZS", "GEL", "AMD", "AZN", "BYN", "RSD"
    )

    private val WORD_CURRENCY: Map<String, String> = mapOf(
        "tk" to "BDT", "taka" to "BDT", "টাকা" to "BDT", "৳" to "BDT",
        "dollar" to "USD", "dollars" to "USD", "usd" to "USD", "bucks" to "USD",
        "euro" to "EUR", "euros" to "EUR", "yuan" to "CNY", "元" to "CNY", "块" to "CNY", "円" to "JPY", "yen" to "JPY",
        "rupee" to "Rs", "rupees" to "Rs", "rs" to "Rs", "rs." to "Rs", "रुपये" to "Rs", "रुपए" to "Rs", "₹" to "INR",
        "pesos" to "peso", "reais" to "BRL", "real" to "BRL", "rand" to "ZAR", "dirham" to "AED", "dirhams" to "AED",
        "riyal" to "riyal", "ريال" to "riyal", "درهم" to "AED", "دينار" to "dinar", "lira" to "TRY", "лир" to "TRY", "руб" to "RUB", "рублей" to "RUB", "рубля" to "RUB", "ringgit" to "MYR",
        "baht" to "THB", "ruble" to "RUB", "rubles" to "RUB"
    )

    private fun cleanNumber(raw: String): String? {
        var s = raw.trim().trim('.', ',', ' ')
        if (s.isEmpty() || !s.any { it.isDigit() }) return null
        s = s.replace(" ", "").replace(" ", "")
        val lastDot = s.lastIndexOf('.'); val lastComma = s.lastIndexOf(',')
        val decPos = maxOf(lastDot, lastComma)
        val out: String
        if (decPos >= 0 && s.length - decPos - 1 in 1..2) {
            // the last separator is a decimal mark when 1–2 digits follow it
            val intPart = s.substring(0, decPos).replace(".", "").replace(",", "")
            out = intPart + "." + s.substring(decPos + 1)
        } else {
            out = s.replace(".", "").replace(",", "")
        }
        return out.takeIf { it.toDoubleOrNull() != null && it != "." }
    }

    /** Every amount in [text], in order. Numbers that are not money (a date, a time, a code) are not returned. */
    fun findMoney(text: String): List<Money> {
        val t = ascii(text)
        val out = ArrayList<Money>()
        val num = "(\\d{1,3}(?:[ ,.\\u00a0]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)"
        // symbol first: $12.50, ৳ 1,200
        for (m in Regex("([$SYMBOLS])\\s?$num").findAll(t)) {
            val n = cleanNumber(m.groupValues[2]) ?: continue
            out += Money(n, WORD_CURRENCY[m.groupValues[1]] ?: m.groupValues[1])
        }
        // code or word before: USD 12.50, Tk 500, Rs. 300
        for (m in Regex("(?<![\\p{L}])([A-Za-z]{2,5}\\.?|[\\u0980-\\u09ff]+|[\\u0900-\\u097f]+)\\s?$num").findAll(t)) {
            val w = m.groupValues[1]
            val key = w.lowercase().trimEnd('.')
            val code = if (w.uppercase() in CODES) w.uppercase() else WORD_CURRENCY[key] ?: WORD_CURRENCY[w.lowercase()]
            if (code == null) continue
            val n = cleanNumber(m.groupValues[2]) ?: continue
            out += Money(n, code)
        }
        // code or word after: 12.50 USD, 500 টাকা, 300 euros, 120元
        for (m in Regex("$num\\s?(?<![\\p{L}])([A-Za-z]{2,6}\\.?|[\\u0980-\\u09ff]+|[\\u0900-\\u097f]+|元|块|円|руб(?:лей|ля)?|ريال|درهم)").findAll(t)) {
            val w = m.groupValues[2]
            val key = w.lowercase().trimEnd('.')
            val code = if (w.uppercase() in CODES) w.uppercase() else WORD_CURRENCY[key] ?: WORD_CURRENCY[w]
            if (code == null) continue
            val n = cleanNumber(m.groupValues[1]) ?: continue
            out += Money(n, code)
        }
        // CJK after-number currency with no space (120元) is caught above because \s? is optional.
        return out.distinctBy { it.amount + "|" + it.currency }
    }

    // ------------------------------------------------------------------ noise

    private val OTP_WORDS = listOf(
        "otp", "one-time", "one time", "verification code", "security code", "passcode", "login code", "auth code", "2fa", "pin",
        "ওটিপি", "কোড", "ओटीपी", "सत्यापन", "código", "codigo", "verificación", "verification", "vérification", "bestätigungscode", "code de", "kod", "doğrulama", "код", "验证码", "認証コード", "確認コード", "رمز", "kode", "verifikasi", "codice"
    )
    private val SHARE_WORDS = listOf("do not share", "don't share", "never share", "শেয়ার করবেন না", "किसी से साझा न", "no compartas", "ne partagez pas", "nicht weitergeben", "não compartilhe", "paylaşmayın", "не сообщайте", "请勿", "共有しない", "لا تشارك", "jangan bagikan", "non condividere")

    /** True for a one-time code or a security message: it is never stored. */
    fun isSecret(text: String): Boolean {
        val t = norm(text)
        val hasCode = Regex("(?<![\\d])\\d{4,8}(?![\\d])").containsMatchIn(t)
        if (!hasCode) return false
        if (SHARE_WORDS.any { t.contains(it) }) return true
        return OTP_WORDS.any { hasWord(t, it) } && !Regex("(?<![\\d])\\d{9,}").containsMatchIn(t)
    }

    private val PROMO_WORDS = listOf(
        "unsubscribe", "% off", "percent off", "sale", "discount", "coupon", "promo", "cashback", "limited time", "win a", "free gift", "offer ends", "deal of",
        "ছাড়", "অফার", "ডিসকাউন্ট", "ক্যাশব্যাক", "ऑफर", "छूट", "oferta", "descuento", "promoción", "promotion", "réduction", "rabatt", "angebot", "desconto", "promoção", "indirim", "kampanya", "скидка", "акция", "промокод", "优惠", "折扣", "セール", "割引", "خصم", "عرض", "diskon", "promo", "sconto", "offerta"
    )

    /** True for advertising: it can still be seen by the agent, but it never becomes a reminder by itself. */
    fun isPromo(text: String): Boolean {
        val t = norm(text)
        var hits = 0
        for (w in PROMO_WORDS) if (t.contains(w)) hits++
        return hits >= 1
    }

    fun hasCue(text: String, cues: Collection<String>): Boolean {
        val t = norm(text)
        return cues.any { hasWord(t, norm(it)) }
    }

    fun cueCount(text: String, cues: Collection<String>): Int {
        val t = norm(text)
        return cues.count { hasWord(t, norm(it)) }
    }
}
