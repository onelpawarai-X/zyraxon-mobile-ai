// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.shield

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.core.MiniJson
import ai.zyraxon.assistant.evidence.Evidence
import ai.zyraxon.assistant.evidence.EvidenceRuntime
import ai.zyraxon.assistant.hub.Names
import ai.zyraxon.assistant.life.Tool
import android.content.Context
import org.json.JSONObject

/** The scam shield on the phone: reads each message as it arrives, warns on the risky ones, answers `shield_check`. */
object ShieldRuntime {

    val NAMES = setOf("shield_check", "shield_log", "shield_settings")

    data class Settings(val enabled: Boolean = true, val warnFrom: Risk = Risk.CAUTION)
    data class Seen(val ms: Long, val source: String, val sender: String, val risk: Risk, val score: Int, val reasons: List<String>, val text: String)

    @Volatile private var settings: Settings? = null
    private val log = ArrayList<Seen>()
    @Volatile private var loaded = false
    private val recent = LinkedHashMap<String, Long>()

    private const val FILE = "shield.json"

    private fun load(c: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        try {
            val o = MiniJson.obj(MiniJson.parse(Tool.read(c, FILE).ifBlank { "{}" }))
            settings = Settings(MiniJson.bool(o["enabled"], true), if (MiniJson.str(o["warn"]) == "danger") Risk.DANGER else Risk.CAUTION)
            for (e in MiniJson.list(o["log"]).map { MiniJson.obj(it) }) {
                log += Seen(MiniJson.long(e["ms"]), MiniJson.str(e["src"]), MiniJson.str(e["from"]), if (MiniJson.str(e["risk"]) == "DANGER") Risk.DANGER else Risk.CAUTION,
                    MiniJson.int(e["score"]), MiniJson.list(e["why"]).map { MiniJson.str(it) }, MiniJson.str(e["text"]))
            }
        } catch (_: Exception) {}
        if (settings == null) settings = Settings()
    }

    private fun save(c: Context) = synchronized(this) {
        val s = settings ?: Settings()
        Tool.write(c, FILE, MiniJson.stringify(mapOf(
            "enabled" to s.enabled, "warn" to (if (s.warnFrom == Risk.DANGER) "danger" else "caution"),
            "log" to log.takeLast(60).map { mapOf("ms" to it.ms, "src" to it.source, "from" to it.sender, "risk" to it.risk.name, "score" to it.score, "why" to it.reasons, "text" to it.text) }
        )))
    }

    fun settings(c: Context): Settings { load(c); return settings ?: Settings() }

    /** The Bangla source line for each reason code, the way every other string in the app is written; the app translates it. */
    private val BN = mapOf(
        "urgency" to "তাড়াহুড়ো করাতে চায়", "asks-for-code" to "কোড, পিন বা পাসওয়ার্ড চায়", "asks-for-money" to "টাকা, ফি, গিফট কার্ড বা ক্রিপ্টো চায়",
        "prize" to "পুরস্কার বা লটারির লোভ দেখায়", "impersonation" to "ব্যাংক, কর্তৃপক্ষ বা কুরিয়ার সেজে আছে", "remote-access" to "অ্যাপ ইনস্টল বা রিমোট অ্যাক্সেস চায়",
        "family-emergency" to "নতুন নম্বর থেকে আপনজন বিপদে — এমন ভান", "unknown-sender" to "অচেনা প্রেরক", "short-link" to "লিংকের আসল গন্তব্য লুকানো",
        "ip-link" to "লিংক শুধু সংখ্যার ঠিকানা", "lookalike-characters" to "লিংকে নকল অক্ষর", "hidden-destination" to "লিংক আসল গন্তব্য লুকায়",
        "apk-download" to "লিংক থেকে অ্যাপ ফাইল নামায়", "risky-domain-ending" to "লিংকের ডোমেইন প্রতারণায় বেশি দেখা যায়", "odd-address" to "লিংকের ঠিকানা যান্ত্রিক"
    )

