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
    fun uebersichtZeigtGeltendeAngeboteZuerst() {
        val category = Category("k", "Kategorie", "📦", "#000000")
        val lines = listOf(null, "2026-12-21", "2026-12-28", OFFER_OPEN, "2026-12-14").mapIndexed { i, offer ->
            Line(Item("$i", "rewe", "p$i", offer = offer), Product("p$i", "Artikel $i", "k"), category, emptyList())
        }
        val (offers, others) = lines.offersFirst(friday)
        assertEquals(listOf("1", "3"), offers.map { it.item.id })
        assertEquals(listOf("0", "2", "4"), others.map { it.item.id })
        assertEquals("am Montag gilt das nächste", listOf("2", "3"), lines.offersFirst(monday).first.map { it.item.id })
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
