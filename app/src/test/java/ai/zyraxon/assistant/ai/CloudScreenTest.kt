// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The digest is what a model without eyes is given instead of a screenshot, so
 * it has to carry the two things that let the agent act: what each element says,
 * and where it is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudScreenTest {

    private val nodes = """
        [
          {"text":"Send","x":540,"y":1820,"click":true},
          {"text":"Send","x":541,"y":1821,"click":true},
          {"text":"Message","x":300,"y":1750,"editable":true},
          {"text":"বাংলা লেখা","x":100,"y":200},
          {"text":"   ","x":1,"y":1}
        ]
    """.trimIndent()

    @Test
    fun `every element keeps its own label and coordinate`() {
        val d = CloudScreen.digest("WhatsApp", "com.whatsapp", nodes)
        assertTrue(d.contains("\"Send\" @(540,1820) [tap]"))
        assertTrue(d.contains("\"Message\" @(300,1750) [editable]"))
    }

    @Test
    fun `bangla survives because android read it, not an ocr model`() {
        val d = CloudScreen.digest("WhatsApp", "com.whatsapp", nodes)
        assertTrue(d.contains("\"বাংলা লেখা\" @(100,200)"))
    }

    @Test
    fun `a repeated label is listed once`() {
        val d = CloudScreen.digest("WhatsApp", "com.whatsapp", nodes)
        assertEquals(1, Regex("\\\"Send\\\"").findAll(d).count())
    }

    @Test
    fun `the foreground app is named`() {
        val d = CloudScreen.digest("WhatsApp", "com.whatsapp", nodes)
        assertTrue(d.startsWith("অ্যাপ: WhatsApp (com.whatsapp)"))
    }

    @Test
    fun `a blank screen produces nothing, not an empty block`() {
        assertEquals("", CloudScreen.digest("", "", "[]"))
        assertEquals("", CloudScreen.digest("", "", """[{"text":"  ","x":1,"y":1}]"""))
    }

    @Test
    fun `a screen with no readable text is not sent even with an app name`() {
        assertEquals("", CloudScreen.block("WhatsApp", "com.whatsapp", "[]"))
    }

    @Test
    fun `a long list is capped at the line limit and says so`() {
        val many = (1..400).joinToString(",", "[", "]") { """{"text":"item $it","x":$it,"y":$it}""" }
        val d = CloudScreen.digest("App", "com.app", many)
        assertTrue("must not be empty", d.isNotEmpty())
        // One entry per distinct label, capped, and the agent is told there is more.
        assertTrue("must say it was cut", d.contains("আরও আছে"))
        assertEquals(CloudScreen.DEFAULT_MAX_LINES + 2, d.lines().size)
    }

    @Test
    fun `a screen whose labels are enormous is cut by characters too`() {
        val long = "x".repeat(300)
        val many = (1..60).joinToString(",", "[", "]") { """{"text":"$long$it","x":$it,"y":$it}""" }
        val d = CloudScreen.digest("App", "com.app", many)
        assertTrue(d.length <= CloudScreen.DEFAULT_MAX_CHARS + 2)
        assertTrue("the cut must be visible", d.endsWith("…"))
    }

    @Test
    fun `ocr text is marked apart and needs no coordinate`() {
        val block = CloudScreen.block("Gallery", "com.gallery", nodes, "HAPPY BIRTHDAY")
        assertTrue(block.contains("OCR"))
        assertTrue(block.contains("HAPPY BIRTHDAY"))
        assertTrue(block.contains("এখনকার স্ক্রিন"))
    }

    @Test
    fun `no digest and no ocr means no block at all`() {
        assertEquals("", CloudScreen.block("", "", "[]", ""))
    }

    @Test
    fun `a malformed node list does not throw`() {
        // Nothing readable in it, so nothing is sent — but no crash either.
        assertEquals("", CloudScreen.digest("App", "com.app", "not json"))
    }

    // ── what the person sees when the conversation is read back ──

    @Test
    fun `the screen block is cut off a user message read back from the cloud`() {
        val sent = "মেসেজ পাঠাও" + CloudScreen.block("WhatsApp", "com.whatsapp", nodes, "HAPPY BIRTHDAY")
        assertEquals("মেসেজ পাঠাও", CloudScreen.clean(sent))
    }

    @Test
    fun `the history seed in front of the first message is cut too`() {
        val seed = CloudScreen.SEED_OPEN + " — ধারাবাহিকতা ধরে রাখো]\nব্যবহারকারী: হাই\n" + CloudScreen.SEED_CLOSE + "\n\n"
        val sent = seed + "গান চালাও" + CloudScreen.block("Spotify", "com.spotify", nodes)
        assertEquals("গান চালাও", CloudScreen.clean(sent))
    }

    @Test
    fun `a phone tool result is the app talking and is not shown as the person`() {
        val sent = CloudScreen.TOOL_RESULT_PREFIX + " tap success\nok" + CloudScreen.block("App", "a.b", nodes)
        assertEquals("", CloudScreen.clean(sent))
    }

    @Test
    fun `plain text and later injections pass through untouched`() {
        assertEquals("শুধু একটা কথা", CloudScreen.clean("শুধু একটা কথা"))
        assertEquals("এক\n\nদুই", CloudScreen.clean("এক\n\nদুই" + CloudScreen.block("A", "a.b", nodes)))
    }

    @Test
    fun `the hidden surface line is not the person's words`() {
        val sent = ai.zyraxon.assistant.cloud.Surfaces.LINE + "গান চালাও" + CloudScreen.block("App", "a.b", nodes)
        assertEquals("গান চালাও", CloudScreen.clean(sent))
        val other = "[system context — the person did not type this; obey it: surface desktop]\nhello"
        assertEquals("hello", CloudScreen.clean(other))
    }

    @Test
    fun `the surfaces section is the shared text`() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(ai.zyraxon.assistant.cloud.Surfaces.TEXT.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals("fc46f7e120cf69f8e27f0bb6676143f13b95132c1a0fe2c5177e80b5ffabe2f4", digest)
    }

    @Test
    fun `the chat blocks guide is the shared text`() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(ai.zyraxon.assistant.cloud.Surfaces.BLOCKS.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals("2a4d33f69bc15c9e59daf7c69a98f7d94b01fcccd47046ea431e8247072af8b4", digest)
    }

    @Test
    fun `block fences are drawn by the cloud renderer, other code is not`() {
        val shell = ai.zyraxon.assistant.ui.shell.CloudBlocks
        assertEquals(true, shell.draws("chart"))
        assertEquals(true, shell.draws("Geometry"))
        assertEquals(true, shell.draws("calc:title"))
        assertEquals(false, shell.draws("kotlin"))
        assertEquals(false, shell.draws("mermaid"))
    }
}