    fun reasonText(c: Context, code: String): String = Names.of(BN[code] ?: Shield.label(code))

    private fun senderKnown(c: Context, sender: String): Boolean {
        if (sender.isBlank() || sender.any { it.isLetter() }) return false
        return try {
            val uri = android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(sender))
            c.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.count > 0 } ?: false
        } catch (_: Exception) { false }
    }

    /** One message from outside. Quiet when it looks fine; a warning when it does not. */
    fun scan(c: Context, source: String, sender: String, text: String) {
        try {
            val s = settings(c)
            if (!s.enabled || text.isBlank()) return
            val now = System.currentTimeMillis()
            val key = Evidence.keyOf(sender, text, now)
            synchronized(this) {
                recent.entries.removeAll { now - it.value > 3_600_000L }
                if (recent.containsKey(key)) return
                recent[key] = now
            }
            val v = Shield.analyze(text, sender, senderKnown(c, sender))
            if (v.risk == Risk.SAFE) return
            synchronized(this) { log += Seen(now, source, sender, v.risk, v.score, v.reasons, text.take(300)); if (log.size > 80) log.removeAt(0) }
            save(c)
            if (v.risk == Risk.DANGER) EvidenceRuntime.capture(c, "message", sender, text, now, source, "scam")
            if (v.risk.ordinal >= s.warnFrom.ordinal) {
                Names.prepare(c)
                val title = Names.of(if (v.risk == Risk.DANGER) "⚠ প্রতারণার সম্ভাবনা অনেক বেশি" else "⚠ সন্দেহজনক বার্তা")
                val why = v.reasons.take(3).joinToString("; ") { reasonText(c, it) }
                DeviceBridge.notify(c, title, (if (sender.isNotBlank()) "$sender — " else "") + why)
            }
        } catch (_: Exception) {}
    }

    private fun verdictJson(c: Context, v: Verdict): JSONObject = JSONObject()
        .put("risk", v.risk.name.lowercase()).put("score", v.score)
        .put("reasons", org.json.JSONArray(v.reasons.map { Shield.label(it) })).put("codes", org.json.JSONArray(v.reasons))
        .put("links", org.json.JSONArray(v.links))

    fun run(c: Context, name: String, args: JSONObject): JSONObject = when (name) {
        "shield_check" -> {
            val text = args.optString("text")
            if (text.isBlank()) Tool.err("no-text", "give the text to check")
            else {
                val v = Shield.analyze(text, args.optString("sender"), args.optBoolean("known_contact"))
                Tool.ok(verdictJson(c, v), "${v.risk.name.lowercase()} (${v.score})" + (if (v.reasons.isNotEmpty()) ": " + Shield.summary(v) else ""))
            }
        }
        "shield_log" -> {
            load(c)
            val items = synchronized(this) { log.takeLast(args.optInt("limit", 20).coerceIn(1, 60)).reversed() }
            Tool.ok(Tool.arr(items.map { JSONObject().put("at", it.ms).put("source", it.source).put("from", it.sender).put("risk", it.risk.name.lowercase()).put("score", it.score)
                .put("reasons", org.json.JSONArray(it.reasons.map { r -> Shield.label(r) })).put("text", it.text) }), "${items.size} warnings")
        }
        "shield_settings" -> {
            var s = settings(c)
            if (args.has("enabled")) s = s.copy(enabled = args.optBoolean("enabled"))
            when (args.optString("warn_from").lowercase()) { "danger" -> s = s.copy(warnFrom = Risk.DANGER); "caution" -> s = s.copy(warnFrom = Risk.CAUTION) }
            synchronized(this) { settings = s }; save(c)
            Tool.ok(JSONObject().put("enabled", s.enabled).put("warn_from", s.warnFrom.name.lowercase()), if (s.enabled) "shield on, warns from ${s.warnFrom.name.lowercase()}" else "shield off")
        }
        else -> Tool.err("unknown-tool", name)
    }
}
