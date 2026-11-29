// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.deals

import ai.zyraxon.assistant.core.MiniJson

data class Offer(val ms: Long, val text: String, val amount: Double = Double.NaN)

/** One negotiation the assistant is running for the person: a bill to lower, a refund to win, a price to beat. */
data class Deal(
    val id: String, val goal: String, val provider: String, val currency: String = "",
    /** What the person pays now, per [per] (month, year, once). NaN = unknown. */
    val baseline: Double = Double.NaN, val per: String = "month",
    val status: String = "open",
    val offers: List<Offer> = emptyList(), val outcome: Double = Double.NaN,
    val notes: String = "", val createdMs: Long = 0, val updatedMs: Long = 0, val followUpMs: Long = 0
)

object Deals {
    val STATUSES = setOf("open", "won", "lost", "cancelled")
    fun statusOf(s: String): String = s.trim().lowercase().takeIf { it in STATUSES } ?: "open"

    private val PER_MONTH = mapOf("month" to 1.0, "monthly" to 1.0, "year" to 1.0 / 12, "yearly" to 1.0 / 12, "annual" to 1.0 / 12, "week" to 52.0 / 12, "once" to 0.0)

    /** What a won deal saves per month, or 0 when it saves nothing or cannot be told. */
    fun monthlySaving(d: Deal): Double {
        if (d.status != "won" || d.baseline.isNaN() || d.outcome.isNaN()) return 0.0
        val k = PER_MONTH[d.per.lowercase()] ?: 1.0
        return ((d.baseline - d.outcome) * k).coerceAtLeast(0.0)
    }

    /** What a won deal saves over the first year (a one-off saving counts once). */
    fun yearlySaving(d: Deal): Double {
        if (d.status != "won" || d.baseline.isNaN() || d.outcome.isNaN()) return 0.0
        return if (d.per.equals("once", true)) (d.baseline - d.outcome).coerceAtLeast(0.0) else monthlySaving(d) * 12
    }

    /** Total saved over a year per currency, so different currencies are never added together. */
    fun savedByCurrency(deals: List<Deal>): Map<String, Double> =
        deals.filter { yearlySaving(it) > 0 }.groupBy { it.currency.uppercase() }.mapValues { (_, v) -> v.sumOf { yearlySaving(it) } }

    fun best(d: Deal): Offer? = d.offers.filter { !it.amount.isNaN() }.minByOrNull { it.amount }

    fun toJson(list: List<Deal>): String = MiniJson.stringify(mapOf("deals" to list.map {
        mapOf(
            "id" to it.id, "goal" to it.goal, "provider" to it.provider, "cur" to it.currency, "base" to (if (it.baseline.isNaN()) "" else it.baseline.toString()), "per" to it.per, "status" to it.status,
            "out" to (if (it.outcome.isNaN()) "" else it.outcome.toString()), "notes" to it.notes, "created" to it.createdMs, "updated" to it.updatedMs, "follow" to it.followUpMs,
            "offers" to it.offers.map { o -> mapOf("ms" to o.ms, "text" to o.text, "amount" to (if (o.amount.isNaN()) "" else o.amount.toString())) }
        )
    }))

    fun fromJson(src: String): List<Deal> {
        if (src.isBlank()) return emptyList()
        return try {
            MiniJson.list(MiniJson.obj(MiniJson.parse(src))["deals"]).map { MiniJson.obj(it) }.map {
                Deal(
                    MiniJson.str(it["id"]), MiniJson.str(it["goal"]), MiniJson.str(it["provider"]), MiniJson.str(it["cur"]), MiniJson.str(it["base"]).toDoubleOrNull() ?: Double.NaN, MiniJson.str(it["per"], "month"),
                    statusOf(MiniJson.str(it["status"])), MiniJson.list(it["offers"]).map { x -> MiniJson.obj(x) }.map { o -> Offer(MiniJson.long(o["ms"]), MiniJson.str(o["text"]), MiniJson.str(o["amount"]).toDoubleOrNull() ?: Double.NaN) },
                    MiniJson.str(it["out"]).toDoubleOrNull() ?: Double.NaN, MiniJson.str(it["notes"]), MiniJson.long(it["created"]), MiniJson.long(it["updated"]), MiniJson.long(it["follow"])
                )
            }
        } catch (_: Exception) { emptyList() }
    }
}
