// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechLanguagesTest {

    @Test fun `the microphone lists exactly the 34 official languages`() {
        assertEquals(34, SpeechLanguages.stt.size)
        assertEquals(34, SpeechLanguages.stt.map { it.code }.toSet().size)
        assertEquals("bn-BD", SpeechLanguages.stt.first().locale)
        assertEquals("ko-KR", SpeechLanguages.stt.last().locale)
        // Languages that are only in the speaking list are not offered to the mic.
        assertNull(SpeechLanguages.sttLocaleFor("af-ZA"))
    }

    @Test fun `every recognition entry has a native label and a region`() {
        SpeechLanguages.stt.forEach {
            assertTrue(it.native.isNotBlank())
            assertTrue(it.locale.contains('-'))
            assertTrue(it.locale.startsWith(it.code))
        }
    }

    @Test fun `speaking covers the 75 official languages with both genders for Bangla`() {
        assertEquals(75, SpeechLanguages.tts.size)
        val bn = SpeechLanguages.ttsFor("bn-BD")
        assertNotNull(bn)
        assertTrue(bn!!.voices.any { it.female } && bn.voices.any { !it.female })
        assertEquals(listOf("bn-BD", "bn-IN"), bn.locales)
        assertEquals("Nabanita", bn.voices.first().label)
    }

    @Test fun `every voice belongs to its language and states a gender`() {
        SpeechLanguages.tts.forEach { lang ->
            assertTrue(lang.voices.isNotEmpty())
            lang.voices.forEach { v ->
                assertTrue("${v.id} is not ${lang.code}", v.id.startsWith("${lang.code}-"))
                assertTrue(v.id.endsWith("Neural"))
            }
        }
        assertEquals(315, SpeechLanguages.allVoices.size)
    }

    @Test fun `a locale resolves to its default recognition locale`() {
        assertEquals("en-US", SpeechLanguages.sttLocaleFor("en-GB"))
        assertEquals("bn-BD", SpeechLanguages.sttLocaleFor("bn"))
        assertEquals("zh-CN", SpeechLanguages.sttLocaleFor("zh-TW"))
    }
}
