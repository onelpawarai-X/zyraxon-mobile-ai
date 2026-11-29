// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.health

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HealthTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(d: Int, h: Int, mi: Int = 0): Long = Calendar.getInstance(utc).also { it.clear(); it.set(2026, 10, d, h, mi, 0) }.timeInMillis
    private val med = Medicine("m1", "Metformin", "500 mg", listOf("08:00", "20:00"))

    @Test fun theNextDoseIsTheNextClockTime() {
        assertEquals(at(28, 20), Health.nextDose(listOf(med), at(28, 9), utc)!!.first)
        assertEquals(at(29, 8), Health.nextDose(listOf(med), at(28, 21), utc)!!.first)
        assertNull(Health.nextDose(emptyList(), at(28, 9), utc))
    }

    @Test fun anEndedCourseGivesNoMoreDoses() {
        assertNull(Health.nextDose(listOf(med.copy(endMs = at(28, 12))), at(28, 13), utc))
    }

    @Test fun aMissedDoseIsFoundUntilItIsRecorded() {
        val now = at(28, 10)
        assertEquals(1, Health.missedDoses(listOf(med), emptyList(), now, zone = utc).size)
        val taken = Entry("e", at(28, 8, 10), "dose", "metformin")
        assertEquals(0, Health.missedDoses(listOf(med), listOf(taken), now, zone = utc).size)
    }

    @Test fun theSummaryComparesWithTheTimeBefore() {
        val now = at(28, 12)
        val e = ArrayList<Entry>()
        for (d in 1..5) e += Entry("a$d", at(d + 15, 9), "symptom", "Headache", severity = 4)
        for (d in 1..2) e += Entry("b$d", at(d + 4, 9), "symptom", "Headache", severity = 7)
        e += Entry("s1", at(27, 7), "sleep", "sleep", 6.0, "h")
        e += Entry("s2", at(28, 7), "sleep", "sleep", 8.0, "h")
        val lines = Health.summary(e, listOf(med), now, 14, utc)
        assertTrue(lines.any { it.contains("headache") && it.contains("5 times") && it.contains("2 in the 14 before") })
        assertTrue(lines.any { it.contains("sleep: average 7.0") })
        assertTrue(lines.any { it.contains("Metformin") })
    }

    @Test fun anEmptyTimelineSaysSo() { assertEquals(1, Health.summary(emptyList(), emptyList(), at(28, 12), 14, utc).size) }

    @Test fun clockTimesAreChecked() { assertEquals(480, Health.minutesOf("08:00")); assertEquals(-1, Health.minutesOf("8am")); assertEquals(-1, Health.minutesOf("25:00")) }

    @Test fun theTimelineSurvivesSaving() {
        val e = listOf(Entry("e1", 5L, "measure", "blood pressure", 128.0, "mmHg", -1, "after walk"), Entry("e2", 6L, "symptom", "cough", severity = 3))
        val (e2, m2) = Health.fromJson(Health.toJson(e, listOf(med)))
        assertEquals(e[0].title, e2[0].title); assertEquals(128.0, e2[0].value, 0.0); assertTrue(e2[1].value.isNaN()); assertEquals(listOf(med), m2)
    }
}
