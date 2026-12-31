package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Noch nicht vom Server bestätigte Änderung. Alle Arten dürfen mehrfach gesendet werden, ohne Schaden anzurichten
 * (siehe docs/api.md), denn nach einem Verbindungsabbruch ist offen, ob die Änderung schon angekommen war.
 */
@Serializable
sealed interface Op {
    val itemId: String

    /** Artikel auf eine Liste setzen oder einen abgehakten wieder öffnen. */
    @Serializable
    @SerialName("add")
    data class Add(
        override val itemId: String,
        val storeId: String,
        val name: String,
        val quantity: String? = null,
        val categoryId: String? = null,
        val note: String? = null,
        val offer: String? = null,
        val price: String? = null,
    ) : Op

    @Serializable
    @SerialName("done")
    data class SetDone(override val itemId: String, val version: Int, val done: Boolean, val at: String) : Op

    /** Eintrag ändern. null heißt „unverändert“, leerer Text entfernt die Angabe. [before]: Stand vor der Änderung. */
    @Serializable
    @SerialName("edit")
    data class Edit(
        override val itemId: String,
        val version: Int,
        val before: Item,
        val name: String? = null,
        val quantity: String? = null,
        val note: String? = null,
        val categoryId: String? = null,
        val offer: String? = null,
        val missed: String? = null,
        val price: String? = null,
    ) : Op

    @Serializable
    @SerialName("remove")
    data class Remove(override val itemId: String, val version: Int) : Op

    /**
     * Eintrag auf die Liste eines anderen Ladens setzen und hier wegnehmen. Eine einzige Änderung, damit der Artikel
     * hier stehen bleibt, wenn der Server ihn dort nicht annimmt. [newItemId]: ID des Eintrags im anderen Laden.
     */
    @Serializable
    @SerialName("move")
    data class Move(
        override val itemId: String,
        val version: Int,
        val newItemId: String,
        val storeId: String,
        val name: String,
        val quantity: String? = null,
        val note: String? = null,
        val categoryId: String? = null,
        val offer: String? = null,
        val price: String? = null,
    ) : Op {
        val add get() = Add(newItemId, storeId, name, quantity, categoryId, note, offer, price)
    }
}

fun Op.withItemId(id: String): Op = when (this) {
    is Op.Add -> copy(itemId = id)
    is Op.SetDone -> copy(itemId = id)
    is Op.Edit -> copy(itemId = id)
    is Op.Remove -> copy(itemId = id)
    is Op.Move -> copy(itemId = id)
}

/** Der Stand, den der Nutzer sieht: Kopie des Servers mit den wartenden Änderungen darüber. */
fun Snapshot.applyOps(ops: List<Op>): Snapshot = ops.fold(this) { state, op -> state.apply(op) }

private fun Snapshot.apply(op: Op): Snapshot = when (op) {
    is Op.Add -> add(op)
    is Op.SetDone -> change(op.itemId) { it.copy(done = op.done, doneAt = op.at.takeIf { op.done }, missed = it.missed.takeIf { _ -> !op.done }) }
    is Op.Remove -> copy(items = items - op.itemId)
    is Op.Edit -> edit(op)
    is Op.Move -> if (op.storeId in stores) copy(items = items - op.itemId).add(op.add) else this
}

private fun Snapshot.change(itemId: String, block: (Item) -> Item): Snapshot {
    val item = items[itemId] ?: return this
    return copy(items = items + (itemId to block(item)))
}

private fun Snapshot.add(op: Op.Add): Snapshot {
    if (op.storeId !in stores || op.itemId in items) return this
    val (state, product) = withProduct(op.name, op.categoryId, fallbackCategory = null) ?: return this
    val existing = state.items.values.firstOrNull { it.storeId == op.storeId && it.productId == product.id }
    // Wie am Server: Ein abgehakter Artikel beginnt ohne Menge und Angebot vom letzten Mal
    val item = existing?.copy(
        done = false, doneAt = null, missed = null, note = op.note ?: existing.note,
        quantity = op.quantity ?: existing.quantity.takeIf { !existing.done },
        offer = op.offer ?: existing.offer.takeIf { !existing.done },
        // Ein anderes Angebot hat seinen eigenen Preis
        price = op.price ?: existing.price.takeIf { !existing.done && (op.offer ?: existing.offer) == existing.offer },
    ) ?: Item(op.itemId, op.storeId, product.id, op.quantity, op.note, op.offer, op.price, version = 0)
    return state.copy(items = state.items + (item.id to item.withoutLonePrice()))
}

