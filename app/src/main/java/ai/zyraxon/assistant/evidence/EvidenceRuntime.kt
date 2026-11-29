// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.evidence

import ai.zyraxon.assistant.auto.AutoTools
import ai.zyraxon.assistant.life.Tool
import ai.zyraxon.assistant.radar.RadarText
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** The personal black box on the phone: what is kept, how it is asked for, and the report that can be shared. */
object EvidenceRuntime {

    val NAMES = setOf("evidence_add", "evidence_list", "evidence_day", "evidence_export", "evidence_verify")

    @Volatile private var cache: Evidence.Book? = null
    private const val FILE = "evidence.json"

    fun book(c: Context): Evidence.Book = cache ?: synchronized(this) { cache ?: Evidence.Book.fromJson(Tool.read(c, FILE)).also { cache = it } }
    private fun save(c: Context) = synchronized(this) { Tool.write(c, FILE, book(c).toJson()) }

    /** Words that make an ordinary message worth keeping: a promise, a debt, a dispute, an agreement. */
    private val CUES = listOf(
        "promise", "i will pay", "will pay", "i owe", "you owe", "refund", "invoice", "receipt", "agreement", "contract", "deadline", "cancel", "complaint", "warranty", "deposit", "overdue", "penalty", "confirmed", "booking",
        "প্রতিশ্রুতি", "কথা দিচ্ছি", "বাকি", "ফেরত", "রসিদ", "চুক্তি", "অভিযোগ", "জমা", "वादा", "उधार", "वापसी", "रसीद", "अनुबंध", "शिकायत", "promesa", "reembolso", "factura", "recibo", "contrato", "queja", "promesse", "remboursement", "facture", "reçu", "contrat",
        "versprechen", "rückerstattung", "rechnung", "vertrag", "beschwerde", "promessa", "reembolso", "fatura", "contrato", "reclamação", "söz", "iade", "fatura", "sözleşme", "şikayet", "обещаю", "возврат", "счет", "договор", "жалоба", "承诺", "退款", "发票", "合同", "投诉", "約束", "返金", "請求書", "契約",
        "وعد", "استرداد", "فاتورة", "عقد", "شكوى", "janji", "pengembalian", "faktur", "kontrak", "keluhan", "promessa", "rimborso", "fattura", "contratto", "reclamo"
    )

    /** From the SMS receiver and the notification listener. Keeps what carries money, a promise or a dispute; never a one-time code. */
    fun consider(c: Context, source: String, sender: String, text: String) {
        try {
            if (text.isBlank() || RadarText.isSecret(text) || RadarText.isPromo(text)) return
            val worth = RadarText.findMoney(text).isNotEmpty() || RadarText.hasCue(text, CUES)
            if (!worth) return
            val kind = if (RadarText.findMoney(text).isNotEmpty()) "payment" else "message"
            capture(c, kind, sender, text, System.currentTimeMillis(), source, "")
        } catch (_: Exception) {}
    }

    fun capture(c: Context, kind: String, who: String, text: String, whenMs: Long, source: String, tag: String): Proof? {
        val p = synchronized(this) { book(c).add(kind, who, text, if (whenMs > 0) whenMs else System.currentTimeMillis(), source, tag, System.currentTimeMillis()) }
        if (p != null) save(c)
        return p
    }

    private fun json(p: Proof, zone: TimeZone): JSONObject = JSONObject().put("id", p.id).put("when", p.whenMs).put("kind", p.kind).put("who", p.who)
        .put("text", p.text).put("source", p.source).put("tag", p.tag)

    fun reportFile(c: Context, tag: String): File {
        val dir = File(AutoTools.dir(c), "evidence").apply { mkdirs() }
        val safe = tag.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').ifBlank { "all" }.take(40)
        return File(dir, "evidence-$safe-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".txt")
    }

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        val b = book(c); val zone = TimeZone.getDefault(); val now = System.currentTimeMillis()
        return when (name) {
            "evidence_add" -> {
                val text = args.optString("text").trim()
                if (text.isEmpty()) return Tool.err("no-text", "say what happened")
                val whenMs = Tool.moment(args.optString("when")).takeIf { it > 0 } ?: now
                val p = capture(c, args.optString("kind", "note"), args.optString("who"), text, whenMs, args.optString("source", "agent"), args.optString("tag"))
                if (p == null) Tool.ok(false, "already recorded") else Tool.ok(json(p, zone), "recorded: ${p.kind} ${p.id}")
            }
            "evidence_list" -> {
                val days = args.optInt("days", 0)
                val rows = b.find(args.optString("query"), args.optString("tag"), args.optString("kind"), if (days > 0) now - days * 86_400_000L else 0, Long.MAX_VALUE, args.optInt("limit", 30).coerceIn(1, 200))
                Tool.ok(Tool.arr(rows.map { json(it, zone) }), "${rows.size} entries (of ${b.size}); cases: ${b.tags().joinToString(", ").ifBlank { "none" }}")
            }
            "evidence_day" -> {
                val c0 = Calendar.getInstance(zone).also { it.timeInMillis = now; it.add(Calendar.DAY_OF_MONTH, args.optInt("days_ago", 0) * -1) }
                val rows = b.day(c0.timeInMillis, zone)
                Tool.ok(Tool.arr(rows.map { json(it, zone) }), "${rows.size} things recorded on that day")
            }
            "evidence_export" -> {
                val tag = args.optString("tag")
                val f = reportFile(c, tag)
                val text = b.report(tag, args.optString("title"), now, zone)
                runCatching { f.writeText(text) }
                Tool.ok(JSONObject().put("path", f.absolutePath).put("entries", text.count { it == '\n' }).put("chain_head", b.head).put("verified", b.verify()), "report written: ${f.name}")
            }
            "evidence_verify" -> Tool.ok(JSONObject().put("entries", b.size).put("chain_head", b.head).put("intact", b.verify()), if (b.verify()) "the record is intact (${b.size} entries)" else "the record has been altered")
            else -> Tool.err("unknown-tool", name)
        }
    }
}
