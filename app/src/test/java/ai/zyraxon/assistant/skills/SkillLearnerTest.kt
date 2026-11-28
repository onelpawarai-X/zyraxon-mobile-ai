// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.skills

import org.junit.Assert.*
import org.junit.Test

class SkillLearnerTest {
    private val nodes = listOf(UiNode("Send money", click = true, x = 100, y = 200), UiNode("Amount", editable = true, x = 100, y = 400))

    @Test fun aTapBecomesAStepThatFindsTheElementByItsWords() {
        val s = SkillLearner.stepFor(UiCall("tap_text", text = "send money"), nodes)!!
        assertEquals("tap", s.op); assertEquals("Send money", s.sel!!.text)
    }

    @Test fun typingFindsTheField() {
        val s = SkillLearner.stepFor(UiCall("type_text", text = "500"), nodes)!!
        assertEquals("type", s.op); assertEquals("500", s.value); assertTrue(s.sel!!.editable)
    }

    @Test fun tapsWithoutAnElementNearbyAreLeftOut() {
        assertNull(SkillLearner.stepFor(UiCall("tap", x = 900.0, y = 900.0), nodes))
        assertNotNull(SkillLearner.stepFor(UiCall("tap", x = 100.0, y = 205.0), nodes))
    }

    @Test fun repeatsAreTidied() {
        val tap = Step("tap", Selector(text = "Pay"))
        val out = SkillLearner.tidy(listOf(Step("open_app", value = "bank"), tap, tap, Step("scroll", value = "fwd"), Step("scroll", value = "fwd"),
            Step("type", Selector(text = "Amount"), "1"), Step("type", Selector(text = "Amount"), "2")))
        assertEquals(listOf("open_app", "tap", "scroll", "type"), out.map { it.op })
        assertEquals("2", out.last().value)
    }

    @Test fun onlyRealWorkIsWorthKeeping() {
        assertFalse(SkillLearner.worth(listOf(Step("open_app", value = "bank"))))
        assertTrue(SkillLearner.worth(listOf(Step("open_app", value = "bank"), Step("tap", Selector(text = "Pay")), Step("type", Selector(text = "Amount"), "5"))))
    }

    @Test fun valuesBecomeParameters() {
        val sk = SkillLearner.build(listOf(Step("open_app", value = "bank"), Step("tap", Selector(text = "Pay")), Step("type", Selector(text = "Amount"), "500")),
            "pay", "Pay a bill", "bank", mapOf("500" to "amount"))
        assertEquals(listOf("amount"), sk.params); assertEquals("{{amount}}", sk.steps.last().value)
    }

    @Test fun theJournalStartsOverAfterALongPause() {
        val j = SkillLearner.Journal()
        j.add(Step("tap", Selector(text = "A")), 1_000)
        j.add(Step("tap", Selector(text = "B")), 1_000 + SkillLearner.Journal.IDLE_MS + 1)
        assertEquals(1, j.snapshot().size)
    }
}
