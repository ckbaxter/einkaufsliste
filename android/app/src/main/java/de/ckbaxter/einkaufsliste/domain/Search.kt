package de.ckbaxter.einkaufsliste.domain

/** Ein Treffer: der Eintrag, sein Artikelname und ob der Suchbegriff im Namen bzw. in der Notiz steht. */
data class SearchHit(val item: Item, val name: String, val inName: Boolean, val inNote: Boolean)

/**
 * Sucht in den Artikelnamen und Notizen aller Läden. Gelöschte Einträge fallen weg, Groß- und Kleinschreibung spielt
 * keine Rolle. Sortiert nach Laden (Reihenfolge der Läden), dann nach Name.
 */
fun Snapshot.search(query: String): List<SearchHit> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return emptyList()
    return items.values
        .filter { it.deletedAt == null }
        .mapNotNull { item ->
            val name = products[item.productId]?.name ?: return@mapNotNull null
            val inName = name.lowercase().contains(needle)
            val inNote = item.note?.lowercase()?.contains(needle) == true
            if (inName || inNote) SearchHit(item, name, inName, inNote) else null
        }
        .sortedWith(compareBy({ stores[it.item.storeId]?.sortOrder ?: 0 }, { it.name.lowercase() }))
}