/** Ein Preis gehört immer zu einem Angebot. */
fun Item.withoutLonePrice(): Item = if (offer == null && price != null) copy(price = null) else this

private fun Snapshot.edit(op: Op.Edit): Snapshot {
    val item = items[op.itemId] ?: return this
    val old = products[item.productId] ?: return this
    val (state, product) = withProduct(op.name ?: old.name, op.categoryId, old.categoryId) ?: return this
    val taken = state.items.values.any { it.id != item.id && it.storeId == item.storeId && it.productId == product.id }
    return state.change(op.itemId) {
        it.copy(
            productId = if (taken) it.productId else product.id,
            quantity = if (op.quantity == null) it.quantity else op.quantity.ifBlank { null },
            note = if (op.note == null) it.note else op.note.ifBlank { null },
            offer = if (op.offer == null) it.offer else op.offer.ifBlank { null },
            missed = if (op.missed == null) it.missed else op.missed.ifBlank { null },
            price = if (op.price == null) it.price else op.price.ifBlank { null },
        ).withoutLonePrice()
    }
}

/** Artikel zum Namen, bei Bedarf vorläufig angelegt (der Server vergibt später die echte ID). */
private fun Snapshot.withProduct(name: String, categoryId: String?, fallbackCategory: String?): Pair<Snapshot, Product>? {
    val key = nameKey(name)
    val known = productByName(key)
    val product = known?.copy(categoryId = categoryId ?: known.categoryId)
        ?: Product(
            id = "neu:$key",
            name = cleanName(name),
            categoryId = categoryId ?: suggestCategory(name, categories.values)?.id ?: fallbackCategory
                ?: categories.values.firstOrNull { it.fallback }?.id ?: return null,
        )
    return copy(products = products + (product.id to product)) to product
}

fun Snapshot.productByName(key: String): Product? = products.values.firstOrNull { nameKey(it.name) == key }

/** Was nach einer Ablehnung mit version_conflict zu tun ist. */
enum class Conflict { ALREADY_DONE, RETRY, GIVE_UP }

/**
 * Eine Bearbeitung trifft auf einen neueren Stand. Hat jemand andere Angaben geändert, lässt sie sich auf dem neuen
 * Stand wiederholen. Wurde dieselbe Angabe anders geändert, gewinnt der Server.
 */
fun resolveEdit(op: Op.Edit, current: Item): Conflict {
    fun wanted(new: String?, old: String?) = if (new == null) old else new.ifBlank { null }
    val quantity = wanted(op.quantity, op.before.quantity)
    val note = wanted(op.note, op.before.note)
    val offer = wanted(op.offer, op.before.offer)
    val missed = wanted(op.missed, op.before.missed)
    val price = wanted(op.price, op.before.price)
    val clash = (op.quantity != null && current.quantity != op.before.quantity && current.quantity != quantity) ||
        (op.note != null && current.note != op.before.note && current.note != note) ||
        (op.offer != null && current.offer != op.before.offer && current.offer != offer) ||
        (op.missed != null && current.missed != op.before.missed && current.missed != missed) ||
        (op.price != null && current.price != op.before.price && current.price != price) ||
        (op.name != null && current.productId != op.before.productId)
    val onlyText = op.name == null && op.categoryId == null
    val done = (op.quantity == null || current.quantity == quantity) && (op.note == null || current.note == note) &&
        (op.offer == null || current.offer == offer) && (op.missed == null || current.missed == missed) &&
        (op.price == null || current.price == price)
    return when {
        onlyText && done -> Conflict.ALREADY_DONE
        clash -> Conflict.GIVE_UP
        else -> Conflict.RETRY
    }
}
