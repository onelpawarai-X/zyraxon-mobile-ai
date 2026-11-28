// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.skills

/** A phone action the agent took, as the tool saw it. Unused fields stay NaN or empty. */
data class UiCall(
    val tool: String, val text: String = "", val app: String = "", val key: String = "",
    val x: Double = Double.NaN, val y: Double = Double.NaN, val y1: Double = Double.NaN, val y2: Double = Double.NaN
)

/**
 * Turns what the agent just did on the phone into a reusable skill.
 *
 * Teaching a skill by hand means starting a recording and doing the task once. This does the same
 * from the other side: while the agent works it keeps a journal of the steps that worked, and when a
 * task is finished the journal becomes a skill — the same kind a person records, so it runs, heals
 * and exports the same way. It uses only the JDK, so it is tested on a computer.
 */
object SkillLearner {

    /** The tools whose calls become steps. */
    val UI_TOOLS = setOf("open_app", "tap_text", "tap", "type_text", "press_key", "swipe")

    const val MAX_STEPS = 80

    /** A call goes in the journal as the step that would repeat it, with the element described the way skills find it again. */
    fun stepFor(c: UiCall, nodes: List<UiNode>): Step? = when (c.tool) {
        "open_app" -> c.app.takeIf { it.isNotBlank() }?.let { Step("open_app", value = it) }
        "tap_text" -> {
            val t = SkillEngine.norm(c.text)
            if (t.isEmpty()) null else {
                val i = nodes.indexOfFirst { SkillEngine.norm(it.text) == t }.takeIf { it >= 0 }
                    ?: nodes.indexOfFirst { SkillEngine.norm(it.text).contains(t) }
                if (i >= 0) Step("tap", Selector.capture(nodes, i)) else Step("tap", Selector(text = c.text))
            }
        }
        "tap" -> {
            if (c.x.isNaN() || c.y.isNaN()) null else {
                val i = nodes.indices.minByOrNull { Math.hypot(nodes[it].x - c.x, nodes[it].y - c.y) }
                if (i != null && Math.hypot(nodes[i].x - c.x, nodes[i].y - c.y) < 120) Step("tap", Selector.capture(nodes, i)) else null
            }
        }
        "type_text" -> {
            val i = nodes.indexOfFirst { it.editable }
            if (i >= 0 && c.text.isNotEmpty()) Step("type", Selector.capture(nodes, i), c.text) else null
        }
        "press_key" -> c.key.takeIf { it.isNotBlank() }?.let { Step("key", value = it) }
        "swipe" -> if (c.y1.isNaN() || c.y2.isNaN()) null else Step("scroll", value = if (c.y2 < c.y1) "fwd" else "back")
        else -> null
    }

    /**
     * What a run of steps becomes: a tap that was repeated because it did not take is kept once, runs of
     * scrolling collapse to one, and a field typed into twice keeps the last text.
     */
    fun tidy(steps: List<Step>): List<Step> {
        val out = ArrayList<Step>()
        for (s in steps) {
            val prev = out.lastOrNull()
            when {
                prev != null && s.op == "scroll" && prev.op == "scroll" && prev.value == s.value -> {}
                prev != null && s.op == "tap" && prev.op == "tap" && prev.sel == s.sel -> {}
                prev != null && s.op == "key" && prev.op == "key" && prev.value == s.value && s.value != "back" -> {}
                prev != null && s.op == "type" && prev.op == "type" && prev.sel == s.sel -> { out[out.size - 1] = s }
                prev != null && s.op == "open_app" && prev.op == "open_app" && prev.value == s.value -> {}
                else -> out += s
            }
        }
        return out.take(MAX_STEPS)
    }

    /** A run is worth offering as a skill when it did something: at least two real actions besides opening the app. */
    fun worth(steps: List<Step>): Boolean = tidy(steps).count { it.op != "open_app" && it.op != "scroll" } >= 2

    /** A short name for a skill from the request that produced it: the first few words, safe as a file name. */
    fun suggestName(request: String, app: String, fallback: String = "skill"): String {
        val words = request.trim().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.take(4)
        val base = words.joinToString("-").ifBlank { app.substringAfterLast('.').ifBlank { fallback } }
        return base.take(40).trim('-').ifBlank { fallback }
    }

    /**
     * Builds the skill. [params] maps a literal the person gave (a number, an amount, a name) to the parameter
     * that replaces it, so the skill can be run again with other values.
     */
    fun build(steps: List<Step>, name: String, description: String, app: String, params: Map<String, String>): Skill {
        var sk = Skill(name, description, emptyList(), app, tidy(steps))
        for ((literal, param) in params) if (literal.isNotBlank() && param.isNotBlank()) sk = sk.parameterize(literal, param.trim())
        return sk
    }

    /** The steps of the agent's current task, kept in order. Safe to call from any thread. */
    class Journal {
        private val steps = ArrayList<Step>()
        @Volatile var request: String = ""
            private set
        @Volatile var app: String = ""
            private set
        @Volatile var lastAtMs: Long = 0
            private set

        @Synchronized fun begin(request: String, nowMs: Long) { steps.clear(); this.request = request; app = ""; lastAtMs = nowMs }

        @Synchronized fun add(step: Step, nowMs: Long) {
            if (nowMs - lastAtMs > IDLE_MS && lastAtMs != 0L) { steps.clear(); app = "" }   // a long gap is a new task
            if (step.op == "open_app" && app.isEmpty()) app = step.value
            steps += step; lastAtMs = nowMs
            while (steps.size > MAX_STEPS * 2) steps.removeAt(0)
        }

        @Synchronized fun snapshot(): List<Step> = steps.toList()
        @Synchronized fun clear() { steps.clear(); request = ""; app = "" }
        @Synchronized fun worth(): Boolean = SkillLearner.worth(steps)

        companion object { const val IDLE_MS = 10 * 60_000L }
    }
}
