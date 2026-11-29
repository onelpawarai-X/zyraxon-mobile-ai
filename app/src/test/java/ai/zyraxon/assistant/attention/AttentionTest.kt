// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.attention

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AttentionTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(h: Int, mi: Int = 0): Long = Calendar.getInstance(utc).also { it.clear(); it.set(2026, 10, 28, h, mi, 0) }.timeInMillis
    private val reels = Guard("com.example.reels", "Reels", dailyMinutes = 30, quietFrom = 23, quietTo = 6)
    private val plan = AttentionPlan(enabled = true, guards = listOf(reels))

    @Test fun belowTheLimitInTheDaytimeIsQuiet() {
        assertNull(Attention.check(plan, "com.example.reels", 10 * 60_000L, at(14), utc))
    }

    @Test fun reachingTheLimitNudges() {
        val n = Attention.check(plan, "com.example.reels", 31 * 60_000L, at(14), utc)!!
        assertEquals(Reason.LIMIT, n.reason); assertEquals(31, n.usedMinutes)
    }

    @Test fun quietHoursCrossMidnight() {
        assertTrue(Attention.quiet(reels, 23)); assertTrue(Attention.quiet(reels, 2)); assertTrue(Attention.quiet(reels, 5))
        assertFalse(Attention.quiet(reels, 6)); assertFalse(Attention.quiet(reels, 12))
        assertEquals(Reason.QUIET, Attention.check(plan, "com.example.reels", 0, at(1), utc)!!.reason)
    }

    @Test fun otherAppsAndAnOffGuardAreLeftAlone() {
        assertNull(Attention.check(plan, "com.example.mail", 999 * 60_000L, at(1), utc))
        assertNull(Attention.check(plan.copy(enabled = false), "com.example.reels", 999 * 60_000L, at(1), utc))
    }

    @Test fun usageAddsUpPerDayAndApp() {
        val u = Attention.Usage()
        u.add(20261128, "a", 60_000); u.add(20261128, "a", 120_000); u.add(20261128, "b", 30_000); u.add(20261127, "a", 5_000)
        assertEquals(180_000L, u.of(20261128, "a")); assertEquals(210_000L, u.total(20261128))
        assertEquals("a", u.top(20261128).first().first)
    }

    @Test fun oldDaysAreForgotten() {
        val u = Attention.Usage()
        for (d in 1..20) u.add(20261100 + d, "a", 1000)
        u.prune(14); assertEquals(0L, u.of(20261101, "a")); assertEquals(1000L, u.of(20261120, "a"))
    }

    @Test fun thePlanSurvivesSaving() {
        val u = Attention.Usage(); u.add(20261128, "a", 61_000)
        val (p, u2) = Attention.fromJson(Attention.toJson(plan.copy(goal = "sleep by 11", firm = true), u))
        assertEquals(plan.copy(goal = "sleep by 11", firm = true), p); assertEquals(61_000L, u2.of(20261128, "a"))
    }
}
