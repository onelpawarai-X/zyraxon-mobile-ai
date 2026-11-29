// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.attention

import ai.zyraxon.assistant.AccessibilityBridge
import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.hub.Names
import ai.zyraxon.assistant.life.Tool
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import org.json.JSONObject

/**
 * Attention on the phone: which app is open and for how long, measured by the screen-change events the
 * accessibility service already sees, and the gentle nudge when a promise the person made to themselves is reached.
 */
object AttentionRuntime {

    val NAMES = setOf("attention_status", "attention_set")

    @Volatile private var plan: AttentionPlan? = null
    private var usage = Attention.Usage()
    private const val FILE = "attention.json"

    private var curPkg = ""
    private var curSince = 0L
    private val lastNudge = HashMap<String, Long>()
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var ticking = false
    private var appCtx: Context? = null

    private fun load(c: Context) = synchronized(this) {
        if (plan != null) return@synchronized
        val (p, u) = Attention.fromJson(Tool.read(c, FILE)); plan = p; usage = u
    }

    fun plan(c: Context): AttentionPlan { load(c); return plan ?: AttentionPlan() }
    private fun save(c: Context) = synchronized(this) { usage.prune(); Tool.write(c, FILE, Attention.toJson(plan ?: AttentionPlan(), usage)) }

