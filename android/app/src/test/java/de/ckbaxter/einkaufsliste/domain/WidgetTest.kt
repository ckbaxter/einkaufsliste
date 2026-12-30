package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset

class WidgetTest {
    private fun at(text: String) = Instant.parse(text).toEpochMilli()

    @Test
    fun zeilenInGangfolgeMitFarbeDerHauptkategorie() {
        val data = snapshot(
            Item("1", "rewe", "p-apfel"), Item("2", "rewe", "p-bier"), Item("3", "rewe", "p-butter", done = true), Item("4", "aldi", "p-butter"),
        )
        val rows = data.widgetRows("rewe", listOf("drinks"), LocalDate.of(2026, 12, 30))
        assertEquals(listOf("2", "1"), rows.map { it.second.item.id })
        assertEquals(listOf("drinks", "obst"), rows.map { it.first.id })
    }

    @Test
    fun leisteNachDemAbhaken() {
        val checked = Checked("Butter", "rewe", listOf("rewe"))
        val data = snapshot(Item("1", "rewe", "p-butter", done = true), Item("2", "aldi", "p-butter"))
        val state = data.checkedState(checked)!!
        assertEquals(listOf("1"), state.done.map { it.id })
        assertEquals(listOf("2"), state.others.map { it.id })
        // Danach auch bei Aldi abgehakt: „Rückgängig“ öffnet beide
        val both = snapshot(Item("1", "rewe", "p-butter", done = true), Item("2", "aldi", "p-butter", done = true))
        assertEquals(listOf("1", "2"), both.checkedState(checked.copy(storeIds = listOf("rewe", "aldi")))!!.done.map { it.id })
        // Was woanders schon vorher abgehakt war, bleibt es
        assertEquals(listOf("1"), both.checkedState(checked)!!.done.map { it.id })
    }

    @Test
    fun keineLeisteWennDerArtikelWiederOffenOderWegIst() {
        val checked = Checked("Butter", "rewe", listOf("rewe", "aldi"))
        assertNull(snapshot(Item("1", "rewe", "p-butter"), Item("2", "aldi", "p-butter", done = true)).checkedState(checked))
        assertNull(snapshot().checkedState(checked))
        assertNull(snapshot().checkedState(checked.copy(name = "Unbekannt")))
        assertNull(snapshot(Item("1", "rewe", "p-butter", done = true)).checkedState(null))
    }

    @Test
    fun statuszeile() {
        val now = at("2026-12-26T16:20:00Z")
        val synced = at("2026-12-26T14:05:00Z")
        assertEquals("7 offen · Stand 14:05", widgetStatus(7, synced, 0, false, now, ZoneOffset.UTC))
        assertEquals("offline · Stand 14:05 · 2 warten", widgetStatus(7, synced, 2, true, now, ZoneOffset.UTC))
        assertEquals("0 offen", widgetStatus(0, null, 0, false, now, ZoneOffset.UTC))
    }

    @Test
    fun farbeUeberDemGrund() {
        assertEquals(0xFFD1D1D1.toInt(), blend("#000000", 0xFFFFFFFF.toInt(), 0.18f))
        assertEquals(0xFFFF8000.toInt(), blend("#FF8000", 0xFF123456.toInt(), 1f))
        assertEquals("Unlesbare Farben werden grau", 0xFF808080.toInt(), blend("rot", 0xFFFFFFFF.toInt(), 1f))
    }
}
