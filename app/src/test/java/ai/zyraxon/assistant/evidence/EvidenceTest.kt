// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.evidence

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class EvidenceTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun book(): Evidence.Book {
        val b = Evidence.Book()
        b.add("promise", "Landlord", "I will return the deposit by Friday", 1_700_000_000_000L, "sms", "landlord", 1_700_000_100_000L)
        b.add("payment", "Bank", "Paid 500 USD rent", 1_700_000_200_000L, "sms", "landlord", 1_700_000_300_000L)
        b.add("call", "Shop", "They agreed to a refund on the phone", 1_700_000_400_000L, "agent", "refund", 1_700_000_500_000L)
        return b
    }

    @Test fun theChainIsIntact() { assertTrue(book().verify()); assertEquals(3, book().size) }

    @Test fun changingAnEntryBreaksTheChain() {
        val b = book()
        val json = b.toJson().replace("500 USD", "50 USD")
        assertFalse(Evidence.Book.fromJson(json).verify())
    }

    @Test fun theSameEventIsKeptOnce() {
        val b = book()
        assertNull(b.add("payment", "Bank", "Paid 500 USD rent", 1_700_000_200_000L + 10_000L, "notification", "", 1_700_000_900_000L))
        assertEquals(3, b.size)
    }

    @Test fun savingAndLoadingKeepsTheChain() {
        val b = Evidence.Book.fromJson(book().toJson())
        assertTrue(b.verify()); assertEquals(book().head, b.head)
    }

    @Test fun casesAreFiltered() {
        val b = book()
        assertEquals(2, b.find(tag = "landlord").size); assertEquals(1, b.find(query = "refund").size); assertEquals(1, b.find(kind = "call").size)
        assertEquals(listOf("landlord", "refund"), b.tags())
    }

    @Test fun theReportListsEntriesOldestFirstAndTheChainHead() {
        val b = book(); val r = b.report("landlord", "Deposit", 1_700_001_000_000L, utc)
        assertTrue(r.contains("Chain head: " + b.head)); assertTrue(r.contains("(verified)"))
        assertTrue(r.indexOf("return the deposit") < r.indexOf("Paid 500 USD"))
        assertFalse(r.contains("refund on the phone"))
    }

    @Test fun aDayIsAnswered() {
        val b = book()
        assertEquals(3, b.day(1_700_000_200_000L, utc).size)
        assertEquals(0, b.day(1_700_000_200_000L + 3 * 86_400_000L, utc).size)
    }

    @Test fun emptyTextIsNotKept() { assertNull(Evidence.Book().add("note", "", "   ", 1L, "", "", 2L)) }

    @Test fun theOldestAreTrimmedAndTheChainStillHolds() {
        val b = Evidence.Book()
        for (i in 0 until Evidence.MAX + 20) b.add("note", "x", "entry number $i", i.toLong() * 60_000L, "t", "", 5_000_000_000_000L + i)
        assertTrue(b.size <= Evidence.MAX); assertTrue(b.verify())
    }
}
