package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.Serializable

// Datensätze wie in docs/api.md. Unbekannte Felder ignoriert der Json-Parser.

interface Record {
    val id: String
    val deletedAt: String?
}

/**
 * Ein Laden mit seiner Liste. [categoryOrder] ist die gemeinsame Gangfolge (Hauptkategorien), [logo] die Prüfsumme des
 * Logos und [website] die Webseite, von der es kommt (null bei einem eigenen Bild).
 */
@Serializable
data class Store(
    override val id: String,
    val name: String,
    val color: String,
    val sortOrder: Int = 0,
    val categoryOrder: List<String> = emptyList(),
    val website: String? = null,
    val logo: String? = null,
    val version: Int = 1,
    override val deletedAt: String? = null,
) : Record

@Serializable
data class Category(
    override val id: String,
    val name: String,
    val icon: String,
    val color: String,
    val parentId: String? = null,
    val sortOrder: Int = 0,
    val keywords: List<String> = emptyList(),
    val fallback: Boolean = false,
    val version: Int = 1,
    override val deletedAt: String? = null,
) : Record

/** Ein Artikel an sich, z. B. Butter. Die Kategorie gilt in allen Läden. */
@Serializable
data class Product(
    override val id: String,
    val name: String,
    val categoryId: String,
    val version: Int = 1,
    override val deletedAt: String? = null,
) : Record

/** Ein Artikel auf der Liste eines Ladens. [offer]: Angebot in diesem Laden, siehe [offerState]. [price]: Angebotspreis in Euro, z. B. „1.49“, nur mit Angebot. [missed]: Tag, an dem es ihn nicht gab, siehe [missedToday]. */
@Serializable
data class Item(
    override val id: String,
    val storeId: String,
    val productId: String,
    val quantity: String? = null,
    val note: String? = null,
    val offer: String? = null,
    val price: String? = null,
    val missed: String? = null,
    val done: Boolean = false,
    val doneAt: String? = null,
    val version: Int = 1,
    val updatedAt: String = "",
    override val deletedAt: String? = null,
) : Record

@Serializable
data class SyncResponse(
    val cursor: Long,
    val epoch: String,
    val stores: List<Store> = emptyList(),
    val categories: List<Category> = emptyList(),
    val products: List<Product> = emptyList(),
    val items: List<Item> = emptyList(),
)

/**
 * Erhöhen, wenn ein Datensatz ein neues Feld bekommt. Eine ältere App hat das Feld beim Abgleich verworfen, und der
 * Server schickt unveränderte Datensätze nicht noch einmal. Deshalb holt die neue App dann einmal alles.
 * 1: Logo und Webseite der Läden. 2: Angebote. 3: „heute nicht bekommen“. 4: Angebotspreis.
 */
const val SNAPSHOT_FORMAT = 4

/**
 * Kopie des Server-Stands auf dem Gerät. [syncedAt]: letzter erfolgreicher Abgleich in Millisekunden, [format]: siehe
 * [SNAPSHOT_FORMAT], fehlt in Ständen aus älteren Versionen.
 */
@Serializable
data class Snapshot(
    val cursor: Long = 0,
    val epoch: String? = null,
    val syncedAt: Long? = null,
    val stores: Map<String, Store> = emptyMap(),
    val categories: Map<String, Category> = emptyMap(),
    val products: Map<String, Product> = emptyMap(),
    val items: Map<String, Item> = emptyMap(),
    val format: Int = 0,
) {
    /** Den Stand hat eine App-Version geschrieben, die noch nicht alle Felder kannte. */
    val outdated: Boolean get() = format != SNAPSHOT_FORMAT

    fun merge(r: SyncResponse, now: Long) = Snapshot(
        cursor = r.cursor,
        epoch = r.epoch,
        syncedAt = now,
        stores = stores.merged(r.stores),
        categories = categories.merged(r.categories),
        products = products.merged(r.products),
        items = items.merged(r.items),
        format = SNAPSHOT_FORMAT,
    )

    private fun <T : Record> Map<String, T>.merged(changes: List<T>): Map<String, T> {
        if (changes.isEmpty()) return this
        val gone = changes.filter { it.deletedAt != null }.map { it.id }.toSet()
        return this - gone + changes.filter { it.deletedAt == null }.associateBy { it.id }
    }
}
