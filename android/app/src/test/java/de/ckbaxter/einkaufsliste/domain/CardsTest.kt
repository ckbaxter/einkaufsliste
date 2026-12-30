package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardsTest {
    private val apps = listOf("Admin", "Lidl Connect", "Lidl Plus", "Mein dm", "Netto plus")

    @Test
    fun schlaegtDieAppDesLadensVor() {
        fun suggest(store: String) = suggestApp(store, apps) { it }
        assertEquals("Lidl Plus", suggest("Lidl"))
        assertEquals("Mein dm", suggest("dm"))
        assertEquals("Netto plus", suggest(" NETTO "))
        assertNull("Nur ganze Wörter zählen", suggest("Net"))
        assertNull(suggest("More Nutrition"))
        assertNull(suggest("!"))
    }
}
