package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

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
        assertEquals("Von Donnerstag, 7.1. bis Samstag, 9.1.", offerHint(span, monday))
        assertEquals("Nur am Samstag, 9.1.", offerHint("2027-01-09/2027-01-09", monday))
        assertEquals("Das Angebot galt bis Samstag, 9.1.", offerHint(span, day(10)))
        assertEquals("antippen, falls im Angebot", offerStatus(null, friday))
        assertEquals("gilt Do 7.1. bis Sa 9.1.", offerStatus(span, monday))
        assertEquals("gilt bis So 27.12.", offerStatus("2026-12-21", friday))
        assertEquals("bis zum Abhaken", offerStatus(OFFER_OPEN, friday))
    }

    private val span = "2027-01-07/2027-01-09"
    private fun day(n: Int) = LocalDate.of(2027, 1, n)

    @Test
    fun zeitraumGiltVomErstenBisZumLetztenTag() {
        assertEquals(
            listOf(OfferState.NEXT, OfferState.NOW, OfferState.NOW, OfferState.PAST),
            listOf(6, 7, 9, 10).map { offerState(span, day(it)) },
        )
        assertNull(offerState("2027-01-07/", monday))
        assertNull(offerState("2027-01-07/2027-01-08/2027-01-09", monday))
        assertEquals(listOf(true, false, false, false), listOf(span, "2026-12-21", OFFER_OPEN, null).map(::isCustomOffer))
        assertEquals(span, OfferSpan(day(7), day(9)).value)
    }

    @Test
    fun schildNenntWochentagOderDatum() {
        fun badge(offer: String, today: LocalDate) = offerLabel(offer, today)?.badge
        assertEquals("% bis So", badge("2026-12-21", friday))
        assertEquals("% ab Mo", badge("2026-12-28", LocalDate.of(2026, 12, 21)))
        assertEquals("% ab 7.1.", badge(span, LocalDate.of(2026, 12, 30)))
        assertEquals("% ab Do", badge(span, LocalDate.of(2026, 12, 31)))
        assertEquals("% bis Sa", badge(span, day(8)))
        assertEquals("% vorbei", badge(span, day(10)))
        assertEquals("% bis 9.1.", badge("2027-01-01/2027-01-09", day(2)))
        assertEquals("% bis Sa", badge("2027-01-01/2027-01-09", day(3)))
        assertEquals("%", badge(OFFER_OPEN, friday))
        assertEquals("Angebot ab 7. Januar", offerLabel(span, monday)?.spoken)
    }

    @Test
    fun schildMitPreis() {
        fun label(offer: String, today: LocalDate) = offerLabel(offer, today, "1.49")?.let { it.badge to it.spoken }
        assertEquals("% 1,49 € bis So" to "im Angebot für 1,49 € bis Sonntag", label("2026-12-21", friday))
        assertEquals("% 1,49 € ab 7.1." to "Angebot für 1,49 € ab 7. Januar", label(span, monday))
        assertEquals("% 1,49 €" to "im Angebot für 1,49 €", label(OFFER_OPEN, friday))
        assertEquals("% vorbei" to "Angebot abgelaufen", label("2026-12-21", monday))
    }

    @Test
    fun preisfeld() {
        assertEquals(
            listOf("1.49", "1.50", "2.00", "0.49", "3.00", "7.00", null, null, null),
            listOf("1,49", "1.5", "2", ",49", "3,", "007", "", "0", "0,00").map(::parsePrice),
        )
        assertEquals(listOf(true, true, true, false, false, false), listOf("", "1,", "9999,99", "1,499", "12345", "1,4,9").map(::isPriceInput))
    }

    @Test
    fun datumAufDerSchaltflaeche() {
        assertEquals("7.–9.1.", offerDates(OfferSpan(day(7), day(9)), monday))
        assertEquals("bis 9.1.", offerDates(OfferSpan(day(7), day(9)), day(7)))
        assertEquals("am 9.1.", offerDates(OfferSpan(day(9), day(9)), monday))
        assertEquals("30.12.–2.1.", offerDates(OfferSpan(LocalDate.of(2026, 12, 30), day(2)), monday))
    }

    @Test
    fun monatInWochen() {
        val weeks = monthWeeks(YearMonth.of(2027, 1))
        assertEquals(listOf(null, null, null, null, day(1), day(2), day(3)), weeks.first())
        assertEquals(5, weeks.size)
        assertEquals("ein Februar kann genau vier Wochen haben", 4, monthWeeks(YearMonth.of(2027, 2)).size)
    }
}
