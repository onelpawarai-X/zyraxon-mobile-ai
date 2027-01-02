// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.tools

import java.io.File

/**
 * A small security scan of a code workspace on the phone — the phone's version of
 * the cloud agent's Settings → Security. It only reads files and reports; it
 * never changes anything. Every snippet is masked, so a finding can be shown or
 * sent to the agent without repeating the secret it is about.
 */
object ProjectScan {

    enum class Level(val label: String) { CRITICAL("গুরুতর"), WARNING("সতর্কতা"), INFO("তথ্য") }

    data class Finding(val level: Level, val title: String, val file: String, val line: Int, val snippet: String, val fix: String)

    data class Result(val files: Int, val findings: List<Finding>) {
        fun count(level: Level) = findings.count { it.level == level }
    }

    private const val MAX_FILES = 3000
    private const val MAX_FILE_BYTES = 512 * 1024L
    private const val MAX_FINDINGS = 200

    private val SKIP_DIRS = setOf(".git", "node_modules", "build", "dist", ".gradle", ".idea", "out", ".next", ".output")
    private val TEXT_EXT = setOf(
        "js", "jsx", "ts", "tsx", "mjs", "cjs", "json", "html", "htm", "css", "py", "kt", "java", "go", "rb", "php", "sh",
        "yml", "yaml", "toml", "ini", "env", "conf", "properties", "xml", "gradle", "sql", "md", "txt", "vue", "svelte"
    )

    private val SECRETS = listOf(
        "একটি প্রাইভেট কী" to Regex("-----BEGIN (?:RSA |EC |OPENSSH |DSA |PGP )?PRIVATE KEY-----"),
        "একটি AWS অ্যাক্সেস কী" to Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        "একটি GitHub টোকেন" to Regex("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}\\b|\\bgithub_pat_[A-Za-z0-9_]{40,}\\b"),
        "একটি Anthropic কী" to Regex("\\bsk-ant-[A-Za-z0-9_\\-]{20,}"),
        "একটি OpenAI ধরনের সিক্রেট কী" to Regex("\\bsk-(?:proj-|oh-)?[A-Za-z0-9_\\-]{32,}"),
        "একটি Stripe লাইভ কী" to Regex("\\b(?:sk|rk)_live_[A-Za-z0-9]{16,}"),
        "একটি Supabase সিক্রেট কী" to Regex("\\bsb_secret_[A-Za-z0-9_\\-]{16,}"),
        "একটি Google API কী" to Regex("\\bAIza[0-9A-Za-z_\\-]{35}\\b"),
        "একটি Slack টোকেন" to Regex("\\bxox[abprs]-[A-Za-z0-9-]{20,}"),
        "একটি ZYRAXON লাইভ কী" to Regex("\\bzyx_live_[A-Za-z0-9_\\-]{16,}")
    )
    private val GENERIC = Regex(
        "\\b(pass(?:word|wd)?|secret|token|api[_-]?key|private[_-]?key|access[_-]?key|client[_-]?secret)\\b[\"']?\\s*[:=]\\s*[\"'`]([^\"'`\\s]{12,})[\"'`]",
        RegexOption.IGNORE_CASE
    )
    private val PLACEHOLDER = Regex("^(your|example|changeme|xxx+|\\.{3}|<|\\$\\{|process\\.env|placeholder|todo|test|dummy|\\*+$)", RegexOption.IGNORE_CASE)
    private val INNER_HTML = Regex("\\.(?:innerHTML|outerHTML)\\s*\\+?=\\s*(?![\"'`][^\"'`$]*[\"'`]\\s*;?\\s*$)\\S|document\\.write(?:ln)?\\s*\\(")
    private val EVAL = Regex("\\beval\\s*\\(|new Function\\s*\\(")
    private val HTTP_URL = Regex("\\bhttp://(?!localhost|127\\.0\\.0\\.1|0\\.0\\.0\\.0|10\\.|192\\.168\\.|schemas\\.|www\\.w3\\.org|xmlns)[A-Za-z0-9.-]+\\.[a-z]{2,}")
    private val LONG_TOKEN = Regex("[A-Za-z0-9_\\-+/=.]{16,}")

    private fun mask(s: String): String =
        s.trim().replace(LONG_TOKEN) { "${it.value.take(4)}…[লুকানো ${it.value.length}]" }.take(140)

    private fun isTest(p: String) =
        Regex("(^|/)(test|tests|__tests__|spec|fixtures?|examples?|docs?)/|\\.(test|spec)\\.", RegexOption.IGNORE_CASE).containsMatchIn(p)

