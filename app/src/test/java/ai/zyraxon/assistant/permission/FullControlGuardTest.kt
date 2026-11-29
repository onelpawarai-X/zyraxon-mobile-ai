// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.permission

import ai.zyraxon.assistant.auto.AutoTools
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * The phone's automation level ("full control") belongs to the person alone. The assistant can set up the
 * radar, the brief and what it learns — and none of that can reach this setting.
 */
class FullControlGuardTest {
    private val root = listOf("src/main/java/ai/zyraxon/assistant", "app/src/main/java/ai/zyraxon/assistant").map { File(it) }.first { it.isDirectory }

    private fun sources(vararg paths: String): List<File> = paths.flatMap { p ->
        val f = File(root, p); if (f.isDirectory) f.walkTopDown().filter { it.extension == "kt" }.toList() else listOf(f)
    }

    @Test fun theNewFeaturesNeverTouchTheLevel() {
        val files = sources("radar", "brief", "shield", "continuity", "evidence", "attention", "health", "deals", "life", "skills/SkillLearner.kt", "hub/HubRadarTab.kt", "hub/HubBriefTab.kt", "hub/HubLifeTab.kt")
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val s = f.readText()
            for (word in listOf("AutomationPolicy", "setLevel", "zyraxon_automation", "KEY_LEVEL")) assertFalse("${f.name} mentions $word", s.contains(word))
        }
    }

    @Test fun onlyTheScreenSetsTheLevel() {
        val callers = root.walkTopDown().filter { it.extension == "kt" }.filter { it.readText().contains("AutomationPolicy.setLevel") }.map { it.name }.toList()
        assertTrue("setLevel called from: $callers", callers.all { it == "Sheets.kt" })
    }

    @Test fun noToolOffersToChangeTheLevel() {
        for (n in AutoTools.NAMES) assertFalse(n, n.contains("level") || n.contains("automation_") || n.contains("control"))
    }

    @Test fun theBriefsOwnToolsAreClassified() {
        assertTrue(AutomationPolicy.isSafe("brief_say")); assertTrue(AutomationPolicy.isSafe("radar_list"))
        assertTrue(AutomationPolicy.isSafe("radar_add")); assertTrue(AutomationPolicy.isSafe("radar_update"))
        assertTrue(AutomationPolicy.isPersonal("brief_schedule")); assertTrue(AutomationPolicy.isPersonal("skill_learn"))
        assertTrue(AutomationPolicy.isPersonal("radar_settings"))
        for (n in listOf("shield_check", "shield_log", "evidence_add", "evidence_list", "evidence_day", "evidence_verify", "life_status", "life_checkin", "attention_status",
            "health_add", "health_med", "health_list", "health_summary", "deal_start", "deal_log", "deal_list")) assertTrue(n, AutomationPolicy.isSafe(n))
        for (n in listOf("shield_settings", "life_set", "life_note", "attention_set", "evidence_export")) assertTrue(n, AutomationPolicy.isPersonal(n))
        for (n in listOf("brief_say", "brief_schedule", "radar_list", "radar_add", "radar_update", "radar_settings", "skill_learn", "shield_settings", "life_set", "life_note", "attention_set", "evidence_export")) assertFalse(n, AutomationPolicy.isSystem(n))
    }
}
