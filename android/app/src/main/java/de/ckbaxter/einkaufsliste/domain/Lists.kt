package de.ckbaxter.einkaufsliste.domain

import java.text.Collator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.time.format.DateTimeFormatter

/** Eintrag mit seinem Artikel, seiner Kategorie und den anderen Läden, in denen er noch offen ist. */
data class Line(val item: Item, val product: Product, val category: Category, val alsoIn: List<Item>)

data class Section(val category: Category, val rows: List<Line>) {
    /** Schlüssel der Überschrift in der angezeigten Liste. Die Zeilen haben die ID ihres Eintrags. */
    val key get() = "k-${category.id}"
}

/** Hauptkategorien in Gangfolge: erst die sortierten, dann der Rest wie vorgegeben, „Sonstiges“ immer zuletzt. */
fun walkOrder(categories: Collection<Category>, order: List<String>): List<Category> {
    val rank = order.withIndex().associate { it.value to it.index }
    return categories.filter { it.parentId == null }
        .sortedWith(compareBy({ it.fallback }, { rank[it.id] ?: Int.MAX_VALUE }, { it.sortOrder }, { it.name }))
}

private val GERMAN_NAMES = Comparator<Category> { a, b -> Collator.getInstance(Locale.GERMAN).compare(a.name, b.name) }

/** Hauptkategorien für Einstellungen → Kategorien und die Auswahl am Artikel: alphabetisch, „Sonstiges“ bleibt unten. Hat mit der Gangfolge nichts zu tun. */
fun alphabeticalMains(categories: Collection<Category>): List<Category> =
    categories.filter { it.parentId == null }.sortedWith(compareBy<Category> { it.fallback }.then(GERMAN_NAMES))

/** Unterkategorien einer Hauptkategorie, alphabetisch. */
fun alphabeticalSubs(categories: Collection<Category>, parentId: String): List<Category> =
    categories.filter { it.parentId == parentId }.sortedWith(GERMAN_NAMES)

fun Snapshot.storeList(): List<Store> = stores.values.sortedWith(compareBy({ it.sortOrder }, { it.name.lowercase() }))

/** Läden für das lange Drücken auf das App-Symbol: die zuletzt genutzten, dann die übrigen in ihrer Reihenfolge. */
fun Snapshot.quickStores(recent: List<String>, limit: Int = 3): List<Store> =
    (recent.mapNotNull { stores[it] } + storeList()).distinctBy { it.id }.take(limit)

fun Snapshot.mainCategory(category: Category): Category = category.parentId?.let { categories[it] } ?: category

fun Snapshot.row(item: Item): Line? {
    val product = products[item.productId] ?: return null
    val category = categories[product.categoryId] ?: categories.values.firstOrNull { it.fallback } ?: return null
    return Line(item, product, category, openElsewhere(item))
}

/** Offene Einträge desselben Artikels in anderen Läden, in der Reihenfolge der Läden. */
fun Snapshot.openElsewhere(item: Item): List<Item> = items.values
    .filter { it.productId == item.productId && it.storeId != item.storeId && !it.done && it.storeId in stores }
    .sortedWith(compareBy({ stores[it.storeId]?.sortOrder }, { stores[it.storeId]?.name }))

/** Mit [today] zählt nicht mit, was es heute nicht gab. */
fun Snapshot.openCount(storeId: String, today: LocalDate? = null): Int =
    items.values.count { it.storeId == storeId && !it.done && (today == null || !missedToday(it.missed, today)) }

/** Wohin ein eingetippter Artikel kommt: neu auf die Listen von [add], auf denen von [present] steht er schon. */
data class Placement(val add: List<Store>, val present: List<Store>)

/**
 * Mit einer Menge wird auch gesetzt, was schon auf der Liste steht: So lässt sie sich nachtragen. Ein Angebot gilt nur
 * im Laden [offerIn] und lässt sich dort genauso nachtragen. Gab es den Artikel nicht, kommt er wieder nach oben.
 */
