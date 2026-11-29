// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.continuity

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.MainActivity
import ai.zyraxon.assistant.hub.Names
import ai.zyraxon.assistant.life.Tool
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject

/**
 * Continuity on the phone: the plan, the life map, the check-in and the alert.
 *
 * "Seen" means the phone shows a sign that the person is using it (the app opens, a screen changes, the
 * person answers the check-in). Only after a long silence and an unanswered check-in are the trusted
 * people told, so an ordinary quiet day never alerts anyone.
 */
object LifeRuntime {

    val NAMES = setOf("life_status", "life_set", "life_note", "life_checkin")

    @Volatile private var plan: LifePlan? = null
    private var notes: MutableList<LifeNote> = ArrayList()
    private const val FILE = "life.json"
    @Volatile private var lastTouch = 0L

    private fun load(c: Context) = synchronized(this) {
        if (plan != null) return@synchronized
        val (p, n) = Continuity.fromJson(Tool.read(c, FILE))
        plan = p; notes = n.toMutableList()
    }

    fun plan(c: Context): LifePlan { load(c); return plan ?: LifePlan() }
    fun notes(c: Context): List<LifeNote> { load(c); return synchronized(this) { notes.toList() } }

    private fun save(c: Context, p: LifePlan) = synchronized(this) {
        plan = p
        Tool.write(c, FILE, Continuity.toJson(p, notes))
        LifeAlarm.schedule(c)
    }

