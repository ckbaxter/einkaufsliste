package de.ckbaxter.einkaufsliste.data

import de.ckbaxter.einkaufsliste.domain.Category
import de.ckbaxter.einkaufsliste.domain.Item
import de.ckbaxter.einkaufsliste.domain.Product
import de.ckbaxter.einkaufsliste.domain.Record
import de.ckbaxter.einkaufsliste.domain.Store
import de.ckbaxter.einkaufsliste.domain.cleanName
import de.ckbaxter.einkaufsliste.domain.nameKey
import de.ckbaxter.einkaufsliste.domain.suggestCategory
import de.ckbaxter.einkaufsliste.domain.withoutLonePrice
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

@Serializable
private data class DefaultCategory(
    val name: String,
    val icon: String,
    val color: String,
    val keywords: List<String> = emptyList(),
    val fallback: Boolean = false,
    val children: List<DefaultCategory> = emptyList(),
)

/** Zugriff auf eine Art von Datensätzen, damit Anlegen, Ändern und Löschen nur einmal dastehen. */
class Table<T : Record>(
    val serializer: KSerializer<T>,
    val rows: (Book) -> Map<String, Row<T>>,
    val with: (Book, Map<String, Row<T>>) -> Book,
    val version: (T) -> Int,
    /** Setzt Version, Zeitpunkt der Änderung und der Löschung. */
    val stamp: (T, Int, String, String?) -> T,
)

val STORES = Table(Store.serializer(), { it.stores }, { b, r -> b.copy(stores = r) }, { it.version }) { s, v, _, gone ->
    s.copy(version = v, deletedAt = gone)
}
val CATEGORIES = Table(Category.serializer(), { it.categories }, { b, r -> b.copy(categories = r) }, { it.version }) { c, v, _, gone ->
    c.copy(version = v, deletedAt = gone)
}
val PRODUCTS = Table(Product.serializer(), { it.products }, { b, r -> b.copy(products = r) }, { it.version }) { p, v, _, gone ->
    p.copy(version = v, deletedAt = gone)
}
val ITEMS = Table(Item.serializer(), { it.items }, { b, r -> b.copy(items = r) }, { it.version }) { i, v, at, gone ->
    i.copy(version = v, updatedAt = at, deletedAt = gone)
}

fun notFound() = ApiException(404, "not_found", "Der Eintrag wurde nicht gefunden.")
fun invalid(message: String) = ApiException(422, "validation_error", message)

/**
 * Die Regeln aus app/einkaufsliste/service.py für den Betrieb ohne Server. Ändert sich dort etwas, gehört es auch
 * hierher. Alle Änderungen eines Aufrufs entstehen in [book] und gelten erst, wenn der Aufrufer es speichert.
 */
class LocalRules(book: Book, private val now: () -> String, private val newId: () -> String) {
    var book: Book = book
        private set

    // ---------- Datensätze ----------

    fun <T : Record> live(table: Table<T>): List<Row<T>> =
        table.rows(book).values.filter { it.value.deletedAt == null }.sortedBy { it.seq }

    fun <T : Record> find(table: Table<T>, id: String): Row<T> =
        table.rows(book)[id]?.takeIf { it.value.deletedAt == null } ?: throw notFound()

    private fun <T : Record> checked(table: Table<T>, id: String, version: Int): Row<T> {
        val row = find(table, id)
        if (table.version(row.value) != version) {
            throw ApiException(
                409, "version_conflict", "Der Eintrag wurde inzwischen geändert.",
                current = AppJson.encodeToJsonElement(table.serializer, row.value),
            )
        }
        return row
    }

    private fun <T : Record> put(table: Table<T>, value: T, version: Int, doneVersion: Int, deleted: Boolean = false): Row<T> {
        val at = now()
        val row = Row(table.stamp(value, version, at, at.takeIf { deleted }), book.seq + 1, at, doneVersion)
        book = table.with(book.copy(seq = row.seq), table.rows(book) + (value.id to row))
        return row
    }

    private fun <T : Record> insert(table: Table<T>, value: T): Row<T> = put(table, value, version = 1, doneVersion = 1)

    private fun <T : Record> write(table: Table<T>, row: Row<T>, doneVersion: Int = row.doneVersion, change: (T) -> T): Row<T> =
        put(table, change(row.value), table.version(row.value) + 1, doneVersion)

    private fun <T : Record> remove(table: Table<T>, row: Row<T>) {
        put(table, row.value, table.version(row.value) + 1, row.doneVersion, deleted = true)
    }

    // ---------- Läden ----------

    fun createStore(name: String, color: String, sortOrder: Int): Store =
        insert(STORES, Store(newId(), name, color, sortOrder)).value

