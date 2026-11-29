// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.health

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.hub.Names
import ai.zyraxon.assistant.life.Tool
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.util.TimeZone

/** The health timeline on the phone: what is recorded, the dose reminders, and the summary for a doctor's visit. */
object HealthRuntime {

    val NAMES = setOf("health_add", "health_med", "health_list", "health_summary")

    private const val FILE = "health.json"
    private var entries: MutableList<Entry> = ArrayList()
    private var meds: MutableList<Medicine> = ArrayList()
    @Volatile private var loaded = false
    @Volatile private var lastDoseNotified = 0L

    private fun load(c: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        val (e, m) = Health.fromJson(Tool.read(c, FILE)); entries = e.toMutableList(); meds = m.toMutableList()
    }

    private fun save(c: Context) = synchronized(this) {
        if (entries.size > 20000) entries = entries.takeLast(15000).toMutableList()
        Tool.write(c, FILE, Health.toJson(entries, meds)); HealthAlarm.schedule(c)
    }

    fun medicines(c: Context): List<Medicine> { load(c); return synchronized(this) { meds.toList() } }
    fun entries(c: Context): List<Entry> { load(c); return synchronized(this) { entries.toList() } }

    /** Shows the doses that are due now (once each) and sets the next alarm. */
    fun remind(c: Context) {
        try {
            load(c)
            val now = System.currentTimeMillis()
            Names.prepare(c)
            for (m in medicines(c)) for (t in m.times) {
                val mins = Health.minutesOf(t); if (mins < 0) continue
                val cal = java.util.Calendar.getInstance().also { it.timeInMillis = now; it.set(java.util.Calendar.HOUR_OF_DAY, 0); it.set(java.util.Calendar.MINUTE, 0); it.set(java.util.Calendar.SECOND, 0); it.set(java.util.Calendar.MILLISECOND, 0) }
                val at = cal.timeInMillis + mins * 60_000L
                if (now >= at && now - at < 5 * 60_000L && at > lastDoseNotified - 1 && !(m.endMs > 0 && at > m.endMs) && !(m.startMs > 0 && at < m.startMs)) {
                    DeviceBridge.notify(c, Names.of("ওষুধের সময়"), m.name + (if (m.dose.isNotBlank()) " " + m.dose else ""))
                }
            }
            lastDoseNotified = now
        } catch (_: Exception) {}
        HealthAlarm.schedule(c)
    }

    private fun entryJson(e: Entry): JSONObject = JSONObject().put("id", e.id).put("when", e.ms).put("kind", e.kind).put("title", e.title)
        .put("value", if (e.value.isNaN()) JSONObject.NULL else e.value).put("unit", e.unit).put("severity", e.severity).put("note", e.note)

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        load(c)
        val now = System.currentTimeMillis(); val zone = TimeZone.getDefault()
        return when (name) {
            "health_add" -> {
                val title = args.optString("title").trim()
                if (title.isEmpty()) return Tool.err("no-title", "say what to record (e.g. headache, blood pressure, sleep)")
                val v = if (args.has("value")) args.optDouble("value", Double.NaN) else Double.NaN
                val e = Entry("h" + java.lang.Long.toString(now, 36) + (entries.size % 36), Tool.moment(args.optString("when")).takeIf { it > 0 } ?: now, Health.kindOf(args.optString("kind", "note")), title.take(120),
                    v, args.optString("unit").take(20), if (args.has("severity")) args.optInt("severity").coerceIn(0, 10) else -1, args.optString("note").take(400))
                synchronized(this) { entries.add(e) }; save(c)
                Tool.ok(entryJson(e), "recorded: ${e.kind} — ${e.title}")
            }
            "health_med" -> when (args.optString("action", "list").lowercase()) {
                "add" -> {
                    val n = args.optString("name").trim()
                    if (n.isEmpty()) return Tool.err("no-name", "give the medicine's name")
                    val times = args.optString("times").split(',', ' ', ';').map { it.trim() }.filter { Health.minutesOf(it) >= 0 }
                    val days = args.optInt("days", 0)
                    val m = Medicine("m" + java.lang.Long.toString(now, 36), n.take(80), args.optString("dose").take(60), times, now, if (days > 0) now + days * 86_400_000L else 0L, args.optString("note").take(200))
                    synchronized(this) { meds.removeAll { it.name.equals(m.name, true) }; meds.add(m) }; save(c)
                    Tool.ok(JSONObject().put("id", m.id).put("times", org.json.JSONArray(times)), "${m.name}: ${if (times.isEmpty()) "no reminder times" else "reminders at " + times.joinToString(", ")}")
                }
                "remove" -> { val n = args.optString("name"); val gone = synchronized(this) { meds.removeAll { it.name.equals(n, true) || it.id == n } }; save(c); if (gone) Tool.ok(true, "removed") else Tool.err("not-found", "no such medicine") }
                "taken" -> {
                    val n = args.optString("name").trim()
                    val e = Entry("h" + java.lang.Long.toString(now, 36), now, "dose", n.ifEmpty { "dose" }, Double.NaN, "", -1, args.optString("note").take(200))
                    synchronized(this) { entries.add(e) }; save(c); Tool.ok(true, "dose recorded: ${e.title}")
                }
                else -> {
                    val next = Health.nextDose(medicines(c), now, zone)
                    Tool.ok(Tool.arr(medicines(c).map { JSONObject().put("id", it.id).put("name", it.name).put("dose", it.dose).put("times", org.json.JSONArray(it.times)).put("until_ms", it.endMs) }),
                        "${medicines(c).size} medicines" + (next?.let { ", next: ${it.second.name}" } ?: ""))
                }
            }
            "health_list" -> {
                val days = args.optInt("days", 30); val kind = args.optString("kind"); val q = args.optString("query").lowercase()
                val rows = entries(c).filter { it.ms >= now - days * 86_400_000L && (kind.isBlank() || it.kind == kind) && (q.isEmpty() || it.title.lowercase().contains(q)) }
                    .sortedByDescending { it.ms }.take(args.optInt("limit", 40).coerceIn(1, 200))
                Tool.ok(Tool.arr(rows.map { entryJson(it) }), "${rows.size} entries")
            }
            "health_summary" -> {
                val d = args.optInt("days", 14)
                val lines = Health.summary(entries(c), medicines(c), now, d, zone)
                val missed = Health.missedDoses(medicines(c), entries(c), now, zone = zone)
                Tool.ok(JSONObject().put("lines", org.json.JSONArray(lines)).put("missed_doses", org.json.JSONArray(missed.map { it.second.name })), lines.joinToString("\n"))
            }
            else -> Tool.err("unknown-tool", name)
        }
    }
}

object HealthAlarm {
    private const val CODE = 7104
    private fun pending(c: Context): PendingIntent =
        PendingIntent.getBroadcast(c, CODE, Intent(c, HealthReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))

    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pending(c)
            val next = Health.nextDose(HealthRuntime.medicines(c), System.currentTimeMillis())
            if (next == null) { am.cancel(pi); return }
            try {
                if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.first, pi) else am.setExact(AlarmManager.RTC_WAKEUP, next.first, pi)
            } catch (_: SecurityException) {
                if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.first, pi) else am.set(AlarmManager.RTC_WAKEUP, next.first, pi)
            }
        } catch (_: Exception) {}
    }
}

class HealthReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { HealthRuntime.remind(context.applicationContext) } finally { pending.finish() } }.start()
    }
}
