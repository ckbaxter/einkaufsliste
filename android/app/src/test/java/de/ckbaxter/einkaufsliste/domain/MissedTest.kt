package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class MissedTest {
    private val today = LocalDate.of(2027, 1, 1)
    private val butter = Item("1", "rewe", "p-butter", missed = "2027-01-01", version = 3)

    @Test
    fun stehtBisZumEndeDesTagesUnten() {
        val data = snapshot(butter, Item("2", "rewe", "p-apfel"))
        fun open(day: LocalDate) = data.sections("rewe", emptyList(), day).flatMap { it.rows }.map { it.item.id }
        assertEquals(listOf("2"), open(today))
        assertEquals(listOf("1"), data.missedRows("rewe", today).map { it.item.id })
        assertEquals(1, data.openCount("rewe", today))
        assertEquals("beim Löschen des Ladens zählt alles", 2, data.openCount("rewe"))

        assertEquals("am nächsten Tag wieder an seinem Platz", listOf("2", "1"), open(today.plusDays(1)))
        assertEquals(emptyList<Line>(), data.missedRows("rewe", today.plusDays(1)))
    }

    @Test
    fun zusatzAmArtikel() {
        assertEquals("heute nicht bekommen", missedLabel("2027-01-01", today))
        assertEquals("gestern nicht bekommen", missedLabel("2026-12-31", today))
        assertEquals("am 28.12. nicht bekommen", missedLabel("2026-12-28", today))
        assertNull(missedLabel(null, today))
        assertNull(missedLabel("bald", today))
    }

    @Test
    fun endetMitAbhakenUndNeuEintragen() {
        fun after(op: Op) = snapshot(butter).applyOps(listOf(op)).items.values.single()
        assertNull(after(Op.SetDone("1", 3, true, "2027-01-01T10:00:00Z")).missed)
        assertNull(after(Op.Add("neu", "rewe", "Butter")).missed)
        assertNull(after(Op.Edit("1", 3, butter, missed = "")).missed)
        assertEquals("andere Änderungen lassen es stehen", "2027-01-01", after(Op.Edit("1", 3, butter, quantity = "2×")).missed)
        assertEquals("Eintippen holt ihn zurück", listOf("rewe"), snapshot(butter).place("Butter", null, listOf("rewe")).add.map { it.id })
    }

    @Test
    fun gleichzeitigGeaendert() {
        val open = butter.copy(missed = null)
        val edit = Op.Edit("1", 3, open, missed = "2027-01-01")
        assertEquals(Conflict.RETRY, resolveEdit(edit, open.copy(quantity = "2×")))
        assertEquals(Conflict.ALREADY_DONE, resolveEdit(edit, butter))
        assertEquals(Conflict.GIVE_UP, resolveEdit(edit, open.copy(missed = "2026-12-31")))
    }
}
