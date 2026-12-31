package de.ckbaxter.einkaufsliste.data

import de.ckbaxter.einkaufsliste.domain.Category
import de.ckbaxter.einkaufsliste.domain.Item
import de.ckbaxter.einkaufsliste.domain.Product
import de.ckbaxter.einkaufsliste.domain.Snapshot
import de.ckbaxter.einkaufsliste.domain.Store
import de.ckbaxter.einkaufsliste.domain.SyncResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/** Dieselben Regeln wie am Server, siehe tests/test_api.py. Dazu alles rund um die Datei auf dem Handy. */
class LocalApiTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = folder.root.resolve("solo")
    private val current get() = dir.resolve("daten.json")
    private val before get() = dir.resolve("daten.vorher.json")
    private lateinit var api: LocalApi

    /** Auch als Neustart der App. */
    private fun open() = LocalApi(
        dir, { File("../../app/einkaufsliste/default_categories.json").readText() }, { host -> byteArrayOf(9).takeIf { host == "laden.example" } },
    )

    @Before
    fun start() {
        api = open()
    }

    private fun body(vararg fields: Pair<String, Any?>) = buildJsonObject {
        fields.forEach { (key, value) ->
            when (value) {
                null -> put(key, JsonNull)
                is Int -> put(key, value)
                is Boolean -> put(key, value)
                is List<*> -> putJsonArray(key) { value.forEach { add(JsonPrimitive(it as String)) } }
                else -> put(key, value as String)
            }
        }
    }

    private fun post(path: String, vararg fields: Pair<String, Any?>) = runBlocking { api.post(path, body(*fields)) }
    private fun patch(path: String, vararg fields: Pair<String, Any?>) = runBlocking { api.patch(path, body(*fields)) }
    private fun delete(path: String) = runBlocking { api.delete(path) }
    private fun item(text: String): Item = AppJson.decodeFromString(Item.serializer(), text)

    private fun sync(since: Long = 0): SyncResponse =
        AppJson.decodeFromString(SyncResponse.serializer(), runBlocking { api.get("/sync?since=$since") })

    private fun store(name: String = "Rewe"): Store =
        AppJson.decodeFromString(Store.serializer(), post("/stores", "name" to name, "color" to "#C62828"))

    private fun add(store: Store, name: String, vararg more: Pair<String, Any?>) =
        item(post("/items", "storeId" to store.id, "name" to name, *more))

    private fun done(item: Item, done: Boolean = true, version: Int = item.version) =
        item(post("/items/${item.id}/done", "version" to version, "done" to done))

    private fun category(name: String): Category = sync().categories.first { it.name == name && it.deletedAt == null }
    private fun product(name: String): Product = sync().products.first { it.name == name && it.deletedAt == null }

    private fun fails(status: Int, code: String, block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            assertEquals("${e.message}", status to code, e.status to e.code)
            return e
        }
        fail("Fehler $status erwartet")
        throw AssertionError()
    }

    private fun invalid(block: () -> Unit) = fails(422, "validation_error", block)

    // ---------- Artikel und Einträge ----------

    @Test
    fun ersterStartBringtDieKategorienMit() {
        val first = sync()
        assertEquals(28, first.categories.size)
        assertEquals(16, first.categories.count { it.parentId == null })
        assertEquals(listOf("Sonstiges"), first.categories.filter { it.fallback }.map { it.name })
        assertTrue(first.stores.isEmpty() && first.items.isEmpty())
    }

    @Test
    fun neuerArtikelBekommtDieVorgeschlageneKategorie() {
        val rewe = store()
        add(rewe, "Hähnchenbrust")
        add(rewe, "Schraubenzieher")
        assertEquals(category("Geflügel").id, product("Hähnchenbrust").categoryId)
        assertEquals(category("Sonstiges").id, product("Schraubenzieher").categoryId)
    }

    @Test
    fun gewaehlteKategorieGiltInAllenLaeden() {
        val (rewe, aldi) = store("Rewe") to store("Aldi")
        val snacks = category("Süßes & Snacks").id
        val item = add(rewe, "Mais")
        patch("/items/${item.id}", "version" to 1, "categoryId" to snacks)
        assertEquals(item.productId, add(aldi, " mais ").productId)
        assertEquals(snacks, product("Mais").categoryId)
        invalid { add(rewe, "Brot", "categoryId" to "gibt-es-nicht") }
    }

    @Test
    fun nichtsStehtDoppeltAufEinerListe() {
        val rewe = store()
        val first = add(rewe, "Milch", "quantity" to "1 l")
        assertEquals(first, add(rewe, "milch"))
        assertEquals("2 l", add(rewe, "Milch", "quantity" to "2 l").quantity)
        assertEquals(1, sync().items.size)
    }

    @Test
    fun abgehakterArtikelWirdOhneAlteMengeGeoeffnet() {
        val rewe = store()
        val item = done(add(rewe, "Milch", "quantity" to "1 l", "note" to "Bio", "offer" to "open"))
        assertTrue(item.done && item.doneAt != null)
        val again = add(rewe, "Milch")
        assertEquals(item.id, again.id)
        assertFalse(again.done)
        assertEquals(listOf(null, null, "Bio", null), listOf(again.doneAt, again.quantity, again.note, again.offer))
    }

    @Test
    fun rueckgaengigBehaeltMengeUndAngebot() {
        val item = done(add(store(), "Milch", "quantity" to "1 l", "offer" to "2026-12-21"))
        val again = done(item, done = false)
        assertEquals(listOf(false, "1 l", "2026-12-21"), listOf(again.done, again.quantity, again.offer))
    }

    @Test
    fun anlegenMitEigenerIdIstWiederholbar() {
        val rewe = store()
        val own = UUID.randomUUID().toString()
        val first = add(rewe, "Brot", "id" to own)
        assertEquals(own, first.id)
        done(first)
        assertTrue("der Haken bleibt", add(rewe, "Brot", "id" to own).done)
    }

    @Test
    fun umbenennenWechseltDenArtikel() {
        val rewe = store()
        val item = add(rewe, "Milch")
        add(rewe, "Brot")
        val changed = item(patch("/items/${item.id}", "version" to 1, "name" to "Hafermilch"))
        assertEquals(product("Hafermilch").id, changed.productId)
        invalid { patch("/items/${item.id}", "version" to changed.version, "name" to "Brot") }
    }

    @Test
    fun angabenEntfernen() {
        val item = add(store(), "Milch", "quantity" to "1 l", "note" to "Bio", "offer" to "open")
        val changed = item(patch("/items/${item.id}", "version" to 1, "quantity" to "", "note" to null, "offer" to ""))
        assertEquals(listOf(null, null, null), listOf(changed.quantity, changed.note, changed.offer))
        val span = "2027-01-07/2027-01-09"
        assertEquals(span, item(patch("/items/${item.id}", "version" to changed.version, "offer" to span)).offer)
    }

    @Test
    fun preisGehoertZumAngebot() {
        val rewe = store()
        assertNull("ohne Angebot kein Preis", add(rewe, "Milch", "price" to "1.09").price)
        assertEquals("1.49", add(rewe, "Butter", "offer" to "2026-12-28", "price" to "1.49").price)
        assertEquals("1.49", add(rewe, "Butter", "offer" to "2026-12-28").price)
        assertEquals("1.39", add(rewe, "Butter", "price" to "1.39").price)
        var item = add(rewe, "Butter", "offer" to "open")
        assertNull("ein neues Angebot hat seinen eigenen Preis", item.price)
        fun change(vararg fields: Pair<String, Any?>): Pair<String?, String?> {
            item = item(patch("/items/${item.id}", "version" to item.version, *fields))
            return item.offer to item.price
        }
        assertEquals("open" to "0.99", change("price" to "0.99"))
        assertEquals("2026-12-28" to "0.99", change("offer" to "2026-12-28"))
        assertEquals("2026-12-28" to null, change("price" to ""))
        assertEquals(null to null, change("price" to "0.99", "offer" to ""))
        assertEquals("open" to "0.99", change("price" to "0.99", "offer" to "open"))
        done(item)
        assertNull("neuer Einkauf", add(rewe, "Butter", "offer" to "open").price)
    }

    @Test
    fun heuteNichtBekommen() {
        val rewe = store()
        fun miss(item: Item, day: String) = item(patch("/items/${item.id}", "version" to item.version, "missed" to day))
        val item = miss(add(rewe, "Milch"), "2026-12-30")
        assertEquals("2026-12-30", item.missed)
        val again = add(rewe, "Milch")
        assertEquals("neu eingetragen", null, again.missed)
        assertEquals("abgehakt", null, done(miss(again, "2026-12-30")).missed)
        fails(422, "validation_error") { patch("/items/${item.id}", "version" to 1, "missed" to "heute") }
    }

    @Test
    fun konfliktNenntDenAktuellenStand() {
        val item = add(store(), "Milch")
        patch("/items/${item.id}", "version" to 1, "quantity" to "2 l")
        val e = fails(409, "version_conflict") { patch("/items/${item.id}", "version" to 1, "quantity" to "3 l") }
        assertEquals("2 l", AppJson.decodeFromJsonElement(Item.serializer(), e.current!!).quantity)
        fails(409, "version_conflict") { delete("/items/${item.id}?version=1") }
    }

    @Test
    fun abhakenIstWiederholbarUndNeueresGewinnt() {
        val rewe = store()
        val item = add(rewe, "Milch")
        val first = done(item)
        assertEquals(first, done(item))
        add(rewe, "Milch")
        assertFalse(done(item, version = 1).done)
    }

    @Test
    fun ungueltigeEingaben() {
        val rewe = store()
        listOf(
            "2026-12-22", "2026-02-30", "20261221", "immer", 5,
            "2027-01-09/2027-01-07", "2027-01-07/", "/2027-01-09", "2027-01-07/2027-01-08/2027-01-09",
        ).forEach { offer -> invalid { add(rewe, "Butter", "offer" to offer) } }
        listOf("1,49", "1.5", "2", "01.49", "10000.00", 1).forEach { price -> invalid { add(rewe, "Butter", "offer" to "open", "price" to price) } }
        invalid { add(rewe, "  ") }
        invalid { add(rewe, "x".repeat(81)) }
        invalid { add(rewe, "Brot\u0007") }
        invalid { post("/stores", "name" to "Rewe", "color" to "rot") }
        assertTrue(sync().items.isEmpty())
    }

    // ---------- Läden, Kategorien und bekannte Artikel ----------

    @Test
    fun ladenAendernUndGangfolge() {
        val rewe = store()
        val order = listOf(category("Getränke").id, category("Obst").id)
        val text = patch("/stores/${rewe.id}", "version" to 1, "name" to "Rewe City", "categoryOrder" to order)
        val changed = AppJson.decodeFromString(Store.serializer(), text)
        assertEquals(listOf("Rewe City", rewe.color, order, 2), listOf(changed.name, changed.color, changed.categoryOrder, changed.version))
        listOf(listOf(order[0], order[0]), listOf(category("Bier").id), listOf("gibt-es-nicht")).forEach {
            invalid { patch("/stores/${rewe.id}", "version" to 2, "categoryOrder" to it) }
        }
    }

    @Test
    fun ladenLoeschenNimmtSeineEintraegeMit() {
        val (rewe, aldi) = store("Rewe") to store("Aldi")
        add(rewe, "Milch")
        add(aldi, "Milch")
        delete("/stores/${rewe.id}?version=1")
        assertEquals(listOf(aldi.id), sync().items.filter { it.deletedAt == null }.map { it.storeId })
        fails(404, "not_found") { add(rewe, "Brot") }
    }

    @Test
    fun kategorieEinesBekanntenArtikelsAendern() {
        add(store(), "Mlich")
        val old = product("Mlich")
        val fruit = category("Obst").id
        patch("/products/${old.id}", "version" to 1, "categoryId" to fruit)
        assertEquals(listOf(fruit, 2), product("Mlich").let { listOf(it.categoryId, it.version) })
        fails(409, "version_conflict") { patch("/products/${old.id}", "version" to 1, "categoryId" to fruit) }
        invalid { patch("/products/${old.id}", "version" to 2, "categoryId" to "gibt-es-nicht") }
        invalid { patch("/products/${old.id}", "version" to 2) }
    }

    @Test
    fun abgehakteLeeren() {
        val rewe = store()
        done(add(rewe, "Milch"))
        add(rewe, "Brot")
        post("/stores/${rewe.id}/clear-done")
        assertEquals(listOf(product("Brot").id), sync().items.filter { it.deletedAt == null }.map { it.productId })
    }

    @Test
    fun kategorieLoeschenVerschiebtArtikel() {
        val rewe = store()
        add(rewe, "Petersilie")
        add(rewe, "Lachs")
        delete("/categories/${category("Kräuter").id}?version=1")
        delete("/categories/${category("Fisch").id}?version=1")
        assertEquals(category("Gemüse").id, product("Petersilie").categoryId)
        assertEquals(category("Sonstiges").id, product("Lachs").categoryId)
        listOf("Sonstiges", "Fleisch").forEach { fails(409, "in_use") { delete("/categories/${category(it).id}?version=1") } }
    }

    @Test
    fun kategorienHabenNurZweiEbenen() {
        fun create(parent: String) =
            post("/categories", "name" to "Neu", "icon" to "🧄", "color" to "#112233", "parentId" to category(parent).id)
        create("Gemüse")
        listOf("Kräuter", "Sonstiges").forEach { invalid { create(it) } }
        val old = category("Obst")
        patch("/categories/${old.id}", "version" to 1, "name" to "Früchte")
        assertEquals(old.copy(name = "Früchte", version = 2), category("Früchte"))
    }

    @Test
    fun bekanntenArtikelLoeschen() {
        val item = add(store(), "Mlich")
        val path = "/products/${product("Mlich").id}?version=1"
        fails(409, "in_use") { delete(path) }
        done(item)
        delete(path)
        assertTrue(sync().items.all { it.deletedAt != null } && sync().products.all { it.deletedAt != null })
    }

    @Test
    fun eigenesLogo() {
        val rewe = store()
        val image = byteArrayOf(1, 2, 3)
        fun logo() = runBlocking { api.bytes("/stores/${rewe.id}/logo?v=x") }
        fails(404, "not_found") { logo() }
        val id = AppJson.decodeFromString(Store.serializer(), runBlocking { api.putImage("/stores/${rewe.id}/logo", image) }).logo
        assertTrue(Regex("[0-9a-f]{32}").matches(id!!))
        api = open()
        assertArrayEquals(image, logo())
        delete("/stores/${rewe.id}/logo")
        assertNull(sync().stores.single().logo)
        assertTrue(dir.resolve("logos").listFiles()!!.isEmpty())
    }

    @Test
    fun logoVonDerWebseite() {
        val rewe = store()
        fun fetch(website: String) = post("/stores/${rewe.id}/logo", "website" to website)
        val saved = AppJson.decodeFromString(Store.serializer(), fetch(" https://Laden.example/angebote?x=1 "))
        assertEquals("laden.example", saved.website)
        assertArrayEquals(byteArrayOf(9), runBlocking { api.bytes("/stores/${rewe.id}/logo") })
        fails(422, "logo_not_found") { fetch("nichts.example") }
        listOf("rewe", "http://", "192.168.1.1", "a b.de").forEach { invalid { fetch(it) } }
        assertEquals("Das alte Logo bleibt", saved.logo, sync().stores.single().logo)
    }

    // ---------- Abgleich und Datei ----------

    @Test
    fun abgleichLiefertNurAenderungenUndLoeschungen() {
        val item = add(store(), "Milch")
        val all = sync()
        val empty = sync(all.cursor)
        assertTrue(listOf(empty.items, empty.stores, empty.categories, empty.products).all { it.isEmpty() })
        delete("/items/${item.id}?version=1")
        val changed = sync(all.cursor)
        assertEquals(listOf(item.id), changed.items.filter { it.deletedAt != null }.map { it.id })
        assertEquals(all.epoch, changed.epoch)
        assertTrue(Snapshot().merge(all, 0).merge(changed, 0).items.isEmpty())
    }

    @Test
    fun neustartBehaeltDenStand() {
        add(store(), "Milch")
        val old = sync()
        api = open()
        assertEquals(old, sync())
    }

    @Test
    fun beschaedigteDateiBringtDenStandDavorZurueck() {
        val rewe = store()
        add(rewe, "Milch")
        val old = sync()
        add(rewe, "Brot")
        current.writeText(current.readText().dropLast(50))
        api = open()
        val back = sync()
        assertEquals(old.items, back.items)
        assertNotEquals("Die Oberfläche muss alles neu holen", old.epoch, back.epoch)
        add(rewe, "Eier")
        api = open()
        assertEquals(2, sync().items.size)
    }

    @Test
    fun abbruchZwischenDenDateienVerliertNichts() {
        val rewe = store()
        add(rewe, "Milch")
        current.renameTo(before) // der neue Stand war noch nicht an seinem Platz
        api = open()
        assertEquals(1, sync().items.size)
    }

    @Test
    fun allesUnlesbarIstEinFehlerUndKeineLeereListe() {
        add(store(), "Milch")
        listOf("", "{}", "kaputt").forEach { broken ->
            current.writeText(broken)
            before.writeText(broken)
            api = open()
            fails(500, "damaged") { sync() }
            fails(500, "damaged") { store("Aldi") }
            assertTrue("beschädigt" in api.problem!!)
            assertEquals(broken to broken, current.readText() to before.readText())
        }
    }

    @Test
    fun nichtGespeicherteAenderungGiltNicht() {
        val rewe = store()
        val old = sync()
        val block = dir.resolve("daten.neu.json").apply { mkdirs() } // lässt sich nicht beschreiben
        fails(500, "storage") { add(rewe, "Milch") }
        assertEquals(old, sync())
        assertNull("Lesen klappt wieder", api.problem)
        block.delete()
        add(rewe, "Milch")
        assertEquals(1, sync().items.size)
    }

    @Test
    fun raeumtVieleLoeschungenAuf() {
        val rewe = store()
        repeat(251) {
            val item = add(rewe, "Milch")
            delete("/items/${item.id}?version=1")
            val other = add(rewe, "Brot")
            delete("/items/${other.id}?version=1")
        }
        val keep = add(rewe, "Eier")
        val old = sync()
        api = open()
        val clean = sync()
        assertEquals(listOf(keep.id), clean.items.map { it.id })
        assertNotEquals(old.epoch, clean.epoch)
        api = open()
        assertEquals("nur einmal", clean, sync())
    }
}
