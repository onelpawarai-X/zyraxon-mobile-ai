// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.shield

import org.junit.Assert.*
import org.junit.Test

class ShieldTest {
    private fun risk(t: String, sender: String = "", known: Boolean = false) = Shield.analyze(t, sender, known)

    @Test fun aGenuineCodeMessageIsSafe() {
        val v = risk("Your verification code is 482913. Do not share it with anyone.", "BANK")
        assertEquals(Risk.SAFE, v.risk)
    }

    @Test fun askingForTheCodeIsDanger() {
        val v = risk("Hello, this is your bank. Your account will be blocked. Send me the OTP you just received immediately.")
        assertEquals(Risk.DANGER, v.risk)
        assertTrue(v.reasons.contains("asks-for-code")); assertTrue(v.reasons.contains("urgency"))
    }

    @Test fun aPrizeWithAShortLinkIsNotSafe() {
        val v = risk("Congratulations! You have won a prize. Claim your reward at http://bit.ly/3xYz now")
        assertNotEquals(Risk.SAFE, v.risk)
        assertTrue(v.reasons.contains("prize")); assertTrue(v.reasons.contains("short-link"))
    }

    @Test fun aLookalikeAddressIsCaught() {
        assertTrue(Shield.linkReasons("https://paypal.com.secure-login.xyz/verify").any { it == "pretends-to-be-paypal" })
        assertTrue(Shield.linkReasons("https://www.paypal.com/signin").none { it.startsWith("pretends") })
        assertTrue(Shield.linkReasons("http://192.168.4.7/login").contains("ip-link"))
        assertTrue(Shield.linkReasons("http://example.com/app.apk").contains("apk-download"))
    }

    @Test fun theRegistrablePartOfAHost() {
        assertEquals("evil.xyz", Shield.registrable("login.paypal.com.evil.xyz"))
        assertEquals("example.co.uk", Shield.registrable("shop.example.co.uk"))
        assertEquals("example.com", Shield.registrable("example.com"))
    }

    @Test fun aRelativeInTroubleFromANewNumberIsFlagged() {
        val v = risk("Hi mum, I lost my phone, this is my new number. I'm in trouble, please transfer money to this account today")
        assertTrue(v.reasons.contains("family-emergency")); assertNotEquals(Risk.SAFE, v.risk)
    }

    @Test fun anOrdinaryMessageIsLeftAlone() {
        assertEquals(Risk.SAFE, risk("See you at dinner at 8, bring the photos from the trip.").risk)
        assertEquals(Risk.SAFE, risk("Your pin has been spinning in the queue", "").risk)
    }

    @Test fun otherLanguagesAreRead() {
        assertNotEquals(Risk.SAFE, risk("জরুরি! আপনার অ্যাকাউন্ট ব্লক হয়ে যাবে। এখনই পিন পাঠান").risk)
        assertNotEquals(Risk.SAFE, risk("Urgente: su cuenta será bloqueada. Envía tu contraseña ahora mismo").risk)
        assertNotEquals(Risk.SAFE, risk("Срочно! Ваш счет будет заблокирован. Сообщите код из СМС").risk)
    }

    @Test fun peopleYouKnowAreJudgedMoreGently() {
        val text = "urgent, please call me back immediately"
        assertTrue(risk(text, "", true).score <= risk(text, "", false).score)
    }

    @Test fun linksAreFound() {
        assertEquals(listOf("https://a.example.com/x"), Shield.links("see https://a.example.com/x."))
        assertEquals("a.example.com", Shield.host("https://user:pw@a.example.com:8443/x?y=1"))
    }
}