fun Snapshot.place(name: String, quantity: String?, storeIds: List<String>, offerIn: String? = null): Placement {
    val product = productByName(nameKey(name))
    val (present, add) = storeIds.distinct().mapNotNull { stores[it] }.partition { store ->
        quantity == null && store.id != offerIn && product != null && items.values.any { it.storeId == store.id && it.productId == product.id && !it.done && it.missed == null }
    }
    return Placement(add, present)
}

/** Offene Einträge eines Ladens, nach Hauptkategorie gruppiert und in Gangfolge. Was es heute nicht gab, fehlt, siehe [missedRows]. */
fun Snapshot.sections(storeId: String, order: List<String>, today: LocalDate): List<Section> {
    val rows = items.values.filter { it.storeId == storeId && !it.done && !missedToday(it.missed, today) }.mapNotNull(::row)
        .groupBy { mainCategory(it.category).id }
    return walkOrder(categories.values, order).mapNotNull { main ->
        rows[main.id]?.let { list ->
            Section(main, list.sortedWith(compareBy({ it.category.parentId != null }, { it.category.sortOrder }, { nameKey(it.product.name) })))
        }
    }
}

/** Schlüssel der offenen Artikel samt Überschriften, in der Reihenfolge der Anzeige. */
fun List<Section>.keys(): List<String> = flatMap { section -> listOf(section.key) + section.rows.map { it.item.id } }

/**
 * Wohin die Liste nach einer Änderung scrollt, null heißt: bleibt stehen. Ohne das hielte sie die oberste sichtbare
 * Zeile [top] fest, und was darüber dazukommt, bliebe verborgen.
 * Steht die Liste ganz oben ([atTop]), bleibt sie dort. Sonst geht es nur nach oben, zum gerade eingetragenen
 * Eintrag [added], mit der Zeile davor am oberen Rand.
 */
fun scrollTarget(keys: List<String>, top: String?, atTop: Boolean, added: String?): Int? {
    if (atTop) return 0
    val row = keys.indexOf(added)
    val first = keys.indexOf(top).takeIf { it >= 0 } ?: keys.size // „Zuletzt abgehakt“ steht unter allen offenen
    return if (row in 0..first) (row - 1).coerceAtLeast(0) else null
}

/** Offene Einträge für die Übersicht: erst, was gerade im Angebot ist, dann der Rest. */
fun List<Line>.offersFirst(today: LocalDate): Pair<List<Line>, List<Line>> =
    partition { offerState(it.item.offer, today).let { state -> state == OfferState.NOW || state == OfferState.OPEN } }

/** Zuletzt abgehakte zuerst. */
fun Snapshot.recentlyDone(storeId: String): List<Line> = items.values
    .filter { it.storeId == storeId && it.done }
    .sortedByDescending { it.doneAt.orEmpty() }
    .mapNotNull(::row)

/** Bekannte Artikel zur Eingabe: erst passende Wortanfänge, dann Treffer mitten im Wort. */
fun Snapshot.matchProducts(text: String, limit: Int = 6): List<Product> {
    val key = nameKey(text)
    if (key.isEmpty()) return emptyList()
    fun rank(p: Product): Int {
        val name = nameKey(p.name)
        return when {
            name == key -> 0
            name.startsWith(key) -> 1
            " $key" in name -> 2
            key in name -> 3
            else -> 4
        }
    }
    return products.values.map { it to rank(it) }.filter { it.second < 4 }
        .sortedWith(compareBy({ it.second }, { nameKey(it.first.name) }))
        .take(limit).map { it.first }
}

/** Vorschläge zur Eingabe: erst zum ganzen Text, sonst zum Namen ohne Menge und Preis. */
fun Snapshot.findProducts(text: String, entry: Entry, limit: Int): List<Product> =
    matchProducts(text, limit).ifEmpty { matchProducts(entry.name, limit) }

// ---------- Aktualität ----------

