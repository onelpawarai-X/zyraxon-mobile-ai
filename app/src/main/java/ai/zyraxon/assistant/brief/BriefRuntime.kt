// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.brief

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.MainActivity
import ai.zyraxon.assistant.auto.AutoTools
import ai.zyraxon.assistant.hub.Names
import ai.zyraxon.assistant.radar.RadarRuntime
import ai.zyraxon.assistant.viewmodel.ZyraxonViewModel
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The morning brief on the phone: the saved plan, the two tools the agent uses (`brief_say`, `brief_schedule`),
 * the alarm, and the service that runs the brief with the app closed.
 *
 * The plan holds only the brief's own settings. The phone's automation level is a different setting in a
 * different file, and nothing here reads or writes it.
 */
object BriefRuntime {

    val NAMES = setOf("brief_say", "brief_schedule")

    /** Set by the ViewModel: plays text through the phone's voice. */
    @Volatile var speaker: ((String) -> Unit)? = null

    /** True while a brief is being given; `brief_say` then follows the plan's speaking choice. */
    @Volatile var inBrief = false
    @Volatile var said = false

    private fun file(c: Context) = File(AutoTools.dir(c), "brief.json")
    @Volatile private var cache: BriefPlan? = null

    fun plan(c: Context): BriefPlan = cache ?: synchronized(this) {
        cache ?: Brief.fromJson(file(c).takeIf { it.isFile }?.readText().orEmpty()).also { cache = it }
    }

    fun save(c: Context, p: BriefPlan) = synchronized(this) {
        cache = p
        runCatching { file(c).writeText(Brief.toJson(p)) }
        BriefAlarm.schedule(c)
    }

    private fun ok(data: Any?, summary: String) = JSONObject().put("ok", true).put("summary", summary).put("data", data)
    private fun err(error: String, summary: String) = JSONObject().put("ok", false).put("error", error).put("summary", summary)

    private fun planJson(p: BriefPlan, c: Context): JSONObject = JSONObject()
        .put("enabled", p.enabled).put("time", Brief.clock(p)).put("days", Brief.daysText(p.days)).put("speak", p.speak).put("style", p.style)
        .put("next_run_ms", Brief.nextRun(p, System.currentTimeMillis())).put("notification_access", RadarRuntime.notificationAccess(c))

    fun run(c: Context, name: String, args: JSONObject): JSONObject = when (name) {
        "brief_say" -> {
            val text = args.optString("text").trim()
            if (text.isEmpty()) err("no-text", "give the words to say")
            else {
                val p = plan(c)
                val aloud = if (args.has("aloud")) args.optBoolean("aloud") else (if (inBrief) p.speak else true)
                val sp = speaker
                said = true
                if (aloud && sp != null) { sp(text); ok(true, "spoken") }
                else { Names.prepare(c); DeviceBridge.notify(c, Names.of("সকালের ব্রিফ"), text.take(900)); ok(true, "shown as a notification") }
            }
        }
        "brief_schedule" -> {
            var p = plan(c)
            when (args.optString("action", "status").lowercase()) {
                "status" -> ok(planJson(p, c), if (p.enabled) "brief ${Brief.daysText(p.days)} at ${Brief.clock(p)}" else "brief is off")
                "run_now" -> { BriefService.start(c, manual = true); ok(true, "giving the brief now") }
                "off" -> { p = p.copy(enabled = false); save(c, p); ok(planJson(p, c), "brief off") }
                "on", "set" -> {
                    var bad: String? = null
                    val tm = args.optString("time")
                    if (tm.isNotBlank()) { val hm = Brief.parseClock(tm); if (hm != null) p = p.copy(hour = hm.first, minute = hm.second) else bad = "time must look like 07:30" }
                    val dy = args.optString("days")
                    if (dy.isNotBlank()) { val bits = Brief.parseDays(dy); if (bits != null) p = p.copy(days = bits) else bad = "days: all, weekdays, weekends or mon,tue,…" }
                    if (args.has("speak")) p = p.copy(speak = args.optBoolean("speak"))
                    if (args.has("style")) p = p.copy(style = args.optString("style").trim().take(300))
                    val badMsg = bad
                    if (badMsg != null) err("bad-argument", badMsg)
                    else {
                        p = p.copy(enabled = true); save(c, p)
                        ok(planJson(p, c), "brief ${Brief.daysText(p.days)} at ${Brief.clock(p)}${if (p.speak) ", spoken" else ", as a notification"}")
                    }
                }
                else -> err("bad-action", "action must be status, set, on, off or run_now")
            }
        }
        else -> err("unknown-tool", name)
    }