    fun updateStore(id: String, version: Int, name: String?, color: String?, sortOrder: Int?, order: List<String>?): Store {
        val row = checked(STORES, id, version)
        if (order != null) {
            val known = live(CATEGORIES).filter { it.value.parentId == null }.map { it.value.id }.toSet()
            if (order.toSet().size != order.size || !known.containsAll(order)) {
                throw invalid("Die Gangfolge enthält unbekannte oder doppelte Kategorien.")
            }
        }
        return write(STORES, row) {
            it.copy(
                name = name ?: it.name, color = color ?: it.color, sortOrder = sortOrder ?: it.sortOrder,
                categoryOrder = order ?: it.categoryOrder,
            )
        }.value
    }

    fun deleteStore(id: String, version: Int) {
        val row = checked(STORES, id, version)
        live(ITEMS).filter { it.value.storeId == id }.forEach { remove(ITEMS, it) }
        remove(STORES, row)
    }

    fun setLogo(id: String, logo: String?, website: String?): Store =
        write(STORES, find(STORES, id)) { it.copy(logo = logo, website = website) }.value

    fun clearDone(storeId: String) {
        find(STORES, storeId)
        live(ITEMS).filter { it.value.storeId == storeId && it.value.done }.forEach { remove(ITEMS, it) }
    }

    // ---------- Kategorien ----------

    /** Standardkategorien, genau einmal beim ersten Start. */
    fun seedCategories(json: String) {
        fun add(c: DefaultCategory, parent: String?, order: Int): String = insert(
            CATEGORIES, Category(newId(), c.name, c.icon, c.color, parent, order, c.keywords, c.fallback),
        ).value.id
        AppJson.decodeFromString<List<DefaultCategory>>(json).forEachIndexed { i, main ->
            val parent = add(main, null, i)
            main.children.forEachIndexed { j, sub -> add(sub, parent, j) }
        }
    }

    fun createCategory(name: String, icon: String, color: String, parentId: String?, sortOrder: Int): Category {
        if (parentId != null) {
            val parent = book.categories[parentId]?.value?.takeIf { it.deletedAt == null }
            if (parent == null || parent.parentId != null || parent.fallback) {
                throw invalid("Unterkategorien gibt es nur unter einer Hauptkategorie.")
            }
        }
        return insert(CATEGORIES, Category(newId(), name, icon, color, parentId, sortOrder)).value
    }

    fun updateCategory(id: String, version: Int, name: String?, icon: String?, color: String?, sortOrder: Int?): Category =
        write(CATEGORIES, checked(CATEGORIES, id, version)) {
            it.copy(name = name ?: it.name, icon = icon ?: it.icon, color = color ?: it.color, sortOrder = sortOrder ?: it.sortOrder)
        }.value

    /** Artikel der Kategorie wandern zur Hauptkategorie, sonst zur Auffangkategorie („Sonstiges“). */
    fun deleteCategory(id: String, version: Int) {
        val row = checked(CATEGORIES, id, version)
        if (row.value.fallback) {
            throw ApiException(409, "in_use", "Diese Kategorie nimmt alles ohne Zuordnung auf und bleibt bestehen.")
        }
        if (live(CATEGORIES).any { it.value.parentId == id }) {
            throw ApiException(409, "in_use", "Die Kategorie hat noch Unterkategorien. Erst diese löschen.")
        }
        val target = row.value.parentId ?: fallback()
        live(PRODUCTS).filter { it.value.categoryId == id }.forEach { p -> write(PRODUCTS, p) { it.copy(categoryId = target) } }
        remove(CATEGORIES, row)
    }

    private fun fallback(): String = live(CATEGORIES).first { it.value.fallback }.value.id

    // ---------- Artikel ----------

    /**
     * Artikel zum Namen holen oder anlegen. Eine ausdrücklich gewählte Kategorie wird am Artikel gemerkt.
     * [default]: Kategorie für einen neuen Artikel, wenn die Stichwörter nichts ergeben.
     */
    private fun product(name: String, categoryId: String?, default: String? = null): Product {
        if (categoryId != null && live(CATEGORIES).none { it.value.id == categoryId }) {
            throw invalid("Die Kategorie gibt es nicht.")
        }
        val key = nameKey(name)
        val known = live(PRODUCTS).firstOrNull { nameKey(it.value.name) == key }
        if (known != null) {
            if (categoryId == null || categoryId == known.value.categoryId) return known.value
            return write(PRODUCTS, known) { it.copy(categoryId = categoryId) }.value
        }
        val category = categoryId ?: suggestCategory(name, live(CATEGORIES).map { it.value })?.id ?: default ?: fallback()
        return insert(PRODUCTS, Product(newId(), cleanName(name), category)).value
    }

