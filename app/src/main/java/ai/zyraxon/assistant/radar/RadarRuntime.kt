// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.radar

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.auto.AutoTools
import ai.zyraxon.assistant.brief.BriefRuntime
import ai.zyraxon.assistant.hub.Names
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.TimeZone

/**
 * The radar on the phone: the book on disk, the tools the agent uses, the reminder alarm.
 *
 * Messages arrive from the SMS receiver and the notification listener (both already there for the
 * autopilot). Each is read by [Radar.read]; what is clear becomes an item, what might matter waits in
 * the inbox for the agent. Nothing here is specific to a country, a bank or a language.
 */
object RadarRuntime {

    val NAMES = setOf("radar_list", "radar_add", "radar_update", "radar_settings")

    @Volatile private var cache: Radar.Book? = null
    private fun file(c: Context) = File(AutoTools.dir(c), "radar.json")

    fun book(c: Context): Radar.Book = cache ?: synchronized(this) {
        cache ?: Radar.Book.fromJson(file(c).takeIf { it.isFile }?.readText().orEmpty()).also { cache = it }
    }

    fun save(c: Context) = synchronized(this) {
        val b = book(c); b.prune(System.currentTimeMillis())
        runCatching { file(c).writeText(b.toJson()) }
        Unit
    }

    /** One message from outside. Cheap; called on the receiver's worker thread. */
    fun ingest(c: Context, source: String, text: String) {
        try {
            val r = book(c).ingest(source, text, System.currentTimeMillis())
            if (r.added) { save(c); RadarAlarm.schedule(c) }
        } catch (_: Exception) {}
    }

    /** Shows the reminders that are due, once each, and sets the next alarm. Safe to call as often as wanted. */
    fun remind(c: Context) {
        try {
            Names.prepare(c)
            val b = book(c); val now = System.currentTimeMillis()
            val due = b.dueReminders(now)
            for (it in due) {
                val tail = if (it.amount.isNotBlank()) " · " + it.amount + (if (it.currency.isNotBlank()) " " + it.currency else "") else ""
                DeviceBridge.notify(c, Names.of("আজকের রাডার"), it.title.take(120) + tail)
                b.markNotified(it.id, now)
                if (b.settings.speakReminders) BriefRuntime.speaker?.invoke(it.title)
            }
            if (due.isNotEmpty()) save(c)
        } catch (_: Exception) {}
        RadarAlarm.schedule(c)
    }

    // ------------------------------------------------------------------ tools

    private fun ok(data: Any?, summary: String) = JSONObject().put("ok", true).put("summary", summary).put("data", data)
    private fun err(error: String, summary: String) = JSONObject().put("ok", false).put("error", error).put("summary", summary)

    private fun itemJson(it: Item, zone: TimeZone): JSONObject = JSONObject()
        .put("id", it.id).put("kind", it.kind.name.lowercase()).put("title", it.title).put("detail", it.detail)
        .put("when", if (it.dueMs > 0) Radar.line(it.copy(title = "", amount = "", kind = ItemKind.OTHER), zone).substringBefore(" [") else "")
        .put("all_day", it.allDay).put("amount", it.amount).put("currency", it.currency).put("source", it.source)
        .put("state", it.state.name.lowercase()).put("via", it.via)

