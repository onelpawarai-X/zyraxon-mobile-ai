// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The material is one flat colour plus a very quiet grain. These tests guard the
 * two things that make it premium: it exists for every look, and it stays subtle
 * enough that no theme turns sandy or dusty.
 */
@RunWith(RobolectricTestRunner::class)
class GrainTest {

    @Test
    fun `every look has a grain`() {
        for (mode in ZyThemeMode.values()) {
            val grain = grainFor(mode)
            assertTrue("$mode has no grain", grain.darkAlpha > 0f && grain.lightAlpha > 0f)
        }
    }

    @Test
    fun `the grain never becomes dust`() {
        for (mode in ZyThemeMode.values()) {
            val grain = grainFor(mode)
            assertTrue("$mode dark grain is too strong", grain.darkAlpha <= 0.10f)
            assertTrue("$mode light grain is too strong", grain.lightAlpha <= 0.10f)
        }
    }

    @Test
    fun `the three looks are different materials`() {
        val alphas = ZyThemeMode.values().map { val g = grainFor(it); g.darkAlpha to g.lightAlpha }
        assertTrue("the looks share one grain", alphas.toSet().size == ZyThemeMode.values().size)
    }
}