    /** Kategorie eines bekannten Artikels ändern. Sie gilt in allen Läden. */
    fun updateProduct(id: String, version: Int, categoryId: String): Product {
        if (live(CATEGORIES).none { it.value.id == categoryId }) throw invalid("Die Kategorie gibt es nicht.")
        val row = checked(PRODUCTS, id, version)
        if (categoryId == row.value.categoryId) return row.value
        return write(PRODUCTS, row) { it.copy(categoryId = categoryId) }.value
    }

    /** Aus den Vorschlägen entfernen. Abgehakte Einträge gehen mit, offene verhindern das Löschen. */
    fun deleteProduct(id: String, version: Int) {
        val row = checked(PRODUCTS, id, version)
        val items = live(ITEMS).filter { it.value.productId == id }
        if (items.any { !it.value.done }) throw ApiException(409, "in_use", "Der Artikel steht noch auf einer Liste.")
        items.forEach { remove(ITEMS, it) }
        remove(PRODUCTS, row)
    }

    // ---------- Einträge ----------

    private fun onList(storeId: String, productId: String): Row<Item>? =
        live(ITEMS).firstOrNull { it.value.storeId == storeId && it.value.productId == productId }

    private fun writeDone(row: Row<Item>, done: Boolean, change: (Item) -> Item = { it }): Item =
        write(ITEMS, row, doneVersion = row.value.version + 1) { change(it).copy(done = done, doneAt = if (done) now() else null, missed = it.missed.takeIf { _ -> !done }) }.value

    /**
     * Artikel auf eine Liste setzen. Wiederholbar: Dieselbe [id] oder ein Artikel, der schon offen auf der Liste steht,
     * legt nichts doppelt an.
     */
    fun createItem(
        id: String?, storeId: String, name: String, quantity: String?, note: String?, offer: String?, price: String?, categoryId: String?,
    ): Item {
        if (id != null) book.items[id]?.let { return it.value }
        find(STORES, storeId)
        val product = product(name, categoryId)
        val (newQuantity, newNote, newOffer, newPrice) = listOf(quantity, note, offer, price).map { it?.ifEmpty { null } }
        val row = onList(storeId, product.id)
            ?: return insert(ITEMS, Item(id ?: newId(), storeId, product.id, newQuantity, newNote, newOffer, newPrice).withoutLonePrice()).value
        if (row.value.done) {
            // Neuer Einkauf: Menge und Angebot vom letzten Mal gelten nicht mehr, die Notiz bleibt
            return writeDone(row, false) {
                it.copy(quantity = newQuantity, offer = newOffer, price = newPrice, note = newNote ?: it.note).withoutLonePrice()
            }
        }
        val changed = row.value.copy(
            quantity = newQuantity ?: row.value.quantity, note = newNote ?: row.value.note, offer = newOffer ?: row.value.offer,
            // Ein anderes Angebot hat seinen eigenen Preis
            price = newPrice ?: row.value.price.takeIf { newOffer == null || newOffer == row.value.offer },
            missed = null, // wieder gewünscht, auch wenn es ihn heute nicht gab
        ).withoutLonePrice()
        return if (changed == row.value) row.value else write(ITEMS, row) { changed }.value
    }

    /**
     * Menge, Notiz und Angebot mit Preis gehören zum Eintrag, die Kategorie zum Artikel. Ein neuer Name wechselt den Artikel.
     * null heißt „unverändert“, leerer Text entfernt die Angabe.
     */
    fun updateItem(
        id: String, version: Int, name: String?, quantity: String?, note: String?, offer: String?, categoryId: String?,
        missed: String? = null, price: String? = null,
    ): Item {
        val row = checked(ITEMS, id, version)
        val old = find(PRODUCTS, row.value.productId).value
        val product = product(name ?: old.name, categoryId, default = old.categoryId)
        if (product.id != row.value.productId && onList(row.value.storeId, product.id) != null) {
            throw invalid("„${product.name}“ steht schon auf dieser Liste.")
        }
        return write(ITEMS, row) {
            it.copy(
                productId = product.id,
                quantity = if (quantity == null) it.quantity else quantity.ifEmpty { null },
                note = if (note == null) it.note else note.ifEmpty { null },
                offer = if (offer == null) it.offer else offer.ifEmpty { null },
                missed = if (missed == null) it.missed else missed.ifEmpty { null },
                price = if (price == null) it.price else price.ifEmpty { null },
            ).withoutLonePrice()
        }.value
    }

    /** Abhaken oder wieder öffnen. Wurde der Haken nach [version] schon wieder geändert, gilt der neuere Stand. */
    fun setDone(id: String, version: Int, done: Boolean): Item {
        val row = find(ITEMS, id)
        return if (row.value.done != done && version >= row.doneVersion) writeDone(row, done) else row.value
    }

    fun deleteItem(id: String, version: Int) = remove(ITEMS, checked(ITEMS, id, version))
}