    private fun arr(items: List<Item>, zone: TimeZone) = JSONArray().also { a -> items.forEach { a.put(itemJson(it, zone)) } }

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        val b = book(c); val zone = TimeZone.getDefault(); val now = System.currentTimeMillis()
        return when (name) {
            "radar_list" -> {
                val scope = args.optString("scope", "brief").lowercase()
                when (scope) {
                    "today" -> b.today(now, zone).let { ok(arr(it, zone), "${it.size} today") }
                    "upcoming" -> b.upcoming(now, args.optInt("days", 7), zone).let { ok(arr(it, zone), "${it.size} upcoming") }
                    "overdue" -> b.overdue(now, zone).let { ok(arr(it, zone), "${it.size} overdue") }
                    "undated" -> b.undated(now).let { ok(arr(it, zone), "${it.size} without a date") }
                    "all" -> b.all().let { ok(arr(it, zone), "${it.size} items") }
                    "inbox" -> b.inbox.let { list ->
                        ok(JSONArray().also { a -> list.forEach { x -> a.put(JSONObject().put("id", x.id).put("source", x.source).put("text", x.text).put("at", x.atMs)) } },
                            "${list.size} messages waiting to be read — add what matters with radar_add (from_inbox = id), then radar_update action=clear_inbox")
                    }
                    else -> {
                        val o = JSONObject()
                            .put("overdue", arr(b.overdue(now, zone), zone)).put("today", arr(b.today(now, zone), zone))
                            .put("upcoming", arr(b.upcoming(now, args.optInt("days", 7), zone), zone)).put("undated", arr(b.undated(now).take(10), zone))
                            .put("inbox_count", b.inbox.size).put("enabled", b.settings.enabled)
                        ok(o, "radar: ${b.overdue(now, zone).size} overdue, ${b.today(now, zone).size} today, ${b.upcoming(now, args.optInt("days", 7), zone).size} upcoming, ${b.inbox.size} in the inbox")
                    }
                }
            }
            "radar_add" -> {
                val title = args.optString("title").trim()
                if (title.isEmpty()) return err("no-title", "give the item a title")
                val m = args.optString("due").takeIf { it.isNotBlank() }?.let { Radar.parseDue(it, zone) }
                    ?: args.optLong("due_ms", 0).takeIf { it > 0 }?.let { RadarText.Moment(it, false) }
                val allDay = if (args.has("all_day")) args.optBoolean("all_day") else (m?.allDay ?: false)
                val it = b.addByAgent(
                    ItemKind.of(args.optString("kind", "other")), title, args.optString("detail"), m?.ms ?: 0L, allDay,
                    args.optString("amount"), args.optString("currency"), args.optString("source"), now, args.optString("from_inbox")
                )
                save(c); RadarAlarm.schedule(c)
                ok(itemJson(it, zone), "added: ${Radar.line(it, zone)}")
            }
            "radar_update" -> {
                val action = args.optString("action").lowercase()
                if (action == "clear_inbox") { b.clearInbox(args.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.optString(it) } }); save(c); return ok(b.inbox.size, "inbox cleared") }
                val item = b.find(args.optString("id")) ?: return err("not-found", "no such item")
                val r = when (action) {
                    "done" -> b.setState(item.id, ItemState.DONE)
                    "dismiss" -> b.setState(item.id, ItemState.DISMISSED)
                    "reopen" -> b.setState(item.id, ItemState.OPEN)
                    "snooze" -> {
                        val until = Radar.parseDue(args.optString("until"), zone)?.ms ?: (now + args.optLong("minutes", 60).coerceIn(1, 60L * 24 * 30) * 60_000L)
                        b.setState(item.id, ItemState.SNOOZED, until)
                    }
                    "remove" -> { b.remove(item.id); item }
                    else -> return err("bad-action", "action must be done, snooze, dismiss, reopen, remove or clear_inbox")
                }
                save(c); RadarAlarm.schedule(c)
                ok(r?.let { itemJson(it, zone) }, "$action: ${item.title.take(60)}")
            }
            "radar_settings" -> {
                var s = b.settings
                if (args.has("enabled")) s = s.copy(enabled = args.optBoolean("enabled"))
                if (args.has("lead_minutes")) s = s.copy(leadMinutes = args.optInt("lead_minutes").coerceIn(0, 24 * 60))
                if (args.has("morning_hour")) s = s.copy(morningHour = args.optInt("morning_hour").coerceIn(0, 23))
                if (args.has("speak_reminders")) s = s.copy(speakReminders = args.optBoolean("speak_reminders"))
                if (args.has("keep_days")) s = s.copy(keepDays = args.optInt("keep_days").coerceIn(1, 365))
                b.settings = s; save(c); RadarAlarm.schedule(c)
                ok(JSONObject().put("enabled", s.enabled).put("lead_minutes", s.leadMinutes).put("morning_hour", s.morningHour).put("speak_reminders", s.speakReminders).put("keep_days", s.keepDays)
                    .put("notification_access", notificationAccess(c)),
                    if (s.enabled) "radar on — reminders ${s.leadMinutes} min before, day-only items at ${s.morningHour}:00" else "radar off")
            }
            else -> err("unknown-tool", name)
        }
    }

    /** True when the notification listener is switched on, which the radar needs to see other apps' messages. */
    fun notificationAccess(c: Context): Boolean = runCatching {
        android.provider.Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().contains(c.packageName)
    }.getOrDefault(false)
}

/** One alarm at the next reminder, held by Android, so a reminder shows with the app closed. */
object RadarAlarm {
    private const val CODE = 7101

    private fun pending(c: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(c, CODE, Intent(c, RadarReceiver::class.java), flags)
    }

    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val at = RadarRuntime.book(c).nextReminderAt(System.currentTimeMillis())
            val pi = pending(c)
            if (at <= 0) { am.cancel(pi); return }
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.set(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: Exception) {}
    }
}

class RadarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { RadarRuntime.remind(context.applicationContext) } finally { pending.finish() }
        }.start()
    }
}
