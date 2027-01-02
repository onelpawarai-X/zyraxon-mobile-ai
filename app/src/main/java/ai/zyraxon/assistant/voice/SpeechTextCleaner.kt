// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.voice

/**
 * Prepares model text for natural human-like speech.
 *
 * 1. Speaks URLs naturally: Instead of spelling out raw http/slash/dot,
 *    converts URLs into natural spoken phrases like "ইউটিউব লিঙ্ক", "গুগল ড্রাইভ লিঙ্ক",
 *    or "ওয়েবসাইট লিঙ্ক". Markdown links [Title](url) speak the natural title.
 * 2. Strips internal tool markers, gear emojis, and JSON payloads.
 * 3. Strips raw code blocks and technical file paths.
 * 4. Strips markdown headers, bullet symbols, and list indices so speech flows conversationally.
 * 5. Strips formal message sign-offs and letter endings (e.g. ধন্যবাদান্তে, ইতি).
 * 6. Strips markdown formatting symbols, asterisks, hashtags, and noisy emoji.
 */
object SpeechTextCleaner {

    private val PROTOCOL_URL = Regex("(?i)\\b(?:https?://|ftp://|www\\.)[^\\s<>\"']+")

    private val NAMED_SERVICES = listOf(
        Regex("(?i)\\bhttps?://(?:www\\.)?(?:m\\.)?youtube\\.com/\\S+|https?://youtu\\.be/\\S+") to "ইউটিউব লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?facebook\\.com/\\S+|https?://fb\\.watch/\\S+") to "ফেসবুক লিঙ্ক",
        Regex("(?i)\\bhttps?://drive\\.google\\.com/\\S+") to "গুগল ড্রাইভ লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?google\\.com/\\S+") to "গুগল লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?github\\.com/\\S+") to "গিটহাব লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?instagram\\.com/\\S+") to "ইনস্টাগ্রাম লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?(?:twitter\\.com|x\\.com)/\\S+") to "টুইটার লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?wikipedia\\.org/\\S+") to "উইকিপিডিয়া লিঙ্ক",
        Regex("(?i)\\bhttps?://(?:www\\.)?zyraxon[^\\s/]*\\S*") to "জাইরাক্সন লিঙ্ক"
    )

    private val FILE_PATH = Regex("(?:/[a-zA-Z0-9._-]+){2,}")

    fun clean(text: String): String {
        if (text.isBlank()) return ""
        var out = text

        // 1. Drop tool lines: lines starting with gear icon ⚙ or tool indicators
        out = out.replace(Regex("(?m)^[ \\t]*\\u2699\\uFE0F?.*$"), " ")
        out = out.replace(Regex("(?i)<tool_call>[\\s\\S]*?(?:</tool_call>|$)"), " ")
        out = out.replace(Regex("(?i)\\[tool:[^\\]]*\\]"), " ")

        // 2. Drop fenced code blocks (even unclosed at stream end)
        out = out.replace(Regex("```[\\s\\S]*?(?:```|$)"), " ")

        // 3. Drop inline code spans
        out = out.replace(Regex("`[^`]*`"), " ")
        out = out.replace(Regex("`.*$"), " ") // Unclosed trailing backtick

        // 4. Transform markdown images and links
        out = out.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), " ")
        // Markdown link [Label](url): speak the label naturally
        out = out.replace(Regex("\\[([^\\]]+)\\]\\((?:https?://[^)]+)\\)")) { match ->
            val label = match.groupValues[1].trim()
            if (!label.startsWith("http", ignoreCase = true) && !label.startsWith("www.", ignoreCase = true)) {
                label
            } else {
                "ওয়েবসাইটের লিঙ্ক"
            }
        }

        // 5. Convert known service URLs into natural spoken names
        for ((pattern, spokenName) in NAMED_SERVICES) {
            out = out.replace(pattern, spokenName)
        }

        // 6. Generic remaining URLs: extract domain or speak natural "ওয়েবসাইটের লিঙ্ক"
        out = out.replace(PROTOCOL_URL) { match ->
            val url = match.value
            val domainMatch = Regex("(?i)https?://(?:www\\.)?([a-zA-Z0-9-]+)\\.").find(url)
            if (domainMatch != null) {
                "${domainMatch.groupValues[1]} ওয়েবসাইটের লিঙ্ক"
            } else {
                "ওয়েবসাইটের লিঙ্ক"
            }
        }

        // 7. Drop raw file paths
        out = out.replace(FILE_PATH, " ")

        // 8. Drop markdown headers (e.g. ### Header)
        out = out.replace(Regex("(?m)^[ \\t]*#+[ \\t]*"), " ")

        // 9. Drop list counters (e.g. 1. or ১. or 1) so it flows conversationally
        out = out.replace(Regex("(?m)^[ \\t]*[\\d১-৯]+[\\.\\)][ \\t]+"), " ")
        out = out.replace(Regex("(?m)^[ \\t]*[-*•◦·][ \\t]+"), " ")

        // 10. Drop formal letter sign-offs at the end
        out = out.replace(Regex("(?is)(?:\\n\\s*|\\A\\s*)(?:ধন্যবাদান্তে|শুভেচ্ছান্তে|ধন্যবাদ|ইতি|আপনার বিশ্বস্ত|Best regards|Sincerely|Thanks)[,।\\s]*\\n*.*$"), "")

        // 11. Drop markdown formatting symbols
        out = out.replace(Regex("[#*_>~|\\\\{}\\[\\]^]"), " ")

        // 12. Drop invisible characters, variation selectors, tag characters and emoji.
        //     The emoji are dropped by block, never by "does it look like an emoji":
        //     a keycap (U+20E3) and the older dingbats (U+203C, U+2049, U+2122,
        //     U+2139, U+2934, U+2935, U+3030, U+303D, U+3297, U+3299) sit outside the
        //     pictograph ranges, so each one was spoken aloud as its own name.
        out = out.replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]"), "")
        out = out.replace(Regex("[\\uFE00-\\uFE0F]"), "")
        out = out.replace(
            Regex("[\\u203C\\u2049\\u20E3\\u2122\\u2139\\u2934\\u2935\\u3030\\u303D\\u3297\\u3299]"),
            ""
        )
        out = out.replace(Regex("[\\u2190-\\u21FF\\u2300-\\u27BF\\u2B00-\\u2BFF]"), "")
        out = out.replace(Regex("[\\u2600-\\u26FF\\u2700-\\u27BF]"), "")
        // Emoji above the BMP. This was written as a surrogate-pair class
        // ("[\\uD83C-\\uD83E][\\uDC00-\\uDFFF]"), which never matches: a Kotlin Regex
        // is java.util.regex, and a bare surrogate pair is not folded into one code
        // point there, so every astral emoji (😀 🎉 👍 🚀) reached the voice endpoint
        // and was read aloud as its name. Matching by code point is what works.
        out = out.replace(Regex("[\\x{1F000}-\\x{1FAFF}]"), "")
        // Tag characters (a subdivision flag is a base plus these) and the variation
        // selectors supplement.
        out = out.replace(Regex("[\\x{E0020}-\\x{E007F}\\x{E0100}-\\x{E01EF}]"), "")

        // Normalize spaces and punctuation
        out = out.replace(Regex("[ \\t\\r\\n]+"), " ")
        out = out.replace(Regex(" +([।,.?!;])"), "$1")
        out = out.trim()
        return if (BANGLA.containsMatchIn(out)) banglaSpeech(out) else out
    }

    private val BANGLA = Regex("[\\u0980-\\u09FF]")
    private val BN_DIGITS = "০১২৩৪৫৬৭৮৯"
    private val THOUSANDS = Regex("(\\d),(?=\\d{3}(?!\\d))")
    private val TAKA = Regex("৳\\s?(\\d[\\d.]*)")
    private val DOLLAR = Regex("\\$\\s?(\\d[\\d.]*)")
    private val PERCENT = Regex("(\\d)\\s?%")
    private val ACRONYMS = listOf(
        Regex("\\bAI\\b") to "এআই",
        Regex("\\bAPI\\b") to "এপিআই",
        Regex("\\bAPK\\b") to "এপিকে",
        Regex("\\bURL\\b") to "ইউআরএল",
        Regex("\\bUI\\b") to "ইউআই",
        Regex("\\bPDF\\b") to "পিডিএফ",
        Regex("\\bSMS\\b") to "এসএমএস",
        Regex("\\bOTP\\b") to "ওটিপি",
        Regex("\\bGB\\b") to "জিবি",
        Regex("\\bMB\\b") to "এমবি",
        Regex("(?i)\\bwi-?fi\\b") to "ওয়াইফাই",
        Regex("\\bOK\\b") to "ঠিক আছে"
    )

    /**
     * Makes a Bangla sentence read the way it is said: numbers become Bangla
     * digits (so the Bangla voice reads them as Bangla numbers, not English),
     * money and percent are spoken with their words, and common Latin acronyms
     * get their Bangla reading. Text with no Bangla in it is left alone.
     */
    private fun banglaSpeech(text: String): String {
        var out = text
        var prev: String
        do { prev = out; out = out.replace(THOUSANDS, "$1") } while (out != prev)
        out = out.replace(TAKA) { "${it.groupValues[1]} টাকা" }
        out = out.replace(DOLLAR) { "${it.groupValues[1]} ডলার" }
        out = out.replace(PERCENT) { "${it.groupValues[1]} শতাংশ" }
        for ((re, word) in ACRONYMS) out = re.replace(out, word)
        val sb = StringBuilder(out.length)
        for (ch in out) sb.append(if (ch in '0'..'9') BN_DIGITS[ch - '0'] else ch)
        return sb.toString()
    }
}
