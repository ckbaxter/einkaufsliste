package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpsTest {
    private val butter = Item("1", "rewe", "p-butter", quantity = "250 g", version = 3)

    @Test
    fun hinzufuegenMitBekanntemArtikel() {
        val data = snapshot().applyOps(listOf(Op.Add("neu", "rewe", " butter ", "2×")))
        val item = data.items.getValue("neu")
        assertEquals("p-butter" to "2×", item.productId to item.quantity)
    }

    @Test
    fun hinzufuegenOeffnetAbgehaktenOhneAlteMenge() {
        val done = snapshot(butter.copy(note = "Bio", done = true, doneAt = "x"))
        fun add(quantity: String?) = done.applyOps(listOf(Op.Add("neu", "rewe", "Butter", quantity))).items.values.toList()
        assertEquals(listOf(butter.copy(note = "Bio", quantity = null)), add(null))
        assertEquals(listOf(butter.copy(note = "Bio", quantity = "2×")), add("2×"))
    }

    @Test
    fun hinzufuegenLaesstOffenenUnveraendert() {
        val data = snapshot(butter).applyOps(listOf(Op.Add("neu", "rewe", "Butter")))
        assertEquals(listOf(butter), data.items.values.toList())
    }

    @Test
    fun neuerArtikelBekommtKategorieUndIstAufZweiListenDerselbe() {
        val data = snapshot().applyOps(listOf(Op.Add("a", "rewe", "Buttermilch"), Op.Add("b", "aldi", "buttermilch"), Op.Add("c", "rewe", "Schraube")))
        val (a, b, c) = listOf("a", "b", "c").map { data.items.getValue(it) }
        assertEquals("milch", data.products.getValue(a.productId).categoryId)
        assertEquals("rest", data.products.getValue(c.productId).categoryId)
        assertEquals(listOf(b), data.openElsewhere(a))
    }

    @Test
    fun abhakenUndWiederOeffnen() {
        val done = Op.SetDone("1", 3, true, "2026-12-22T10:00:00Z")
        val data = snapshot(butter).applyOps(listOf(done))
        assertTrue(data.items.getValue("1").done)
        val again = data.applyOps(listOf(done.copy(done = false))).items.getValue("1")
        assertEquals(butter, again)
    }

    @Test
    fun bearbeiten() {
        val edit = Op.Edit("1", 3, butter, quantity = "", note = "Bio", categoryId = "obst")
        val data = snapshot(butter).applyOps(listOf(edit))
        val item = data.items.getValue("1")
        assertNull(item.quantity)
        assertEquals("Bio", item.note)
        assertEquals("obst", data.products.getValue("p-butter").categoryId)
    }

    @Test
    fun verschiebenNimmtMengeUndNotizMit() {
        val move = Op.Move("1", 3, "neu", "aldi", "Butter", "250 g", "Bio")
        val data = snapshot(butter).applyOps(listOf(move))
        assertEquals(listOf(Item("neu", "aldi", "p-butter", "250 g", "Bio", version = 0)), data.items.values.toList())
        assertEquals("Butter bleibt bei Milchprodukten", snapshot().products, data.products)
        val gone = snapshot(butter).applyOps(listOf(move.copy(storeId = "weg")))
        assertEquals("Den Laden gibt es nicht mehr, der Artikel bleibt hier", listOf(butter), gone.items.values.toList())
    }

    @Test
    fun verschiebenOeffnetAbgehaktenImAnderenLaden() {
        val old = Item("2", "aldi", "p-butter", quantity = "2×", note = "gesalzen", done = true, doneAt = "x", version = 5)
        val data = snapshot(butter, old).applyOps(listOf(Op.Move("1", 3, "neu", "aldi", "Butter")))
        assertEquals(listOf(old.copy(quantity = null, done = false, doneAt = null)), data.items.values.toList())
    }

    @Test
    fun angebotGiltFuerEinenEinkauf() {
        val offered = butter.copy(offer = "2026-12-21")
        fun add(item: Item, offer: String?) =
            snapshot(item).applyOps(listOf(Op.Add("neu", "rewe", "Butter", offer = offer))).items.values.single().offer
        assertEquals("offen: bleibt", "2026-12-21", add(offered, null))
        assertEquals("offen: neu gesetzt", OFFER_OPEN, add(offered, OFFER_OPEN))
        assertNull("abgehakt: neuer Einkauf", add(offered.copy(done = true), null))
        val removed = snapshot(offered).applyOps(listOf(Op.Edit("1", 3, offered, offer = "")))
        assertEquals(butter, removed.items.getValue("1"))
        val edit = Op.Edit("1", 3, butter, offer = OFFER_OPEN)
        assertEquals(Conflict.RETRY, resolveEdit(edit, butter.copy(quantity = "1 kg")))
        assertEquals(Conflict.ALREADY_DONE, resolveEdit(edit, butter.copy(offer = OFFER_OPEN)))
        assertEquals(Conflict.GIVE_UP, resolveEdit(edit, offered))
    }

    @Test
    fun preisGehoertZumAngebot() {
        val offered = butter.copy(offer = "2026-12-21", price = "1.49")
        fun add(item: Item, offer: String?, price: String? = null) =
            snapshot(item).applyOps(listOf(Op.Add("neu", "rewe", "Butter", offer = offer, price = price))).items.values.single().price
        assertEquals("1.49", add(offered, null))
        assertEquals("0.99", add(offered, "2026-12-21", "0.99"))
        assertNull("neues Angebot, neuer Preis", add(offered, OFFER_OPEN))
        assertNull("neuer Einkauf", add(offered.copy(done = true), "2026-12-21"))
        assertNull("ohne Angebot kein Preis", add(butter, null, "1.49"))
        val removed = snapshot(offered).applyOps(listOf(Op.Edit("1", 3, offered, offer = "")))
        assertEquals(butter, removed.items.getValue("1"))
        val edit = Op.Edit("1", 3, offered, price = "0.99")
        assertEquals(Conflict.RETRY, resolveEdit(edit, offered.copy(quantity = "1 kg")))
        assertEquals(Conflict.ALREADY_DONE, resolveEdit(edit, offered.copy(price = "0.99")))
        assertEquals(Conflict.GIVE_UP, resolveEdit(edit, offered.copy(price = "1.19")))
    }

    @Test
    fun umbenennenInVorhandenenEintragBleibtBeimAlten() {
        val data = snapshot(butter, Item("2", "rewe", "p-bier")).applyOps(listOf(Op.Edit("1", 3, butter, name = "Bier")))
        assertEquals("p-butter", data.items.getValue("1").productId)
    }

    @Test
    fun aenderungenAnFehlendenEintraegenSchadenNicht() {
        val data = snapshot()
        assertEquals(data, data.applyOps(listOf(Op.SetDone("x", 1, true, ""), Op.Remove("x", 1), Op.Edit("x", 1, butter), Op.Add("a", "weg", "Brot"))))
    }

    @Test
    fun konflikteBeimBearbeiten() {
        val edit = Op.Edit("1", 3, butter, quantity = "500 g")
        assertEquals("nur der Haken wurde geändert", Conflict.RETRY, resolveEdit(edit, butter.copy(done = true)))
        assertEquals("Antwort ging verloren", Conflict.ALREADY_DONE, resolveEdit(edit, butter.copy(quantity = "500 g")))
        assertEquals("andere Menge", Conflict.GIVE_UP, resolveEdit(edit, butter.copy(quantity = "1 kg")))
        val rename = Op.Edit("1", 3, butter, name = "Margarine")
        assertEquals(Conflict.GIVE_UP, resolveEdit(rename, butter.copy(productId = "p-bier")))
        assertEquals(Conflict.RETRY, resolveEdit(rename, butter.copy(quantity = "1 kg")))
    }

    @Test
    fun warteschlangeUeberstehtDasSpeichern() {
        val ops = listOf(Op.Add("a", "rewe", "Brot", "2×"), Op.SetDone("1", 3, true, "t"), Op.Edit("1", 3, butter, note = ""), Op.Remove("1", 3), Op.Move("1", 3, "n", "aldi", "Butter"))
        val text = Json.encodeToString(ops)
        assertEquals(ops, Json.decodeFromString<List<Op>>(text))
        assertEquals("b", ops[0].withItemId("b").itemId)
    }
}