    /** Called when the phone starts or the app opens: a brief missed because the phone was off is still given. */
    fun catchUp(c: Context) {
        try {
            val p = plan(c)
            if (Brief.missedToday(p, System.currentTimeMillis()) && !inBrief) BriefService.start(c, manual = false)
            else BriefAlarm.schedule(c)
        } catch (_: Exception) {}
    }
}

object BriefAlarm {
    private const val CODE = 7102

    private fun pending(c: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(c, CODE, Intent(c, BriefReceiver::class.java), flags)
    }

    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val at = Brief.nextRun(BriefRuntime.plan(c), System.currentTimeMillis())
            val pi = pending(c)
            if (at <= 0) { am.cancel(pi); return }
            try {
                if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (_: SecurityException) {   // exact alarms not allowed: Android still fires this one within minutes
                if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.set(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: Exception) {}
    }
}

class BriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { BriefService.start(context.applicationContext, manual = false) }
}

/** Brings the alarms back after the phone restarts or the app is updated, and gives a brief that was missed. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try { RadarRuntime.remind(app); BriefRuntime.catchUp(app); ai.zyraxon.assistant.continuity.LifeAlarm.schedule(app); ai.zyraxon.assistant.health.HealthAlarm.schedule(app) } catch (_: Exception) {} finally { pending.finish() }
        }.start()
    }
}

/** Runs the brief with the app closed: starts the assistant, lets it work, makes sure the person hears or sees something. */
class BriefService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manual = intent?.getBooleanExtra(EXTRA_MANUAL, false) ?: false
        Names.prepare(this)
        try { startForeground(NOTE_ID, note(Names.of("সকালের ব্রিফ"), Names.of("তৈরি হচ্ছে…"))) } catch (_: Exception) {}
        Thread {
            try { give(manual) } catch (_: Exception) {} finally {
                BriefRuntime.inBrief = false
                runCatching { BriefAlarm.schedule(this) }
                runCatching { stopForeground(true) }
                stopSelf(startId)
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun give(manual: Boolean) {
        if (BriefRuntime.inBrief) return
        val plan = BriefRuntime.plan(this)
        if (!manual && !plan.enabled) return
        val now = System.currentTimeMillis()
        if (!manual) {
            if (plan.lastRunDay == Brief.dayNumber(now)) return    // once a day, even if the alarm and a catch-up both fire
            if (!Brief.runsOn(plan, java.util.Calendar.getInstance())) return
        }
        BriefRuntime.save(this, plan.copy(lastRunDay = if (manual) plan.lastRunDay else Brief.dayNumber(now)))
        BriefRuntime.inBrief = true; BriefRuntime.said = false
        RadarRuntime.remind(this)
        val prompt = Brief.prompt(plan, now, TimeZone.getDefault(), manual)
        val done = CountDownLatch(1)
        var reply = ""
        val vm = ZyraxonViewModel.shared(application)
        vm.runBrief(prompt) { text -> reply = text; done.countDown() }
        done.await(8, TimeUnit.MINUTES)
        if (!BriefRuntime.said) {
            // The assistant gave no spoken part: its written answer, or the radar's own lines, still reach the person.
            val fallback = reply.trim().ifBlank { digest() }
            if (fallback.isNotBlank()) BriefRuntime.run(this, "brief_say", JSONObject().put("text", fallback))
        }
        // Give the voice time to finish before the service lets go of the process.
        Thread.sleep(2000)
    }

    private fun digest(): String {
        val b = RadarRuntime.book(this); val now = System.currentTimeMillis(); val z = TimeZone.getDefault()
        val lines = (b.overdue(now, z) + b.today(now, z)).take(6).map { ai.zyraxon.assistant.radar.Radar.line(it, z) }
        return lines.joinToString("\n")
    }

    private fun note(title: String, text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Brief", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle(title).setContentText(text).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentIntent(open).setOngoing(true).build()
    }

    companion object {
        private const val CHANNEL = "zyraxon_brief"
        private const val NOTE_ID = 7102
        const val EXTRA_MANUAL = "manual"

        fun start(c: Context, manual: Boolean) {
            val i = Intent(c, BriefService::class.java).putExtra(EXTRA_MANUAL, manual)
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            } catch (_: Exception) {
                // Android refused a background start: the person still gets a notification that opens the app.
                runCatching { Names.prepare(c); DeviceBridge.notify(c, Names.of("সকালের ব্রিফ"), Names.of("ব্রিফ তৈরি করতে অ্যাপ খুলুন")) }
            }
        }
    }
}
