package de.ckbaxter.einkaufsliste.domain

import java.time.LocalDate

// „Gibt’s heute nicht“: Gespeichert wird der Tag, z. B. „2026-12-30“. Bis zu dessen Ende steht der Artikel unten in der
// Liste, danach wieder an seinem Platz. Das rechnet jedes Gerät selbst aus, auch offline.

/** Heute gab es den Artikel nicht. Ein späterer Tag kommt von einem Handy, dessen Uhr vorgeht. */
fun missedToday(missed: String?, today: LocalDate): Boolean = missed?.let(::parseDay)?.let { it >= today } == true

/** Zusatz am offenen Artikel, null ohne Angabe. */
fun missedLabel(missed: String?, today: LocalDate): String? {
    val day = missed?.let(::parseDay) ?: return null
    return when {
        day >= today -> "heute"
        day == today.minusDays(1) -> "gestern"
        else -> "am ${day.short}"
    } + " nicht bekommen"
}

/** Offene Artikel eines Ladens, die es heute nicht gab, alphabetisch. */
fun Snapshot.missedRows(storeId: String, today: LocalDate): List<Line> = items.values
    .filter { it.storeId == storeId && !it.done && missedToday(it.missed, today) }
    .mapNotNull(::row).sortedBy { nameKey(it.product.name) }
