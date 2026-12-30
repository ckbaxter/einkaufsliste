package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

// Was das Widget zeigt, ohne Android. Gezeichnet wird in widget/WidgetViews.kt.

/** Zuletzt im Widget des Ladens [storeId] abgehakt. [storeIds]: alle Läden, in denen der Artikel damit abgehakt wurde. */
@Serializable
data class Checked(val name: String, val storeId: String, val storeIds: List<String>)

/** Leiste unten im Widget: [done] öffnet „Rückgängig“ wieder, [others] sind offene Einträge in anderen Läden. */
data class CheckedState(val name: String, val done: List<Item>, val others: List<Item>)

/**
 * Null, wenn es nichts mehr rückgängig zu machen gibt, z. B. weil der Artikel schon wieder offen ist. Gesucht wird über
 * den Namen, denn beim Abgleich können Artikel und Einträge neue IDs vom Server bekommen.
 */
fun Snapshot.checkedState(checked: Checked?): CheckedState? {
    val product = checked?.let { productByName(nameKey(it.name)) } ?: return null
    val done = items.values.filter { it.productId == product.id && it.done && it.storeId in checked.storeIds }
    val here = done.firstOrNull { it.storeId == checked.storeId } ?: return null
    return CheckedState(product.name, done, openElsewhere(here))
}

/** Offene Einträge in Gangfolge, ohne Überschriften. Dazu die Hauptkategorie, sie bestimmt die Farbe. */
fun Snapshot.widgetRows(storeId: String, order: List<String>, today: LocalDate): List<Pair<Category, Line>> =
    sections(storeId, order, today).flatMap { section -> section.rows.map { section.category to it } }

/**
 * Zeile unter dem Ladennamen, z. B. „7 offen · Stand 16:12“ oder „offline · Stand 14:05 · 2 warten“. Anders als in der
 * App ohne „evtl. veraltet“, denn im Hintergrund wird nur jede halbe Stunde abgeglichen.
 */
fun widgetStatus(open: Int, syncedAt: Long?, waiting: Int, offline: Boolean, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    listOfNotNull(
        if (offline) "offline" else "$open offen",
        syncedAt?.let { "Stand ${shortTime(it, now, zone)}" },
        "$waiting warten".takeIf { waiting > 0 },
    ).joinToString(" · ")

/** Farbe [hex] mit dem Anteil [share] über dem Grund [base] (ARGB), wie tintOf in der App. */
fun blend(hex: String, base: Int, share: Float): Int {
    val color = hex.removePrefix("#").toIntOrNull(16) ?: 0x808080
    fun channel(shift: Int): Int {
        val top = color shr shift and 0xFF
        val below = base shr shift and 0xFF
        return Math.round(top * share + below * (1 - share)) shl shift
    }
    return 0xFF shl 24 or channel(16) or channel(8) or channel(0)
}
