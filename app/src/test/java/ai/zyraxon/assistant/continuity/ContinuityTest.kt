// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.continuity

import org.junit.Assert.*
import org.junit.Test

class ContinuityTest {
    private val H = Continuity.HOUR
    private val t0 = 1_000_000_000_000L
    private val plan = LifePlan(enabled = true, silentHours = 72, graceHours = 12, contacts = listOf(Trusted("Sam", "+15550100")), lastActiveMs = t0)

    @Test fun nothingHappensWhileThePersonIsAround() {
        assertEquals(Stage.OK, Continuity.stage(plan, t0 + 10 * H))
        assertEquals(Stage.OK, Continuity.stage(plan, t0 + 71 * H))
    }

    @Test fun aLongSilenceAsksThePersonFirst() {
        assertEquals(Stage.CHECK_IN, Continuity.stage(plan, t0 + 72 * H))
    }

    @Test fun anUnansweredCheckInWaitsThenAlerts() {
        val asked = plan.copy(checkInSentMs = t0 + 73 * H)
        assertEquals(Stage.WAIT, Continuity.stage(asked, t0 + 80 * H))
        assertEquals(Stage.ALERT, Continuity.stage(asked, t0 + 86 * H))
        assertEquals(Stage.ALERTED, Continuity.stage(asked.copy(alertSentMs = t0 + 86 * H), t0 + 90 * H))
    }

    @Test fun beingSeenStartsEverythingOver() {
        val asked = plan.copy(checkInSentMs = t0 + 73 * H, alertSentMs = t0 + 90 * H)
        val back = Continuity.seen(asked, t0 + 95 * H)
        assertEquals(Stage.OK, Continuity.stage(back, t0 + 96 * H))
        assertEquals(0L, back.checkInSentMs); assertEquals(0L, back.alertSentMs)
    }

    @Test fun offNoContactsOrPausedMeansNoAlert() {
        val later = t0 + 500 * H
        assertEquals(Stage.OK, Continuity.stage(plan.copy(enabled = false), later))
        assertEquals(Stage.OK, Continuity.stage(plan.copy(contacts = emptyList()), later))
        assertEquals(Stage.PAUSED, Continuity.stage(plan.copy(pausedUntilMs = later + H), later))
    }

    @Test fun theAlertTextCarriesSharedNotesOnly() {
        val notes = listOf(LifeNote("1", "insurance", "Home insurance", where = "blue folder, left drawer", who = "Anna 555", share = true), LifeNote("2", "account", "Bank", where = "password manager", share = false))
        val text = Continuity.alertText(plan.copy(name = "Alex"), "Alex", notes, t0 + 90 * H)
        assertTrue(text.contains("Alex")); assertTrue(text.contains("blue folder")); assertFalse(text.contains("password manager"))
        assertTrue(text.length <= 900)
    }

    @Test fun theNextLookIsTheNextMoment() {
        assertEquals(t0 + 72 * H, Continuity.nextLook(plan, t0 + H))
        assertEquals(0L, Continuity.nextLook(plan.copy(enabled = false), t0))
        val asked = plan.copy(checkInSentMs = t0 + 73 * H)
        assertEquals(t0 + 85 * H, Continuity.nextLook(asked, t0 + 80 * H))
    }

    @Test fun phonesAreCleaned() {
        assertEquals("+15550100", Continuity.normalizePhone("+1 (555) 0100")); assertEquals("", Continuity.normalizePhone("12"))
    }

    @Test fun thePlanSurvivesSaving() {
        val notes = listOf(LifeNote("n1", "bill", "Rent", "bank app", "landlord", "due 1st", true, 5L))
        val (p, n) = Continuity.fromJson(Continuity.toJson(plan.copy(name = "Alex", message = "hi", checkInSentMs = 3L), notes))
        assertEquals(plan.copy(name = "Alex", message = "hi", checkInSentMs = 3L), p); assertEquals(notes, n)
    }
}