const val STALE_AFTER_MILLIS = 10 * 60_000L

enum class Connection { CONNECTING, ONLINE, OFFLINE }

data class Freshness(val connection: Connection, val stale: Boolean, val text: String)

/** Zeile unter der Überschrift, z. B. „offline · Stand 14:05 · 2 Änderungen warten · evtl. veraltet“. */
fun freshness(connection: Connection, syncedAt: Long?, waiting: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Freshness {
    val stale = syncedAt == null || now - syncedAt > STALE_AFTER_MILLIS
    val state = when (connection) {
        Connection.ONLINE -> "synchron"
        Connection.OFFLINE -> "offline"
        Connection.CONNECTING -> "verbindet …"
    }
    val text = listOfNotNull(
        state,
        syncedAt?.let { "Stand ${shortTime(it, now, zone)}" },
        when (waiting) {
            0 -> null
            1 -> "1 Änderung wartet"
            else -> "$waiting Änderungen warten"
        },
        "evtl. veraltet".takeIf { stale && syncedAt != null && connection != Connection.CONNECTING },
    ).joinToString(" · ")
    return Freshness(connection, stale, text)
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_CLOCK = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
private val FULL = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

/** „16:12“, „gestern 16:12“ oder „20.12. 16:12“. */
fun shortTime(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val then = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (then.toLocalDate()) {
        today -> then.format(CLOCK)
        today.minusDays(1) -> "gestern ${then.format(CLOCK)}"
        else -> then.format(DAY_CLOCK)
    }
}

/** Zeitstempel des Servers für die Anzeige, null wenn er unlesbar ist. */
fun shortTime(iso: String?, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? =
    iso?.let { runCatching { shortTime(Instant.parse(it).toEpochMilli(), now, zone) }.getOrNull() }

/** „gerade eben“, „vor 5 Min.“, „heute 14:05“ oder „20.12.2026 14:05“. */
fun syncedLabel(atMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val minutes = (nowMillis - atMillis).coerceAtLeast(0) / 60_000
    val at = Instant.ofEpochMilli(atMillis).atZone(zone)
    return when {
        minutes < 1 -> "gerade eben"
        minutes < 60 -> "vor $minutes Min."
        at.toLocalDate() == Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate() -> "heute ${at.format(CLOCK)}"
        else -> at.format(FULL)
    }
}

/** Ob auf dieser Farbe weiße Schrift besser lesbar ist als schwarze (Leuchtdichte nach WCAG). */
fun whiteTextOn(hex: String): Boolean {
    fun channel(start: Int): Double {
        val c = hex.substring(start, start + 2).toInt(16) / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    val lum = 0.2126 * channel(1) + 0.7152 * channel(3) + 0.0722 * channel(5)
    return 1.05 / (lum + 0.05) >= 4.0
}

/** Läden alphabetisch, Groß- und Kleinschreibung zählt nicht: dm steht vor Edeka. */
fun List<Store>.byName(): List<Store> = sortedWith(compareBy(Collator.getInstance(Locale.GERMAN)) { it.name })

/**
 * Verteilt Felder mit den Breiten [widths] auf Zeilen. Passt das nächste nicht mehr, rückt das erste spätere nach, das
 * die Zeile noch füllt. Sonst bleibt die Reihenfolge. Ergebnis: je Zeile die Stellen in [widths].
 */
fun fillRows(widths: List<Int>, available: Int, gap: Int): List<List<Int>> {
    val left = widths.indices.toMutableList()
    val rows = mutableListOf<List<Int>>()
    while (left.isNotEmpty()) {
        val row = mutableListOf(left.removeAt(0)) // auch wenn es allein zu breit ist
        var used = widths[row[0]]
        val rest = left.iterator()
        while (rest.hasNext()) {
            val i = rest.next()
            if (used + gap + widths[i] > available) continue
            used += gap + widths[i]
            row += i
            rest.remove()
        }
        rows += row
    }
    return rows
}
