// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.brief

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class BriefTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        Calendar.getInstance(utc).also { it.clear(); it.set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    // 2026-11-28 is a Saturday.
    private val plan = BriefPlan(enabled = true, hour = 7, minute = 30)

    @Test fun runsTodayWhenItsTimeHasNotCome() {
        assertEquals(at(2026, 11, 28, 7, 30), Brief.nextRun(plan, at(2026, 11, 28, 6), utc))
    }

    @Test fun runsTomorrowOnceTodaysIsGiven() {
        val done = plan.copy(lastRunDay = 20261128)
        assertEquals(at(2026, 11, 29, 7, 30), Brief.nextRun(done, at(2026, 11, 28, 6), utc))
        assertEquals(at(2026, 11, 29, 7, 30), Brief.nextRun(plan, at(2026, 11, 28, 8), utc))
    }

    @Test fun offOrNoDaysMeansNever() {
        assertEquals(0L, Brief.nextRun(plan.copy(enabled = false), at(2026, 11, 28), utc))
        assertEquals(0L, Brief.nextRun(plan.copy(days = 0), at(2026, 11, 28), utc))
    }

    @Test fun weekdaysSkipTheWeekend() {
        val wd = plan.copy(days = Brief.parseDays("weekdays")!!)
        assertEquals(at(2026, 11, 30, 7, 30), Brief.nextRun(wd, at(2026, 11, 28, 6), utc))   // Saturday → Monday
    }

    @Test fun aMissedBriefIsStillGivenForAWhile() {
        assertTrue(Brief.missedToday(plan, at(2026, 11, 28, 9), utc))
        assertFalse(Brief.missedToday(plan, at(2026, 11, 28, 6), utc))
        assertFalse(Brief.missedToday(plan, at(2026, 11, 28, 14), utc))                       // more than four hours late
        assertFalse(Brief.missedToday(plan.copy(lastRunDay = 20261128), at(2026, 11, 28, 9), utc))
        assertFalse(Brief.missedToday(plan.copy(enabled = false), at(2026, 11, 28, 9), utc))
    }

    @Test fun clockAndDaysAreUnderstood() {
        assertEquals(8 to 15, Brief.parseClock("08:15")); assertEquals(8 to 15, Brief.parseClock("8.15"))
        assertEquals(6 to 0, Brief.parseClock("6")); assertNull(Brief.parseClock("25:00")); assertNull(Brief.parseClock("soon"))
        assertEquals(BriefPlan.ALL_DAYS, Brief.parseDays("daily")); assertEquals(0b0010101, Brief.parseDays("mon,wed,fri"))
        assertNull(Brief.parseDays("funday")); assertEquals("mon,wed,fri", Brief.daysText(0b0010101))
    }

    @Test fun thePlanSurvivesSaving() {
        val p = BriefPlan(enabled = true, hour = 6, minute = 5, days = 0b0011111, speak = false, style = "short, bills first", lastRunDay = 20261127)
        assertEquals(p, Brief.fromJson(Brief.toJson(p)))
        assertEquals(BriefPlan(), Brief.fromJson("not json"))
    }

    @Test fun thePromptLeavesTheContentToTheAssistant() {
        val text = Brief.prompt(plan.copy(style = "short"), at(2026, 11, 28, 7, 30), utc)
        assertTrue(text.contains("brief_say")); assertTrue(text.contains("radar_list")); assertTrue(text.contains("short"))
        assertFalse(text.contains("Do not", ignoreCase = true)); assertFalse(text.contains("never", ignoreCase = true))
    }
}
