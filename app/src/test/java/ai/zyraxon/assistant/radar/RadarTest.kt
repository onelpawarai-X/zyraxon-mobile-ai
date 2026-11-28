// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.radar

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RadarTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        Calendar.getInstance(utc).also { it.clear(); it.set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    @Test fun parseDueReadsADayAndATime() {
        val day = Radar.parseDue("2026-12-05", utc)!!
        assertTrue(day.allDay); assertEquals(at(2026, 12, 5), day.ms)
        val time = Radar.parseDue("2026-12-05 17:30", utc)!!
        assertFalse(time.allDay); assertEquals(at(2026, 12, 5, 17, 30), time.ms)
        assertEquals(at(2026, 12, 5, 17, 30), Radar.parseDue("2026-12-05T17:30", utc)!!.ms)
        assertNull(Radar.parseDue("someday", utc))
        assertNull(Radar.parseDue("2026-13-45", utc))
    }

    @Test fun oneTimeCodesAreNeverKept() {
        val r = Radar.read("sms:bank", "Your verification code is 482913. Do not share it with anyone.", at(2026, 11, 28), utc)
        assertTrue(r is Radar.Reading.Secret)
        val b = Radar.Book()
        assertFalse(b.ingest("sms:bank", "OTP 482913 is your one time password", at(2026, 11, 28), utc).added)
        assertTrue(b.items.isEmpty()); assertTrue(b.inbox.isEmpty())
    }

    @Test fun agentAddedItemsAreListedByDay() {
        val now = at(2026, 11, 28, 8)
        val b = Radar.Book()
        b.addByAgent(ItemKind.BILL, "Electricity bill", "", at(2026, 11, 28, 17), false, "45.20", "USD", "sms", now, "")
        b.addByAgent(ItemKind.MEETING, "Team call", "", at(2026, 12, 2, 10), false, "", "", "", now, "")
        b.addByAgent(ItemKind.PROMISE, "Send the report", "", 0, false, "", "", "", now, "")
        assertEquals(listOf("Electricity bill"), b.today(now, utc).map { it.title })
        assertEquals(listOf("Team call"), b.upcoming(now, 7, utc).map { it.title })
        assertEquals(listOf("Send the report"), b.undated(now).map { it.title })
    }

    @Test fun doneItemsLeaveTheLists() {
        val now = at(2026, 11, 28, 8)
        val b = Radar.Book()
        val it = b.addByAgent(ItemKind.BILL, "Rent", "", at(2026, 11, 28, 17), false, "", "", "", now, "")
        b.setState(it.id, ItemState.DONE)
        assertTrue(b.today(now, utc).isEmpty())
    }

    @Test fun theBookSurvivesSaving() {
        val now = at(2026, 11, 28, 8)
        val b = Radar.Book()
        b.addByAgent(ItemKind.DELIVERY, "Parcel arrives", "", at(2026, 11, 30), true, "", "", "post", now, "")
        b.settings = b.settings.copy(leadMinutes = 45, speakReminders = true)
        val again = Radar.Book.fromJson(b.toJson())
        assertEquals(1, again.items.size); assertEquals("Parcel arrives", again.items[0].title)
        assertEquals(45, again.settings.leadMinutes); assertTrue(again.settings.speakReminders)
    }

    @Test fun aReminderComesOnceAndNotBeforeItsTime() {
        val now = at(2026, 11, 28, 8)
        val b = Radar.Book()
        val it = b.addByAgent(ItemKind.MEETING, "Call", "", at(2026, 11, 28, 15), false, "", "", "", now, "")
        assertTrue(b.dueReminders(now, utc).isEmpty())
        val later = at(2026, 11, 28, 14, 45)
        assertEquals(listOf(it.id), b.dueReminders(later, utc).map { it.id })
        b.markNotified(it.id, later)
        assertTrue(b.dueReminders(later + 60_000, utc).isEmpty())
    }
}