    fun run(root: File): Result {
        val findings = ArrayList<Finding>()
        var scanned = 0
        val stack = ArrayDeque<File>().apply { add(root) }
        while (stack.isNotEmpty() && scanned < MAX_FILES && findings.size < MAX_FINDINGS) {
            val d = stack.removeLast()
            val kids = d.listFiles() ?: continue
            for (f in kids) {
                if (f.isDirectory) { if (f.name !in SKIP_DIRS) stack.add(f); continue }
                val ext = f.extension.lowercase()
                val isEnv = f.name == ".env" || f.name.startsWith(".env.")
                if (!isEnv && ext !in TEXT_EXT) continue
                if (f.length() > MAX_FILE_BYTES) continue
                scanned++
                val rel = f.relativeTo(root).path
                if (isEnv && !isTest(rel)) {
                    findings += Finding(Level.WARNING, "একটি .env ফাইল প্রজেক্টে আছে", rel, 0, "", "ফাইলটি .gitignore-এ রাখো, কখনো কমিট কোরো না।")
                }
                val lines = runCatching { f.readLines() }.getOrNull() ?: continue
                scanFile(rel, ext, lines, findings)
                if (findings.size >= MAX_FINDINGS) break
            }
        }
        val order = findings.sortedWith(compareBy({ it.level.ordinal }, { it.file }, { it.line }))
        return Result(scanned, order.take(MAX_FINDINGS))
    }

    private fun scanFile(rel: String, ext: String, lines: List<String>, out: MutableList<Finding>) {
        val test = isTest(rel)
        val code = ext in setOf("js", "jsx", "ts", "tsx", "mjs", "cjs", "html", "htm", "vue", "svelte")
        for ((i, l) in lines.withIndex()) {
            if (l.length > 2000) continue
            if (!test) {
                val hit = SECRETS.firstOrNull { it.second.containsMatchIn(l) }
                if (hit != null) {
                    out += Finding(Level.CRITICAL, "কোডে ${hit.first} লেখা আছে", rel, i + 1, mask(l),
                        "কী-টা প্রোভাইডারে গিয়ে বাতিল করে নতুন বানাও, ফাইল ও গিট ইতিহাস থেকে মুছো; সিক্রেট হিসেবে আলাদা রাখো।")
                    continue
                }
                val g = GENERIC.find(l)
                if (g != null) {
                    val v = g.groupValues[2]
                    if (!PLACEHOLDER.containsMatchIn(v) && v.any { it.isLetter() } && v.any { it.isDigit() } &&
                        !Regex("process\\.env|import\\.meta|System\\.getenv|BuildConfig").containsMatchIn(l)
                    ) {
                        out += Finding(Level.WARNING, "পাসওয়ার্ড বা টোকেন কোডে বসানো মনে হচ্ছে", rel, i + 1, mask(l),
                            "মানটা সিক্রেট/এনভায়রনমেন্টে রাখো, কোডে শুধু নাম রাখো।")
                    }
                }
            }
            if (code && !test && INNER_HTML.containsMatchIn(l)) {
                out += Finding(Level.WARNING, "ভেরিয়েবল থেকে HTML বানানো হচ্ছে", rel, i + 1, mask(l),
                    "textContent বা ফ্রেমওয়ার্কের স্বাভাবিক রেন্ডারিং ব্যবহার করো; HTML লাগলে আগে পরিষ্কার (sanitize) করো।")
            }
            if (code && !test && EVAL.containsMatchIn(l) && !l.trimStart().startsWith("//")) {
                out += Finding(Level.WARNING, "eval / new Function ব্যবহার হচ্ছে", rel, i + 1, mask(l),
                    "ইনপুট থেকে কোড চালানো এড়াও; JSON.parse বা সরাসরি ফাংশন ব্যবহার করো।")
            }
            if (!test && HTTP_URL.containsMatchIn(l) && ext != "md" && ext != "txt") {
                out += Finding(Level.INFO, "https-এর বদলে http ঠিকানা", rel, i + 1, mask(l), "সম্ভব হলে https ব্যবহার করো।")
            }
        }
    }

    /** A short report for the log panel. */
    fun report(r: Result): String = buildString {
        append("সিকিউরিটি স্ক্যান: ${r.files}টি ফাইল দেখা হয়েছে\n")
        if (r.findings.isEmpty()) { append("কোনো সমস্যা পাওয়া যায়নি।\n"); return@buildString }
        append("গুরুতর ${r.count(Level.CRITICAL)} · সতর্কতা ${r.count(Level.WARNING)} · তথ্য ${r.count(Level.INFO)}\n")
        for (f in r.findings.take(40)) {
            append("\n[${f.level.label}] ${f.title}\n  ${f.file}${if (f.line > 0) ":${f.line}" else ""}\n")
            if (f.snippet.isNotBlank()) append("  ${f.snippet}\n")
            append("  → ${f.fix}\n")
        }
        if (r.findings.size > 40) append("\n…আরও ${r.findings.size - 40}টি\n")
    }
}
