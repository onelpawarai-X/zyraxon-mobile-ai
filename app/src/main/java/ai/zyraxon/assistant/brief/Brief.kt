// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.brief

import ai.zyraxon.assistant.core.MiniJson
import java.util.Calendar
import java.util.TimeZone

/**
 * The daily brief: when it runs, on which days, whether it is spoken, and what the person asked it to favour.
 * Both the person (the hub) and the agent (`brief_schedule`) change it; neither can change the phone's
 * automation level, which is a different setting that this file never sees.
 */
data class BriefPlan(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 30,
    /** Bit 0 = Monday … bit 6 = Sunday. All days by default. */
    val days: Int = ALL_DAYS,
    /** Whether the brief is spoken aloud. When false it is shown as a notification only. */
    val speak: Boolean = true,
    /** Free words from the person or the agent about what to favour ("short", "include weather", "bills first"). */
    val style: String = "",
    /** The local day (yyyymmdd) the brief last ran, so it runs once a day. */
    val lastRunDay: Int = 0
) {
    companion object { const val ALL_DAYS = 127 }
}

object Brief {

    /** How long after its time a missed brief (phone off, no signal) is still worth giving. */
    const val CATCH_UP_MS = 4L * 3_600_000L

    private fun cal(zone: TimeZone, ms: Long): Calendar = Calendar.getInstance(zone).also { it.timeInMillis = ms }

    /** yyyymmdd of [ms] in [zone]. */
    fun dayNumber(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        val c = cal(zone, ms)
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    /** 0 = Monday … 6 = Sunday. */
    private fun dayBit(c: Calendar): Int = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7

    fun runsOn(plan: BriefPlan, c: Calendar): Boolean = (plan.days and (1 shl dayBit(c))) != 0

    private fun atTime(zone: TimeZone, ms: Long, plan: BriefPlan): Calendar = cal(zone, ms).also {
        it.set(Calendar.HOUR_OF_DAY, plan.hour.coerceIn(0, 23)); it.set(Calendar.MINUTE, plan.minute.coerceIn(0, 59))
        it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0)
    }

    /**
     * The next moment the brief should run, strictly after [nowMs], or 0 when it is off or no day is chosen.
     * A day on which it already ran does not run again.
     */
    fun nextRun(plan: BriefPlan, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        if (!plan.enabled || (plan.days and BriefPlan.ALL_DAYS) == 0) return 0
        var c = atTime(zone, nowMs, plan)
        for (i in 0..14) {
            if (runsOn(plan, c) && c.timeInMillis > nowMs && dayNumber(c.timeInMillis, zone) != plan.lastRunDay) return c.timeInMillis
            c = atTime(zone, c.timeInMillis, plan).also { it.add(Calendar.DAY_OF_MONTH, 1) }
        }
        return 0
    }

    /**
     * True when today's brief is due and has not run: its time has passed, today is one of its days, and not more
     * than [CATCH_UP_MS] has gone by. Used when the phone starts or the app opens, so a brief missed because the
     * phone was off is still given.
     */
    fun missedToday(plan: BriefPlan, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        if (!plan.enabled) return false
        val c = cal(zone, nowMs)
        if (!runsOn(plan, c)) return false
        if (dayNumber(nowMs, zone) == plan.lastRunDay) return false
        val at = atTime(zone, nowMs, plan).timeInMillis
        return nowMs >= at && nowMs - at <= CATCH_UP_MS
    }

    fun clock(plan: BriefPlan): String = "%02d:%02d".format(plan.hour.coerceIn(0, 23), plan.minute.coerceIn(0, 59))

