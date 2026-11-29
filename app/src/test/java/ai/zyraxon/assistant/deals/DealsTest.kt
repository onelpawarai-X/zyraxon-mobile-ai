// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.deals

import org.junit.Assert.*
import org.junit.Test

class DealsTest {
    private val won = Deal("d1", "lower the internet bill", "NetCo", "USD", baseline = 60.0, per = "month", status = "won", outcome = 45.0)

    @Test fun aWonDealSavesTheDifference() {
        assertEquals(15.0, Deals.monthlySaving(won), 0.001); assertEquals(180.0, Deals.yearlySaving(won), 0.001)
    }

    @Test fun yearlyAndOneOffPricesAreHandled() {
        assertEquals(10.0, Deals.monthlySaving(won.copy(baseline = 240.0, outcome = 120.0, per = "year")), 0.001)
        assertEquals(50.0, Deals.yearlySaving(won.copy(baseline = 100.0, outcome = 50.0, per = "once")), 0.001)
    }

    @Test fun nothingIsSavedUntilItIsWonOrWhenThePriceWentUp() {
        assertEquals(0.0, Deals.yearlySaving(won.copy(status = "open")), 0.0)
        assertEquals(0.0, Deals.yearlySaving(won.copy(outcome = 80.0)), 0.0)
        assertEquals(0.0, Deals.yearlySaving(won.copy(baseline = Double.NaN)), 0.0)
    }

    @Test fun currenciesAreNeverAddedTogether() {
        val s = Deals.savedByCurrency(listOf(won, won.copy(id = "d2", currency = "EUR"), won.copy(id = "d3")))
        assertEquals(360.0, s["USD"]!!, 0.001); assertEquals(180.0, s["EUR"]!!, 0.001)
    }

    @Test fun theBestOfferIsTheLowestAmount() {
        val d = won.copy(offers = listOf(Offer(1, "10% off", 54.0), Offer(2, "free router", Double.NaN), Offer(3, "20% off", 48.0)))
        assertEquals("20% off", Deals.best(d)!!.text)
    }

    @Test fun dealsSurviveSaving() {
        val d = won.copy(offers = listOf(Offer(1, "x", 5.0), Offer(2, "y", Double.NaN)), notes = "n", followUpMs = 77L)
        assertEquals(listOf(d), Deals.fromJson(Deals.toJson(listOf(d))))
    }

    @Test fun statusesAreChecked() { assertEquals("open", Deals.statusOf("whatever")); assertEquals("won", Deals.statusOf(" WON ")) }
}
