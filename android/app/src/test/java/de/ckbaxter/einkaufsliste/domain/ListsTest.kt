package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

internal val OBST = Category("obst", "Obst", "🍎", "#D9480F", sortOrder = 0, keywords = listOf("apfel"))
internal val MILCH = Category("milch", "Milchprodukte", "🥛", "#1565C0", sortOrder = 1, keywords = listOf("milch", "butter"))
internal val DRINKS = Category("drinks", "Getränke", "🥤", "#7048E8", sortOrder = 2)
internal val BIER = Category("bier", "Bier", "🍺", "#E8A200", parentId = "drinks", keywords = listOf("bier"))
internal val REST = Category("rest", "Sonstiges", "📦", "#6B7280", sortOrder = 3, fallback = true)

internal fun snapshot(vararg items: Item) = Snapshot(
    cursor = 5,
    epoch = "e",
    stores = listOf(Store("rewe", "Rewe", "#C62828"), Store("aldi", "Aldi", "#1565C0", sortOrder = 1)).associateBy { it.id },
    categories = listOf(REST, BIER, DRINKS, MILCH, OBST).associateBy { it.id },
    products = listOf(Product("p-butter", "Butter", "milch"), Product("p-bier", "Bier", "bier"), Product("p-apfel", "Apfel", "obst")).associateBy { it.id },
    items = items.associateBy { it.id },
)

class ListsTest {
    private val names = { list: List<Category> -> list.map { it.id } }

    @Test
    fun gangfolge() {
        val all = listOf(REST, BIER, DRINKS, MILCH, OBST)
        assertEquals(listOf("obst", "milch", "drinks", "rest"), names(walkOrder(all, emptyList())))
        // Neue Kategorien folgen den sortierten, „Sonstiges“ bleibt unten, auch wenn es sortiert wurde
        assertEquals(listOf("drinks", "obst", "milch", "rest"), names(walkOrder(all, listOf("rest", "geloescht", "drinks"))))
    }

    @Test
    fun einstellungenAlphabetischMitSonstigesUnten() {
        val gemuese = Category("gemuese", "Gemüse", "🥦", "#2F9E44", sortOrder = 4)
        val tier = Category("tier", "Tierbedarf", "🐾", "#868E96", sortOrder = 5)
        val all = listOf(REST, BIER, DRINKS, MILCH, OBST, gemuese, tier)
        assertEquals(listOf("gemuese", "drinks", "milch", "obst", "tier", "rest"), names(alphabeticalMains(all)))
        assertEquals(listOf("bier"), names(alphabeticalSubs(all, "drinks")))
        // Die Gangfolge bleibt davon unberührt
        assertEquals(listOf("obst", "milch", "drinks", "gemuese", "tier", "rest"), names(walkOrder(all, emptyList())))
    }

    @Test
    fun abschnitteInGangfolgeOhneAbgehakte() {
        val data = snapshot(
            Item("1", "rewe", "p-apfel"), Item("2", "rewe", "p-bier"), Item("3", "rewe", "p-butter", done = true), Item("4", "aldi", "p-butter"),
        )
        val sections = data.sections("rewe", listOf("drinks"), LocalDate.of(2026, 12, 30))
        assertEquals(listOf("drinks", "obst"), sections.map { it.category.id })
        assertEquals("Unterkategorien stehen bei ihrer Hauptkategorie", "bier", sections[0].rows.single().category.id)
        assertEquals(listOf("3"), data.recentlyDone("rewe").map { it.item.id })
        assertEquals(2, data.openCount("rewe"))
    }

    @Test
    fun andereListenNurMitOffenenEintraegen() {
        val here = Item("1", "rewe", "p-butter")
        assertEquals(listOf("2"), snapshot(here, Item("2", "aldi", "p-butter")).openElsewhere(here).map { it.id })
        assertTrue(snapshot(here, Item("2", "aldi", "p-butter", done = true)).openElsewhere(here).isEmpty())
    }

    @Test
    fun aufMehrereListenSetzen() {
        val data = snapshot(Item("1", "rewe", "p-butter"), Item("2", "aldi", "p-butter", done = true))
        fun place(name: String, quantity: String?, vararg stores: String) =
            data.place(name, quantity, stores.toList()).let { p -> p.add.map { it.id } to p.present.map { it.id } }
        assertEquals("Abgehaktes kommt wieder auf die Liste", listOf("aldi") to listOf("rewe"), place(" butter", null, "rewe", "aldi"))
        assertEquals("Menge nachtragen", listOf("rewe", "aldi") to emptyList<String>(), place("Butter", "2×", "rewe", "aldi"))
        val offered = snapshot(Item("1", "rewe", "p-butter"), Item("2", "aldi", "p-butter")).place("Butter", null, listOf("rewe", "aldi"), offerIn = "rewe")
        assertEquals("Angebot nachtragen, nur in diesem Laden", listOf("rewe") to listOf("aldi"), offered.add.map { it.id } to offered.present.map { it.id })
        assertEquals("neuer Artikel", listOf("rewe", "aldi") to emptyList<String>(), place("Brot", null, "rewe", "aldi"))
        assertEquals("gelöschter Laden", listOf("aldi") to emptyList<String>(), place("Brot", null, "weg", "aldi", "aldi"))
    }

