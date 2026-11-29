// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.deals

import ai.zyraxon.assistant.life.Tool
import ai.zyraxon.assistant.radar.RadarRuntime
import android.content.Context
import org.json.JSONObject

/** The negotiator's notebook on the phone: each deal being worked, the offers heard, and what was saved. */
object DealsRuntime {

    val NAMES = setOf("deal_start", "deal_log", "deal_list")

    private const val FILE = "deals.json"
    private var deals: MutableList<Deal> = ArrayList()
    @Volatile private var loaded = false

    private fun load(c: Context) = synchronized(this) { if (loaded) return@synchronized; loaded = true; deals = Deals.fromJson(Tool.read(c, FILE)).toMutableList() }
    private fun save(c: Context) = synchronized(this) { Tool.write(c, FILE, Deals.toJson(deals)) }
    fun all(c: Context): List<Deal> { load(c); return synchronized(this) { deals.toList() } }

    private fun num(s: String): Double = s.trim().replace(",", "").toDoubleOrNull() ?: Double.NaN
    private fun dbl(args: JSONObject, key: String): Double = if (!args.has(key)) Double.NaN else (args.optDouble(key, Double.NaN).takeIf { !it.isNaN() } ?: num(args.optString(key)))

    private fun json(d: Deal): JSONObject = JSONObject().put("id", d.id).put("goal", d.goal).put("provider", d.provider).put("status", d.status)
        .put("currency", d.currency).put("baseline", if (d.baseline.isNaN()) JSONObject.NULL else d.baseline).put("per", d.per)
        .put("outcome", if (d.outcome.isNaN()) JSONObject.NULL else d.outcome).put("notes", d.notes).put("follow_up_ms", d.followUpMs)
        .put("best_offer", Deals.best(d)?.let { JSONObject().put("text", it.text).put("amount", it.amount) } ?: JSONObject.NULL)
        .put("offers", Tool.arr(d.offers.map { JSONObject().put("at", it.ms).put("text", it.text).put("amount", if (it.amount.isNaN()) JSONObject.NULL else it.amount) }))
        .put("saves_per_year", Deals.yearlySaving(d))

    private fun followUp(c: Context, d: Deal, dueMs: Long) {
        if (dueMs <= 0) return
        RadarRuntime.run(c, "radar_add", JSONObject().put("kind", "deadline").put("title", "Follow up: ${d.provider} — ${d.goal}".take(110)).put("due_ms", dueMs).put("source", "negotiator"))
    }

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        load(c); val now = System.currentTimeMillis()
        return when (name) {
            "deal_start" -> {
                val goal = args.optString("goal").trim()
                if (goal.isEmpty()) return Tool.err("no-goal", "say what the deal is for (e.g. lower the internet bill)")
                val due = Tool.moment(args.optString("follow_up"))
                val d = Deal("d" + java.lang.Long.toString(now, 36), goal.take(160), args.optString("provider").trim().take(80), args.optString("currency").trim().uppercase().take(6), dbl(args, "baseline"),
                    args.optString("per", "month").lowercase(), "open", emptyList(), Double.NaN, args.optString("notes").take(400), now, now, due)
                synchronized(this) { deals.add(d) }; save(c); followUp(c, d, due)
                Tool.ok(json(d), "deal started: ${d.goal}")
            }
            "deal_log" -> {
                val id = args.optString("id")
                val d0 = synchronized(this) { deals.firstOrNull { it.id == id } } ?: return Tool.err("not-found", "no such deal")
                var d = d0.copy(updatedMs = now)
                val offerText = args.optString("offer")
                if (offerText.isNotBlank() || args.has("offer_amount")) d = d.copy(offers = d.offers + Offer(now, offerText.trim().take(300), dbl(args, "offer_amount")))
                if (args.optString("note").isNotBlank()) d = d.copy(notes = (d.notes + "\n" + args.optString("note").trim()).trim().takeLast(600))
                if (args.has("outcome")) d = d.copy(outcome = dbl(args, "outcome"))
                if (args.optString("status").isNotBlank()) d = d.copy(status = Deals.statusOf(args.optString("status")))
                val due = Tool.moment(args.optString("follow_up"))
                if (due > 0) { d = d.copy(followUpMs = due); followUp(c, d, due) }
                val fin = d
                synchronized(this) { deals = deals.map { if (it.id == id) fin else it }.toMutableList() }; save(c)
                Tool.ok(json(d), if (d.status == "won" && Deals.yearlySaving(d) > 0) "won — saves about ${"%.0f".format(Deals.yearlySaving(d))} ${d.currency} a year" else "logged")
            }
            "deal_list" -> {
                val st = args.optString("status").lowercase()
                val rows = all(c).filter { st.isBlank() || it.status == st }.sortedByDescending { it.updatedMs }
                val saved = Deals.savedByCurrency(all(c))
                Tool.ok(JSONObject().put("deals", Tool.arr(rows.map { json(it) })).put("saved_per_year", JSONObject().also { o -> saved.forEach { (k, v) -> o.put(k.ifBlank { "?" }, Math.round(v)) } }),
                    "${rows.size} deals" + (if (saved.isNotEmpty()) ", saved per year: " + saved.entries.joinToString(", ") { "${Math.round(it.value)} ${it.key}" } else ""))
            }
            else -> Tool.err("unknown-tool", name)
        }
    }
}