    /** "08:15", "8:15", "8.15", "815", "8" → hour and minute, or null. */
    fun parseClock(s: String): Pair<Int, Int>? {
        val t = s.trim()
        Regex("^(\\d{1,2})[:.](\\d{2})$").find(t)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); return if (h in 0..23 && mi in 0..59) h to mi else null }
        Regex("^(\\d{1,2})$").find(t)?.let { m -> val h = m.groupValues[1].toInt(); return if (h in 0..23) h to 0 else null }
        Regex("^(\\d{1,2})(\\d{2})$").find(t)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); return if (h in 0..23 && mi in 0..59) h to mi else null }
        return null
    }

    private val DAY_NAMES = mapOf(
        "mon" to 0, "monday" to 0, "tue" to 1, "tuesday" to 1, "wed" to 2, "wednesday" to 2, "thu" to 3, "thursday" to 3,
        "fri" to 4, "friday" to 4, "sat" to 5, "saturday" to 5, "sun" to 6, "sunday" to 6
    )

    /** "all", "weekdays", "weekends", or a list like "mon,wed,fri" (also 0–6 numbers) → the day bits. Null when nothing is understood. */
    fun parseDays(s: String): Int? {
        val t = s.trim().lowercase()
        if (t.isEmpty()) return null
        if (t in setOf("all", "every", "everyday", "daily", "every day", "*")) return BriefPlan.ALL_DAYS
        if (t in setOf("weekdays", "weekday")) return 0b0011111
        if (t in setOf("weekends", "weekend")) return 0b1100000
        var bits = 0
        for (p in t.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }) {
            val b = DAY_NAMES[p] ?: p.toIntOrNull()?.takeIf { it in 0..6 } ?: return null
            bits = bits or (1 shl b)
        }
        return bits.takeIf { it != 0 }
    }

    fun daysText(days: Int): String = when (days and BriefPlan.ALL_DAYS) {
        BriefPlan.ALL_DAYS -> "daily"
        0b0011111 -> "weekdays"
        0b1100000 -> "weekends"
        else -> listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun").filterIndexed { i, _ -> (days and (1 shl i)) != 0 }.joinToString(",")
    }

    /**
     * What the agent is told when the brief runs. It says who is asking and what the agent can reach, then leaves
     * the content to the agent: what is worth saying today, in what order, how long, in which language.
     */
    fun prompt(plan: BriefPlan, nowMs: Long, zone: TimeZone = TimeZone.getDefault(), manual: Boolean = false): String {
        val c = cal(zone, nowMs)
        val now = "%04d-%02d-%02d %02d:%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        return buildString {
            append("[Daily brief] ")
            append(if (manual) "The person asked for their brief now. " else "It is the time the person chose for their daily brief (")
            if (!manual) append(clock(plan)).append("). ")
            append("Local time ").append(now).append(". ")
            append("Give it: decide what is worth their attention today and say it the way a thoughtful assistant would to someone who has just started their day, in their own language, in a length that is pleasant to listen to. ")
            append("You can look at what the phone knows — `radar_list` (what is coming up, owed or promised, with the inbox of messages waiting for you to read), the money ledger, the brain, recent notifications and messages, the calendar-like items you have, and the web for things like weather or news — and use whatever helps. ")
            if (plan.speak) append("`brief_say` plays your words aloud through the phone's voice; call it with the text for each part you want heard. ")
            else append("Speaking is off for this brief, so `brief_say` shows your words as a notification instead of playing them. ")
            append("Part of the morning is a short review of yesterday and today: `evidence_day` for what happened and what the record holds, `life_status` for the safety net, `attention_status` for how the phone was used, `health_summary` when they track their health, and `deal_list` for negotiations that need a follow-up; mention what matters and keep what is missing. ")
            append("When messages in the radar inbox name something with a time, an amount or a promise, read them in whatever language they are in and add what matters with `radar_add`. ")
            if (plan.style.isNotBlank()) append("What the person asked you to favour: ").append(plan.style.trim()).append(". ")
        }
    }

    fun toJson(p: BriefPlan): String = MiniJson.stringify(
        mapOf("enabled" to p.enabled, "hour" to p.hour, "minute" to p.minute, "days" to p.days, "speak" to p.speak, "style" to p.style, "last" to p.lastRunDay)
    )

    fun fromJson(src: String): BriefPlan {
        if (src.isBlank()) return BriefPlan()
        return try {
            val o = MiniJson.obj(MiniJson.parse(src)); val d = BriefPlan()
            BriefPlan(
                enabled = MiniJson.bool(o["enabled"], d.enabled), hour = MiniJson.int(o["hour"], d.hour).coerceIn(0, 23),
                minute = MiniJson.int(o["minute"], d.minute).coerceIn(0, 59), days = MiniJson.int(o["days"], d.days).and(BriefPlan.ALL_DAYS),
                speak = MiniJson.bool(o["speak"], d.speak), style = MiniJson.str(o["style"]), lastRunDay = MiniJson.int(o["last"], 0)
            )
        } catch (_: Exception) { BriefPlan() }
    }
}
