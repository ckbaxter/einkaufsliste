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

/** Ein Artikel auf der Liste eines Ladens. */
@Serializable
data class Item(
    override val id: String,
    val storeId: String,
    val productId: String,
    val quantity: String? = null,
    val note: String? = null,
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

/** Kopie des Server-Stands auf dem Gerät. [syncedAt]: letzter erfolgreicher Abgleich in Millisekunden. */
@Serializable
data class Snapshot(
    val cursor: Long = 0,
    val epoch: String? = null,
    val syncedAt: Long? = null,
    val stores: Map<String, Store> = emptyMap(),
    val categories: Map<String, Category> = emptyMap(),
    val products: Map<String, Product> = emptyMap(),
    val items: Map<String, Item> = emptyMap(),
) {
    fun merge(r: SyncResponse, now: Long) = Snapshot(
        cursor = r.cursor,
        epoch = r.epoch,
        syncedAt = now,
        stores = stores.merged(r.stores),
        categories = categories.merged(r.categories),
        products = products.merged(r.products),
        items = items.merged(r.items),
    )

    private fun <T : Record> Map<String, T>.merged(changes: List<T>): Map<String, T> {
        if (changes.isEmpty()) return this
        val gone = changes.filter { it.deletedAt != null }.map { it.id }.toSet()
        return this - gone + changes.filter { it.deletedAt == null }.associateBy { it.id }
    }
}
