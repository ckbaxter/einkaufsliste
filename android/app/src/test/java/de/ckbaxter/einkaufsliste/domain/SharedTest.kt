package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SharedTest {
    private fun read(text: String) = sharedLines(text).map { Triple(it.name, it.quantity, it.note) }

    @Test
    fun zutatenEinesRezepts() {
        mapOf(
            "500 g Hackfleisch" to Triple("Hackfleisch", "500 g", null),
            "- 2 EL Olivenöl" to Triple("Olivenöl", "2 EL", null),
            "• 1 Prise Salz" to Triple("Salz", "1 Prise", null),
            "- [ ] Milch 1,5 l" to Triple("Milch", "1,5 l", null),
            "1. Mehl" to Triple("Mehl", null, null),
            "½ TL Zimt" to Triple("Zimt", "0,5 TL", null),
            "1 1/2 kg Kartoffeln" to Triple("Kartoffeln", "1,5 kg", null),
            "2-3 Karotten" to Triple("Karotten", "3×", null),
            "ca. 200 g Mehl (Type 405)" to Triple("Mehl", "200 g", "Type 405"),
            "Spaghetti (400 g)" to Triple("Spaghetti", "400 g", null),
            "2 Zwiebeln, fein gehackt" to Triple("Zwiebeln", "2×", "fein gehackt"),
            "Zucker: 100 g" to Triple("Zucker", "100 g", null),
            "4 Portionen" to Triple("4 Portionen", null, null),
            "Zubereitung: 40 Minuten" to Triple("Zubereitung: 40 Minuten", null, null),
        ).forEach { (text, expected) -> assertEquals(text, listOf(expected), read("$text\nReis").dropLast(1)) }
    }

    @Test
    fun linksUeberschriftenUndDoppeltesFallenWeg() {
        assertEquals(listOf("Butter", "Mehl"), sharedLines("Zutaten:\n\nButter\n---\nMehl\nbutter\nhttps://example.org/rezept").map { it.name })
        assertTrue(sharedLines("https://example.org/rezept, mit Bild").none { "://" in it.name })
        assertTrue(sharedLines("https://example.org/rezept").isEmpty())
    }

    @Test
    fun eineZeileMitKommas() {
        assertEquals(listOf("Milch" to "1,5 l", "Butter" to null, "Eier" to "10×"), sharedLines("1,5 l Milch, Butter, 10 Eier").map { it.name to it.quantity })
    }

    @Test
    fun listeAlsTextUndWiederZurueck() {
        val data = snapshot(
            Item("1", "rewe", "p-bier", quantity = "6×"), Item("2", "rewe", "p-apfel", quantity = "2 Stück", note = "rot"),
            Item("3", "rewe", "p-butter"), Item("4", "aldi", "p-butter", quantity = "9×"),
        )
        val text = data.sections("rewe", emptyList(), LocalDate.of(2026, 12, 30)).asText("Rewe")
        assertEquals("Einkaufsliste Rewe:\n\n• Apfel (2 Stück)\n• Butter\n• Bier (6×)", text)
        assertEquals(listOf("Apfel" to "2 Stück", "Butter" to null, "Bier" to "6×"), sharedLines(text).map { it.name to it.quantity })
    }

    @Test
    fun vorauswahl() {
        val data = snapshot(Item("1", "rewe", "p-butter"))
        val recipe = sharedLines("250 g Butter\n1 Apfel\nBier\nAlles gut verrühren")
        assertEquals("Offenes nicht, Bekanntes und Zeilen mit Menge schon", listOf(false, true, true, false), data.chosen(recipe, "rewe"))
        assertEquals("anderer Laden", listOf(true, true, true, false), data.chosen(recipe, "aldi"))
        assertEquals("einfache Liste", listOf(true, false), data.chosen(sharedLines("Brot\nButter"), "rewe"))
        val changed = recipe.map { it.copy(chosen = it.name == "Butter") }
        assertEquals("Der Nutzer entscheidet", listOf(true, false, false, false), data.chosen(changed, "rewe"))
    }
}