    private fun interactive(c: Context): Boolean = runCatching { (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }.getOrDefault(true)

    /** Time in the open app since [curSince] goes into today's total (only while the screen is on). */
    private fun account(c: Context, now: Long) {
        if (curPkg.isNotEmpty() && curSince > 0 && interactive(c)) {
            val ms = (now - curSince).coerceIn(0, 10 * 60_000L)
            usage.add(Attention.dayOf(now), curPkg, ms)
        }
        curSince = now
    }

    /** Called by the accessibility service when another app comes to the front. */
    @JvmStatic fun onForeground(c: Context, pkg: String) {
        try {
            appCtx = c.applicationContext
            load(c)
            val now = System.currentTimeMillis()
            synchronized(this) { account(c, now); curPkg = pkg; curSince = now }
            val p = plan ?: return
            if (p.enabled && p.guards.any { it.pkg == pkg }) { evaluate(c, now); startTicker() }
        } catch (_: Exception) {}
    }

    private fun startTicker() {
        if (ticking) return
        ticking = true
        handler.postDelayed(object : Runnable {
            override fun run() {
                val c = appCtx
                try {
                    if (c != null) {
                        val now = System.currentTimeMillis()
                        synchronized(this@AttentionRuntime) { account(c, now) }
                        val p = plan
                        if (p != null && p.enabled && p.guards.any { it.pkg == curPkg } && interactive(c)) { evaluate(c, now); save(c) }
                        if (p != null && p.enabled && p.guards.any { it.pkg == curPkg }) { handler.postDelayed(this, 60_000L); return }
                    }
                } catch (_: Exception) {}
                ticking = false
            }
        }, 60_000L)
    }

    private fun evaluate(c: Context, now: Long) {
        val p = plan ?: return
        val used = usage.of(Attention.dayOf(now), curPkg)
        val n = Attention.check(p, curPkg, used, now) ?: return
        val last = lastNudge[curPkg] ?: 0L
        if (now - last < p.nudgeEveryMin.coerceAtLeast(1) * 60_000L) return
        lastNudge[curPkg] = now
        Names.prepare(c)
        val name = n.guard.label.ifBlank { n.guard.pkg }
        val body = when (n.reason) {
            Reason.QUIET -> Names.of("এখন আপনার নিজের ঠিক করা বিরতির সময়: ") + name
            Reason.LIMIT -> name + ": " + Names.of("আজ ") + n.usedMinutes + Names.of(" মিনিট হয়েছে (সীমা ") + n.guard.dailyMinutes + Names.of(")")
        } + (if (p.goal.isNotBlank()) " — " + p.goal else "")
        DeviceBridge.notify(c, Names.of("মনোযোগ"), body)
        if (p.firm) runCatching { AccessibilityBridge.pressHome() }
    }

    private fun labelOf(c: Context, pkg: String): String = runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    /** An installed app by package or by (part of) its name. */
    private fun resolve(c: Context, ref: String): String? {
        val r = ref.trim(); if (r.isEmpty()) return null
        return try {
            val pm = c.packageManager
            val apps = pm.getInstalledApplications(0)
            apps.firstOrNull { it.packageName == r }?.packageName
                ?: apps.firstOrNull { pm.getApplicationLabel(it).toString().equals(r, true) }?.packageName
                ?: apps.firstOrNull { pm.getApplicationLabel(it).toString().contains(r, true) }?.packageName
        } catch (_: Exception) { null }
    }

    private fun planJson(c: Context, p: AttentionPlan): JSONObject = JSONObject()
        .put("enabled", p.enabled).put("firm", p.firm).put("goal", p.goal).put("nudge_every_min", p.nudgeEveryMin)
        .put("guards", Tool.arr(p.guards.map { JSONObject().put("package", it.pkg).put("app", it.label).put("daily_minutes", it.dailyMinutes).put("quiet_from", it.quietFrom).put("quiet_to", it.quietTo) }))
        .put("accessibility_on", AccessibilityBridge.isOnPublic())

    fun run(c: Context, name: String, args: JSONObject): JSONObject {
        load(c)
        var p = plan(c); val now = System.currentTimeMillis()
        return when (name) {
            "attention_status" -> {
                synchronized(this) { account(c, now) }
                val day = Attention.dayOf(now)
                val top = usage.top(day, args.optInt("top", 6)).map { JSONObject().put("package", it.first).put("app", labelOf(c, it.first)).put("minutes", (it.second / 60_000L).toInt()) }
                val yesterday = Attention.dayOf(now - 86_400_000L)
                Tool.ok(planJson(c, p).put("today_minutes", (usage.total(day) / 60_000L).toInt()).put("yesterday_minutes", (usage.total(yesterday) / 60_000L).toInt()).put("top_today", Tool.arr(top)),
                    "today ${usage.total(day) / 60_000L} min on the phone" + (if (top.isNotEmpty()) ", most in ${top[0].optString("app")}" else ""))
            }
            "attention_set" -> {
                if (args.has("firm")) p = p.copy(firm = args.optBoolean("firm"))
                if (args.has("goal")) p = p.copy(goal = args.optString("goal").trim().take(160))
                if (args.has("nudge_every_min")) p = p.copy(nudgeEveryMin = args.optInt("nudge_every_min").coerceIn(1, 240))
                val ref = args.optString("app").ifBlank { args.optString("package") }
                if (ref.isNotBlank()) {
                    val pkg = resolve(c, ref) ?: return Tool.err("no-such-app", "no installed app matches \"$ref\"")
                    val old = p.guards.firstOrNull { it.pkg == pkg }
                    if (args.optBoolean("remove")) p = p.copy(guards = p.guards.filter { it.pkg != pkg })
                    else {
                        val g = Guard(pkg, labelOf(c, pkg), if (args.has("daily_minutes")) args.optInt("daily_minutes").coerceIn(0, 1440) else old?.dailyMinutes ?: 0,
                            if (args.has("quiet_from")) args.optInt("quiet_from").coerceIn(-1, 23) else old?.quietFrom ?: -1, if (args.has("quiet_to")) args.optInt("quiet_to").coerceIn(-1, 23) else old?.quietTo ?: -1)
                        p = p.copy(guards = p.guards.filter { it.pkg != pkg } + g)
                    }
                }
                if (args.has("enabled")) p = p.copy(enabled = args.optBoolean("enabled"))
                synchronized(this) { plan = p }; save(c)
                Tool.ok(planJson(c, p), if (p.enabled) "attention guard on (${p.guards.size} apps)" else "attention guard saved (off)")
            }
            else -> Tool.err("unknown-tool", name)
        }
    }
}
