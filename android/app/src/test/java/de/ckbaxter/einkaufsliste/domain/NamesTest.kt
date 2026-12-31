package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Dieselben Kategorien und Beispiele wie in den Tests des Servers. */
class NamesTest {
    private fun json(path: String) = Json.parseToJsonElement(File("../../$path").readText())

    private fun categories(): List<Category> = buildList {
        fun add(c: JsonObject, order: Int, parent: String?) = add(
            Category(
                id = c.text("name"), name = c.text("name"), icon = c.text("icon"), color = c.text("color"), parentId = parent,
                sortOrder = order, keywords = c.getValue("keywords").jsonArray.map { it.jsonPrimitive.content },
            ),
        )
        json("app/einkaufsliste/default_categories.json").jsonArray.map { it.jsonObject }.forEachIndexed { i, main ->
            add(main, i, null)
            (main["children"] as? JsonArray)?.forEachIndexed { j, sub -> add(sub.jsonObject, j, main.text("name")) }
        }
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun vorschlaegeWieAufDemServer() {
        val categories = categories()
        json("tests/suggestion_cases.json").jsonObject.getValue("suggestions").jsonArray.forEach { case ->
            val (name, expected) = case.jsonArray.map { it.jsonPrimitive.contentOrNull }
            assertEquals(name, expected, suggestCategory(name!!, categories)?.name)
        }
    }

    @Test
    fun gleicherArtikel() {
        json("tests/suggestion_cases.json").jsonObject.getValue("sameProduct").jsonArray.forEach { case ->
            val (a, b) = case.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(nameKey(a), nameKey(b))
        }
    }

    @Test
    fun preisAusDerEingabeWieInDerWeboberflaeche() {
        json("tests/suggestion_cases.json").jsonObject.getValue("prices").jsonArray.forEach { case ->
            val (text, name, quantity, price) = case.jsonArray.map { it.jsonPrimitive.contentOrNull }
            assertEquals(Entry(name!!, quantity, price), parseEntry(text!!))
        }
        val data = Snapshot(products = mapOf("p" to Product("p", "Set 1,49", "k"), "b" to Product("b", "Butter", "k")))
        assertEquals("ein bekannter Name bleibt ganz", Entry("Set 1,49", null), data.readEntry("Set 1,49"))
        assertEquals(listOf("Butter"), data.findProducts("But 1,49", data.readEntry("But 1,49"), 3).map { it.name })
    }

    @Test
    fun mengeAusDerEingabe() {
        mapOf(
            "Milch" to Entry("Milch", null),
            "Milch 2 l" to Entry("Milch", "2 l"),
            "Milch 1,5l" to Entry("Milch", "1,5 l"),
            "2 Paprika" to Entry("Paprika", "2×"),
            "2x Paprika" to Entry("Paprika", "2×"),
            "500g Hack" to Entry("Hack", "500 g"),
            "2 Dosen Mais" to Entry("Mais", "2 Dosen"),
            "  Batterien   AA 4x " to Entry("Batterien AA", "4×"),
            "Milch 3,5%" to Entry("Milch 3,5%", null),
            "7up" to Entry("7up", null),
            "100% Saft" to Entry("100% Saft", null),
            "2" to Entry("2", null),
        ).forEach { (text, expected) -> assertEquals(text, expected, parseEntry(text)) }
    }
}