    /** A sign that the person is there. Cheap; at most one write every five minutes. */
    @JvmStatic fun touch(c: Context) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastTouch < 5 * 60_000L) return
            lastTouch = now
            val p = plan(c)
            if (!p.enabled && p.lastActiveMs > 0) return
            save(c, Continuity.seen(p, now))
        } catch (_: Exception) {}
    }

    /** Looks at the plan and does what the stage asks. Safe to call as often as wanted. */
    fun check(c: Context) {
        try {
            val now = System.currentTimeMillis()
            val p = plan(c)
            Names.prepare(c)
            when (Continuity.stage(p, now)) {
                Stage.CHECK_IN -> {
                    DeviceBridge.notify(c, Names.of("আপনি ঠিক আছেন তো?"), Names.of("কয়েক দিন আপনার কোনো সাড়া পাইনি। অ্যাপটা খুলে জানান যে আপনি ভালো আছেন, নইলে আপনার বিশ্বস্ত মানুষদের জানানো হবে।"))
                    save(c, p.copy(checkInSentMs = now))
                }
                Stage.ALERT -> {
                    val text = Continuity.alertText(p, p.name, notes(c), now)
                    val sent = p.contacts.count { sms(c, it.phone, text) }
                    save(c, p.copy(alertSentMs = now))
                    DeviceBridge.notify(c, Names.of("বিশ্বস্ত মানুষদের জানানো হয়েছে"), if (sent > 0) Names.of("বার্তা পাঠানো হয়েছে: ") + sent else Names.of("SMS পাঠানোর অনুমতি নেই — অ্যাপ সেটিংসে SMS অনুমতি দিন"))
                }
                else -> {}
            }
        } catch (_: Exception) {}
        LifeAlarm.schedule(c)
    }

    private fun sms(c: Context, phone: String, text: String): Boolean {
        if (phone.isBlank()) return false
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            @Suppress("DEPRECATION")
            val sm = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(android.telephony.SmsManager::class.java) else android.telephony.SmsManager.getDefault()
            sm.sendMultipartTextMessage(phone, null, sm.divideMessage(text), null, null); true
        } catch (_: Exception) { false }
    }

    private fun planJson(c: Context, p: LifePlan): JSONObject = JSONObject()
        .put("enabled", p.enabled).put("name", p.name).put("silent_hours", p.silentHours).put("grace_hours", p.graceHours).put("message", p.message)
        .put("contacts", Tool.arr(p.contacts.map { JSONObject().put("name", it.name).put("phone", it.phone) }))
        .put("last_seen_ms", p.lastActiveMs).put("paused_until_ms", p.pausedUntilMs)
        .put("stage", Continuity.stage(p, System.currentTimeMillis()).name.lowercase())
        .put("sms_allowed", c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED)
        .put("notes", notes(c).size)

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        load(c)
        var p = plan(c); val now = System.currentTimeMillis()
        return when (name) {
            "life_status" -> Tool.ok(planJson(c, p), if (p.enabled) "continuity on: ${p.contacts.size} trusted, check-in after ${p.silentHours} h of silence" else "continuity off")
            "life_checkin" -> { save(c, Continuity.seen(p, now)); Tool.ok(true, "noted — you are fine") }
            "life_set" -> {
                if (args.has("name")) p = p.copy(name = args.optString("name").trim().take(60))
                if (args.has("silent_hours")) p = p.copy(silentHours = args.optInt("silent_hours").coerceIn(Continuity.MIN_SILENT_HOURS, 24 * 30))
                if (args.has("grace_hours")) p = p.copy(graceHours = args.optInt("grace_hours").coerceIn(Continuity.MIN_GRACE_HOURS, 24 * 7))
                if (args.has("message")) p = p.copy(message = args.optString("message").trim().take(600))
                if (args.has("pause_days")) p = p.copy(pausedUntilMs = if (args.optInt("pause_days") > 0) now + args.optInt("pause_days").coerceIn(1, 365) * 86_400_000L else 0L)
                val addPhone = Continuity.normalizePhone(args.optString("add_phone"))
                if (args.optString("add_phone").isNotBlank()) {
                    if (addPhone.isEmpty()) return Tool.err("bad-phone", "that does not look like a phone number")
                    p = p.copy(contacts = p.contacts.filter { it.phone != addPhone } + Trusted(args.optString("add_name").trim().take(60), addPhone))
                }
                if (args.optString("remove_phone").isNotBlank()) { val r = Continuity.normalizePhone(args.optString("remove_phone")); p = p.copy(contacts = p.contacts.filter { it.phone != r }) }
                if (args.has("enabled")) {
                    val on = args.optBoolean("enabled")
                    if (on && p.contacts.isEmpty()) return Tool.err("no-contacts", "add at least one trusted person first (add_name + add_phone)")
                    p = p.copy(enabled = on)
                    if (on) p = Continuity.seen(p, now)
                }
                save(c, p)
                Tool.ok(planJson(c, p), if (p.enabled) "continuity on" else "continuity saved (off)")
            }
            "life_note" -> when (args.optString("action", "list").lowercase()) {
                "add" -> {
                    val title = args.optString("title").trim()
                    if (title.isEmpty()) return Tool.err("no-title", "give the note a title")
                    val n = LifeNote("n" + java.lang.Long.toString(now, 36), args.optString("category", "other").take(30), title.take(120), args.optString("where").take(300),
                        args.optString("who").take(200), args.optString("detail").take(600), args.optBoolean("share"), now)
                    synchronized(this) { notes.add(n) }; save(c, p)
                    Tool.ok(JSONObject().put("id", n.id), "kept: ${n.title}")
                }
                "remove" -> { val id = args.optString("id"); val gone = synchronized(this) { notes.removeAll { it.id == id } }; save(c, p); if (gone) Tool.ok(true, "removed") else Tool.err("not-found", "no such note") }
                else -> {
                    val cat = args.optString("category")
                    val rows = notes(c).filter { cat.isBlank() || it.category.equals(cat, true) }
                    Tool.ok(Tool.arr(rows.map { JSONObject().put("id", it.id).put("category", it.category).put("title", it.title).put("where", it.where).put("who", it.who).put("detail", it.detail).put("share", it.share) }), "${rows.size} notes")
                }
            }
            else -> Tool.err("unknown-tool", name)
        }
    }
}

object LifeAlarm {
    private const val CODE = 7103
    private fun pending(c: Context): PendingIntent =
        PendingIntent.getBroadcast(c, CODE, Intent(c, LifeReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))

    /** Looks again at the moment the next stage could begin, and at the latest in six hours. */
    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = System.currentTimeMillis()
            val p = LifeRuntime.plan(c); val pi = pending(c)
            if (!p.enabled || p.contacts.isEmpty()) { am.cancel(pi); return }
            val at = minOf(Continuity.nextLook(p, now).takeIf { it > 0 } ?: (now + 6 * 3_600_000L), now + 6 * 3_600_000L).coerceAtLeast(now + 60_000L)
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.set(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: Exception) {}
    }
}

class LifeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { LifeRuntime.check(context.applicationContext) } finally { pending.finish() } }.start()
    }
}
