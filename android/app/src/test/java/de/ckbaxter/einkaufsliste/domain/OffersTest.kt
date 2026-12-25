package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class OffersTest {
    private val friday = LocalDate.of(2026, 12, 25)
    private val sunday = LocalDate.of(2026, 12, 27)
    private val monday = LocalDate.of(2026, 12, 28)

    @Test
    fun zustandWechseltAmMontag() {
        val week = "2026-12-21"
        assertEquals(OfferState.NEXT, offerState(week, LocalDate.of(2026, 12, 20)))
        assertEquals(OfferState.NOW, offerState(week, LocalDate.of(2026, 12, 21)))
        assertEquals(OfferState.NOW, offerState(week, sunday))
        assertEquals(OfferState.PAST, offerState(week, monday))
        assertEquals(OfferState.OPEN, offerState(OFFER_OPEN, monday))
        assertNull(offerState(null, monday))
        assertNull(offerState("", monday))
        assertNull("aus einer neueren Version", offerState("etwas Neues", monday))
    }

    @Test
    fun auswahl() {
        assertEquals(listOf("2026-12-21", "2026-12-28", "open"), offerChoices(friday).map { it.first })
        assertEquals(listOf("2026-12-28", "2027-01-04", "open"), offerChoices(monday).map { it.first })
    }

    @Test
    fun hinweis() {
        assertNull(offerHint(null, friday))
        assertEquals("Von Montag, 28.12. bis Sonntag, 3.1.", offerHint("2026-12-28", friday))
        assertEquals("Das Angebot galt bis Sonntag, 27.12.", offerHint("2026-12-21", monday))
    }
}
