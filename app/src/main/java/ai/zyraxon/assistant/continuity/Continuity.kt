// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.continuity

import ai.zyraxon.assistant.core.MiniJson

data class Trusted(val name: String, val phone: String)

/** One thing the person's family would need to find: where it is and who to call. Never a secret itself. */
data class LifeNote(
    val id: String, val category: String, val title: String, val where: String = "", val who: String = "",
    val detail: String = "", val share: Boolean = false, val createdMs: Long = 0
)

/**
 * The continuity plan: how long of silence is unusual for this person, who to tell, and what to say.
 * Silence means the phone shows no sign that the person is using it; a check-in comes first, so an
 * ordinary quiet day never alerts anyone.
 */
data class LifePlan(
    val enabled: Boolean = false,
    /** Hours without any sign of use before the phone asks "are you OK?". */
    val silentHours: Int = 72,
    /** Hours the person has to answer that question before the trusted people are told. */
    val graceHours: Int = 12,
    val contacts: List<Trusted> = emptyList(),
    /** What the trusted people read. Empty = a plain default. */
    val message: String = "",
    /** How the trusted people know the person: the name used in the message. */
    val name: String = "",
    val pausedUntilMs: Long = 0,
    val lastActiveMs: Long = 0,
    val checkInSentMs: Long = 0,
    val alertSentMs: Long = 0
)

enum class Stage { OK, CHECK_IN, WAIT, ALERT, ALERTED, PAUSED }

object Continuity {

    const val HOUR = 3_600_000L
    const val MIN_SILENT_HOURS = 6
    const val MIN_GRACE_HOURS = 1

    /** What should happen now. Pure: the same plan and time always give the same answer. */
    fun stage(p: LifePlan, nowMs: Long): Stage {
        if (!p.enabled) return Stage.OK
        if (p.contacts.isEmpty()) return Stage.OK
        if (nowMs < p.pausedUntilMs) return Stage.PAUSED
        val silent = nowMs - p.lastActiveMs
        if (p.lastActiveMs <= 0 || silent < p.silentHours.coerceAtLeast(MIN_SILENT_HOURS) * HOUR) return Stage.OK
        // Silent for long enough. Has the person been asked since they were last seen?
        if (p.checkInSentMs < p.lastActiveMs) return Stage.CHECK_IN
        if (p.alertSentMs >= p.checkInSentMs) return Stage.ALERTED
        return if (nowMs - p.checkInSentMs >= p.graceHours.coerceAtLeast(MIN_GRACE_HOURS) * HOUR) Stage.ALERT else Stage.WAIT
    }

    /** When to look again: the moment the next stage could begin, or 0 when nothing is pending. */
    fun nextLook(p: LifePlan, nowMs: Long): Long {
        if (!p.enabled || p.contacts.isEmpty()) return 0
        if (nowMs < p.pausedUntilMs) return p.pausedUntilMs
        return when (stage(p, nowMs)) {
            Stage.OK -> p.lastActiveMs + p.silentHours.coerceAtLeast(MIN_SILENT_HOURS) * HOUR
            Stage.WAIT -> p.checkInSentMs + p.graceHours.coerceAtLeast(MIN_GRACE_HOURS) * HOUR
            Stage.ALERTED -> 0L
            else -> nowMs + 60_000
        }.let { if (it <= nowMs && it != 0L) nowMs + 60_000 else it }
    }

    /** The person was seen: everything starts over. */
    fun seen(p: LifePlan, nowMs: Long): LifePlan = p.copy(lastActiveMs = nowMs, checkInSentMs = 0, alertSentMs = 0)

    /** The text the trusted people receive. Shared notes add where things are, so the message is useful and not only alarming. */
    fun alertText(p: LifePlan, ownerName: String, notes: List<LifeNote>, nowMs: Long): String {
        val who = ownerName.ifBlank { "your contact" }
        val hours = ((nowMs - p.lastActiveMs) / HOUR).coerceAtLeast(1)
        val base = p.message.trim().ifBlank {
            "ZYRAXON on $who's phone: there has been no sign of $who for about $hours hours and a check-in went unanswered. Please call or visit $who."
        }
        val shared = notes.filter { it.share }.take(8)
        if (shared.isEmpty()) return base.take(900)
        val extra = shared.joinToString("; ") { n -> n.title + (if (n.where.isNotBlank()) " → " + n.where else "") + (if (n.who.isNotBlank()) " (" + n.who + ")" else "") }
        return (base + " Notes left for you: " + extra).take(900)
    }

    fun normalizePhone(s: String): String = s.filter { it.isDigit() || it == '+' }.let { if (it.count { c -> c.isDigit() } >= 5) it else "" }

    fun toJson(p: LifePlan, notes: List<LifeNote>): String = MiniJson.stringify(
        mapOf(
            "enabled" to p.enabled, "silent" to p.silentHours, "grace" to p.graceHours, "message" to p.message, "name" to p.name, "paused" to p.pausedUntilMs,
            "active" to p.lastActiveMs, "checkin" to p.checkInSentMs, "alert" to p.alertSentMs,
            "contacts" to p.contacts.map { mapOf("name" to it.name, "phone" to it.phone) },
            "notes" to notes.map { mapOf("id" to it.id, "cat" to it.category, "title" to it.title, "where" to it.where, "who" to it.who, "detail" to it.detail, "share" to it.share, "at" to it.createdMs) }
        )
    )

    fun fromJson(src: String): Pair<LifePlan, List<LifeNote>> {
        if (src.isBlank()) return LifePlan() to emptyList()
        return try {
            val o = MiniJson.obj(MiniJson.parse(src)); val d = LifePlan()
            val plan = LifePlan(
                enabled = MiniJson.bool(o["enabled"]), silentHours = MiniJson.int(o["silent"], d.silentHours), graceHours = MiniJson.int(o["grace"], d.graceHours),
                contacts = MiniJson.list(o["contacts"]).map { MiniJson.obj(it) }.map { Trusted(MiniJson.str(it["name"]), MiniJson.str(it["phone"])) }.filter { it.phone.isNotBlank() },
                message = MiniJson.str(o["message"]), name = MiniJson.str(o["name"]), pausedUntilMs = MiniJson.long(o["paused"]), lastActiveMs = MiniJson.long(o["active"]),
                checkInSentMs = MiniJson.long(o["checkin"]), alertSentMs = MiniJson.long(o["alert"])
            )
            val notes = MiniJson.list(o["notes"]).map { MiniJson.obj(it) }.map {
                LifeNote(MiniJson.str(it["id"]), MiniJson.str(it["cat"]), MiniJson.str(it["title"]), MiniJson.str(it["where"]), MiniJson.str(it["who"]), MiniJson.str(it["detail"]), MiniJson.bool(it["share"]), MiniJson.long(it["at"]))
            }
            plan to notes
        } catch (_: Exception) { LifePlan() to emptyList() }
    }
}
