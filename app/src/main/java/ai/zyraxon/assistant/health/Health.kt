// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.health

import ai.zyraxon.assistant.core.MiniJson
import java.util.Calendar
import java.util.TimeZone

/** One thing worth remembering about the body or the day: a symptom, a dose taken, sleep, a measurement, a visit, a cost. */
data class Entry(
    val id: String, val ms: Long, val kind: String, val title: String, val value: Double = Double.NaN, val unit: String = "",
    /** 0 = none … 10 = worst, for symptoms and mood. -1 = not given. */
    val severity: Int = -1, val note: String = ""
)

/** A medicine with the clock times it is taken at. */
data class Medicine(
    val id: String, val name: String, val dose: String = "", val times: List<String> = emptyList(),
    val startMs: Long = 0, val endMs: Long = 0, val note: String = ""
)

object Health {

    val KINDS = setOf("symptom", "dose", "sleep", "measure", "visit", "expense", "mood", "note")
    fun kindOf(s: String): String = s.trim().lowercase().takeIf { it in KINDS } ?: "note"

    private fun midnight(ms: Long, zone: TimeZone, plusDays: Int = 0): Long {
        val c = Calendar.getInstance(zone).also { it.timeInMillis = ms }
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_MONTH, plusDays); return c.timeInMillis
    }

    /** "08:00" → minutes after midnight, or -1. */
    fun minutesOf(s: String): Int {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(s.trim()) ?: return -1
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
        return if (h in 0..23 && mi in 0..59) h * 60 + mi else -1
    }

    /** The next time a dose is due after [nowMs], with the medicine, or null. Doses on days past a medicine's end are skipped. */
    fun nextDose(meds: List<Medicine>, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Pair<Long, Medicine>? {
        var best: Pair<Long, Medicine>? = null
        for (m in meds) {
            for (t in m.times) {
                val mins = minutesOf(t); if (mins < 0) continue
                for (d in 0..1) {
                    val at = midnight(nowMs, zone, d) + mins * 60_000L
                    if (at <= nowMs) continue
                    if (m.startMs > 0 && at < m.startMs) continue
                    if (m.endMs > 0 && at > m.endMs) continue
                    if (best == null || at < best.first) best = at to m
                    break
                }
            }
        }
        return best
    }

    /** Doses that were due in the last [windowMs] and have no "dose" entry for that medicine since. */
    fun missedDoses(meds: List<Medicine>, entries: List<Entry>, nowMs: Long, windowMs: Long = 6 * 3_600_000L, grace: Long = 60 * 60_000L, zone: TimeZone = TimeZone.getDefault()): List<Pair<Long, Medicine>> {
        val out = ArrayList<Pair<Long, Medicine>>()
        for (m in meds) for (t in m.times) {
            val mins = minutesOf(t); if (mins < 0) continue
            for (d in -1..0) {
                val at = midnight(nowMs, zone, d) + mins * 60_000L
                if (at > nowMs - grace || at < nowMs - windowMs) continue
                if (m.startMs > 0 && at < m.startMs) continue
                if (m.endMs > 0 && at > m.endMs) continue
                val taken = entries.any { it.kind == "dose" && it.title.equals(m.name, true) && it.ms >= at - 90 * 60_000L }
                if (!taken) out += at to m
            }
        }
        return out.sortedBy { it.first }
    }

    private fun avg(xs: List<Double>) = if (xs.isEmpty()) Double.NaN else xs.sum() / xs.size
    private fun fmt(d: Double) = if (d.isNaN()) "-" else "%.1f".format(java.util.Locale.US, d)

    /**
     * What changed over the last [days] days compared with the [days] before, as plain lines a person can read
     * out to a doctor. It counts and compares what was recorded; it does not diagnose.
     */
    fun summary(entries: List<Entry>, meds: List<Medicine>, nowMs: Long, days: Int = 14, zone: TimeZone = TimeZone.getDefault()): List<String> {
        val d = days.coerceIn(1, 120)
        val end = midnight(nowMs, zone, 1); val mid = midnight(nowMs, zone, 1 - d); val start = midnight(nowMs, zone, 1 - 2 * d)
        val now = entries.filter { it.ms in mid until end }; val before = entries.filter { it.ms in start until mid }
        val lines = ArrayList<String>()
        // Symptoms: how often and how bad, now against before.
        val names = (now + before).filter { it.kind == "symptom" }.map { it.title.trim().lowercase() }.distinct()
        for (n in names) {
            val a = now.filter { it.kind == "symptom" && it.title.trim().equals(n, true) }; val b = before.filter { it.kind == "symptom" && it.title.trim().equals(n, true) }
            val sa = avg(a.filter { it.severity >= 0 }.map { it.severity.toDouble() }); val sb = avg(b.filter { it.severity >= 0 }.map { it.severity.toDouble() })
            lines += "symptom '$n': ${a.size} times in the last $d days (${b.size} in the $d before)" + (if (!sa.isNaN()) ", average severity ${fmt(sa)}" + (if (!sb.isNaN()) " (was ${fmt(sb)})" else "") else "")
        }
        // Sleep.
        val sleepA = avg(now.filter { it.kind == "sleep" && !it.value.isNaN() }.map { it.value }); val sleepB = avg(before.filter { it.kind == "sleep" && !it.value.isNaN() }.map { it.value })
        if (!sleepA.isNaN()) lines += "sleep: average ${fmt(sleepA)} h" + (if (!sleepB.isNaN()) " (was ${fmt(sleepB)} h)" else "")
        // Measurements by name.
        for (n in (now.filter { it.kind == "measure" }.map { it.title.trim().lowercase() }).distinct()) {
            val a = now.filter { it.kind == "measure" && it.title.trim().equals(n, true) && !it.value.isNaN() }
            val b = before.filter { it.kind == "measure" && it.title.trim().equals(n, true) && !it.value.isNaN() }
            if (a.isNotEmpty()) lines += "$n: average ${fmt(avg(a.map { it.value }))} ${a.last().unit}".trim() + (if (b.isNotEmpty()) " (was ${fmt(avg(b.map { it.value }))})" else "") + ", latest ${fmt(a.maxByOrNull { it.ms }!!.value)}"
        }
        // Medicines taken against the plan.
        for (m in meds) {
            val taken = now.count { it.kind == "dose" && it.title.equals(m.name, true) }
            val planned = m.times.size * d
            if (planned > 0) lines += "${m.name}${if (m.dose.isNotBlank()) " " + m.dose else ""}: $taken doses recorded of about $planned planned"
        }
        val mood = avg(now.filter { it.kind == "mood" && it.severity >= 0 }.map { it.severity.toDouble() })
        if (!mood.isNaN()) lines += "mood score: average ${fmt(mood)}"
        val visits = now.filter { it.kind == "visit" }.sortedBy { it.ms }
        for (v in visits) lines += "visit: ${v.title}" + (if (v.note.isNotBlank()) " — ${v.note}" else "")
        val cost = now.filter { it.kind == "expense" && !it.value.isNaN() }
        if (cost.isNotEmpty()) lines += "health spending: ${fmt(cost.sumOf { it.value })} in ${cost.size} items"
        if (lines.isEmpty()) lines += "nothing recorded in the last $d days"
        return lines
    }

    fun toJson(e: List<Entry>, m: List<Medicine>): String = MiniJson.stringify(
        mapOf(
            "entries" to e.map { mapOf("id" to it.id, "ms" to it.ms, "kind" to it.kind, "title" to it.title, "value" to (if (it.value.isNaN()) "" else it.value.toString()), "unit" to it.unit, "sev" to it.severity, "note" to it.note) },
            "meds" to m.map { mapOf("id" to it.id, "name" to it.name, "dose" to it.dose, "times" to it.times, "start" to it.startMs, "end" to it.endMs, "note" to it.note) }
        )
    )

    fun fromJson(src: String): Pair<List<Entry>, List<Medicine>> {
        if (src.isBlank()) return emptyList<Entry>() to emptyList()
        return try {
            val o = MiniJson.obj(MiniJson.parse(src))
            val e = MiniJson.list(o["entries"]).map { MiniJson.obj(it) }.map {
                Entry(MiniJson.str(it["id"]), MiniJson.long(it["ms"]), MiniJson.str(it["kind"]), MiniJson.str(it["title"]), MiniJson.str(it["value"]).toDoubleOrNull() ?: Double.NaN,
                    MiniJson.str(it["unit"]), MiniJson.int(it["sev"], -1), MiniJson.str(it["note"]))
            }
            val m = MiniJson.list(o["meds"]).map { MiniJson.obj(it) }.map {
                Medicine(MiniJson.str(it["id"]), MiniJson.str(it["name"]), MiniJson.str(it["dose"]), MiniJson.list(it["times"]).map { t -> MiniJson.str(t) }, MiniJson.long(it["start"]), MiniJson.long(it["end"]), MiniJson.str(it["note"]))
            }
            e to m
        } catch (_: Exception) { emptyList<Entry>() to emptyList() }
    }
}