    @Test
    fun zuletztGenutzteLaedenZuerst() {
        val data = snapshot()
        assertEquals(listOf("aldi", "rewe"), data.quickStores(listOf("weg", "aldi")).map { it.id })
        assertEquals(listOf("rewe"), data.quickStores(emptyList(), limit = 1).map { it.id })
    }

    @Test
    fun vorschlaegeBeimTippen() {
        val data = snapshot()
        assertEquals(listOf("Butter"), data.matchProducts("bu").map { it.name })
        assertEquals("Wortanfang zuerst", listOf("Bier", "Butter"), data.matchProducts("b").map { it.name })
        assertTrue(data.matchProducts(" ").isEmpty())
    }

    @Test
    fun abgleichUebernimmtUndEntfernt() {
        val before = snapshot(Item("1", "rewe", "p-butter"), Item("2", "rewe", "p-bier"))
        val after = before.merge(
            SyncResponse(9, "e", items = listOf(Item("1", "rewe", "p-butter", deletedAt = "x"), Item("3", "rewe", "p-apfel"))), now = 7,
        )
        assertEquals(setOf("2", "3"), after.items.keys)
        assertEquals(9L to 7L, after.cursor to after.syncedAt)
        assertEquals(before.products, after.products)
    }

    @Test
    fun aktualitaet() {
        val now = 1_766_419_920_000L // 22.12.2025 16:12 UTC
        fun line(c: Connection, minutes: Int, waiting: Int = 0) = freshness(c, now - minutes * 60_000L, waiting, now, ZoneOffset.UTC)
        assertEquals("synchron · Stand 16:12", line(Connection.ONLINE, 0).text)
        assertFalse(line(Connection.ONLINE, 10).stale)
        assertEquals("offline · Stand 16:01 · 2 Änderungen warten · evtl. veraltet", line(Connection.OFFLINE, 11, 2).text)
        assertEquals("offline · Stand gestern 16:12 · evtl. veraltet", line(Connection.OFFLINE, 24 * 60).text)
        assertEquals("verbindet …", freshness(Connection.CONNECTING, null, 0, now).text)
    }

    @Test
    fun schriftfarbe() {
        assertTrue(whiteTextOn("#2E7D5B"))
        assertFalse(whiteTextOn("#FF9F30"))
    }

    /** Eine App vor 1.3.0 hat das Logo beim Abgleich verworfen. Ohne vollen Abgleich käme es nie an. */
    @Test
    fun `Stand einer aelteren App wird einmal vollstaendig geholt`() {
        val old = Json.decodeFromString(Snapshot.serializer(), """{"cursor":9,"epoch":"e"}""")
        assertEquals(true, old.outdated)
        val merged = old.merge(SyncResponse(cursor = 9, epoch = "e"), 7)
        val saved = Json.encodeToString(Snapshot.serializer(), merged)
        assertEquals(false, Json.decodeFromString(Snapshot.serializer(), saved).outdated)
    }

    @Test
    fun scrolltZumNeuenArtikelNurNachOben() {
        val data = snapshot(Item("apfel", "rewe", "p-apfel"), Item("butter", "rewe", "p-butter"), Item("bier", "rewe", "p-bier"))
        val keys = data.sections("rewe", emptyList(), LocalDate.of(2026, 12, 30)).keys()
        assertEquals(listOf("k-obst", "apfel", "k-milch", "butter", "k-drinks", "bier"), keys)

        // Ganz oben bleibt ganz oben, auch wenn ein anderes Handy etwas einträgt
        assertEquals(0, scrollTarget(keys, "k-milch", atTop = true, added = null))
        // Weiter unten: mit der Zeile davor am Rand, hier der Überschrift
        assertEquals(0, scrollTarget(keys, "k-drinks", atTop = false, added = "apfel"))
        assertEquals(2, scrollTarget(keys, "butter", atTop = false, added = "butter"))
        assertEquals(4, scrollTarget(keys, "abgehakt", atTop = false, added = "bier"))
        // Darunter oder von einem anderen Handy: bleibt stehen
        assertNull(scrollTarget(keys, "k-milch", atTop = false, added = "bier"))
        assertNull(scrollTarget(keys, "k-drinks", atTop = false, added = null))
    }

    @Test
    fun laedenFuellenDieZeilen() {
        val stores = listOf("Netto", "dm", "Waldhof", "Edeka").map { Store(it, it, "#000000") }
        assertEquals(listOf("dm", "Edeka", "Netto", "Waldhof"), stores.byName().map { it.name })
        assertEquals("passt alles", listOf(listOf(0, 1, 2)), fillRows(listOf(30, 30, 30), 110, 10))
        assertEquals("das kurze rückt vor", listOf(listOf(0, 1, 3), listOf(2)), fillRows(listOf(30, 30, 60, 20), 100, 10))
        assertEquals("zu breit steht allein", listOf(listOf(0), listOf(1, 2)), fillRows(listOf(200, 30, 30), 100, 10))
        assertEquals(emptyList<List<Int>>(), fillRows(emptyList(), 100, 10))
    }
}
