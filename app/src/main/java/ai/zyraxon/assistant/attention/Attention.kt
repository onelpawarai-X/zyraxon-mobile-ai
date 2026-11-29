// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.attention

import ai.zyraxon.assistant.core.MiniJson
import java.util.Calendar
import java.util.TimeZone

/** A promise the person made to themselves about one app: how long a day, and which hours it is off-limits. */
data class Guard(
    val pkg: String, val label: String = "",
    /** Minutes allowed per day; 0 = no daily limit. */
    val dailyMinutes: Int = 0,
    /** Off-limit hours: from [quietFrom] to [quietTo] (hours 0-23, may cross midnight). -1 = none. */
    val quietFrom: Int = -1, val quietTo: Int = -1
)

data class AttentionPlan(
    val enabled: Boolean = false,
    val guards: List<Guard> = emptyList(),
    /** false: a gentle notification. true: the phone also goes to the home screen. */
    val firm: Boolean = false,
    /** Minutes between two nudges for the same app, so it never nags. */
    val nudgeEveryMin: Int = 10,
    /** The person's own words about what they want ("sleep by 11", "less reels"). Shown in the nudge. */
    val goal: String = ""
)

enum class Reason { LIMIT, QUIET }

data class Nudge(val guard: Guard, val reason: Reason, val usedMinutes: Int)

object Attention {

    fun hourOf(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int = Calendar.getInstance(zone).also { it.timeInMillis = ms }.get(Calendar.HOUR_OF_DAY)

    fun dayOf(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(zone).also { it.timeInMillis = ms }
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    /** True when [hour] falls in the quiet window, including a window that crosses midnight (23 → 6). */
    fun quiet(g: Guard, hour: Int): Boolean {
        if (g.quietFrom < 0 || g.quietTo < 0 || g.quietFrom == g.quietTo) return false
        return if (g.quietFrom < g.quietTo) hour in g.quietFrom until g.quietTo else (hour >= g.quietFrom || hour < g.quietTo)
    }

    /** The nudge to give now for [pkg], or null. [usedMs] is the time already spent in it today, including this stretch. */
    fun check(plan: AttentionPlan, pkg: String, usedMs: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Nudge? {
        if (!plan.enabled) return null
        val g = plan.guards.firstOrNull { it.pkg == pkg } ?: return null
        val used = (usedMs / 60_000L).toInt()
        if (quiet(g, hourOf(nowMs, zone))) return Nudge(g, Reason.QUIET, used)
        if (g.dailyMinutes > 0 && used >= g.dailyMinutes) return Nudge(g, Reason.LIMIT, used)
        return null
    }

    /** Time per app per day, kept for two weeks. */
    class Usage(initial: Map<Int, Map<String, Long>> = emptyMap()) {
        private val days = HashMap<Int, HashMap<String, Long>>().also { m -> initial.forEach { (d, p) -> m[d] = HashMap(p) } }

        fun add(day: Int, pkg: String, ms: Long) {
            if (ms <= 0 || pkg.isBlank()) return
            val m = days.getOrPut(day) { HashMap() }; m[pkg] = (m[pkg] ?: 0L) + ms
        }

        fun of(day: Int, pkg: String): Long = days[day]?.get(pkg) ?: 0L
        fun total(day: Int): Long = days[day]?.values?.sum() ?: 0L

        /** Apps by time spent on [day], most first. */
        fun top(day: Int, n: Int = 5): List<Pair<String, Long>> = (days[day] ?: emptyMap<String, Long>()).entries.sortedByDescending { it.value }.take(n).map { it.key to it.value }

        fun prune(keepDays: Int = 14) { val keep = days.keys.sortedDescending().take(keepDays).toSet(); days.keys.retainAll(keep) }

        fun toMap(): Map<Int, Map<String, Long>> = days
    }

    fun toJson(p: AttentionPlan, u: Usage): String = MiniJson.stringify(
        mapOf(
            "enabled" to p.enabled, "firm" to p.firm, "every" to p.nudgeEveryMin, "goal" to p.goal,
            "guards" to p.guards.map { mapOf("pkg" to it.pkg, "label" to it.label, "daily" to it.dailyMinutes, "from" to it.quietFrom, "to" to it.quietTo) },
            "usage" to u.toMap().map { (d, m) -> mapOf("day" to d, "apps" to m) }
        )
    )

    fun fromJson(src: String): Pair<AttentionPlan, Usage> {
        if (src.isBlank()) return AttentionPlan() to Usage()
        return try {
            val o = MiniJson.obj(MiniJson.parse(src)); val d = AttentionPlan()
            val plan = AttentionPlan(
                enabled = MiniJson.bool(o["enabled"]), firm = MiniJson.bool(o["firm"]), nudgeEveryMin = MiniJson.int(o["every"], d.nudgeEveryMin).coerceIn(1, 240), goal = MiniJson.str(o["goal"]),
                guards = MiniJson.list(o["guards"]).map { MiniJson.obj(it) }.map { Guard(MiniJson.str(it["pkg"]), MiniJson.str(it["label"]), MiniJson.int(it["daily"]), MiniJson.int(it["from"], -1), MiniJson.int(it["to"], -1)) }.filter { it.pkg.isNotBlank() }
            )
            val usage = Usage(MiniJson.list(o["usage"]).map { MiniJson.obj(it) }.associate { e ->
                MiniJson.int(e["day"]) to MiniJson.obj(e["apps"]).mapValues { MiniJson.long(it.value) }
            })
            plan to usage
        } catch (_: Exception) { AttentionPlan() to Usage() }
    }
}
