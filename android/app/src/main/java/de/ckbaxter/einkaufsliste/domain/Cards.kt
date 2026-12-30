package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.Serializable

/** Kundenkarte eines Ladens: entweder eine App ([app] ist ihre Kennung) oder ein Bild ([image] ist der Dateiname). */
@Serializable
data class CustomerCard(val app: String? = null, val image: String? = null)

private val WORDS = Regex("[\\p{L}\\d]+")

private fun words(text: String) = WORDS.findAll(nameKey(text)).map { it.value }.toSet()

/** Vorschlag für die App eines Ladens: Ihr Name enthält alle Wörter des Ladens. Bei mehreren gewinnt der kürzeste. */
fun <T> suggestApp(storeName: String, apps: List<T>, label: (T) -> String): T? {
    val wanted = words(storeName)
    if (wanted.isEmpty()) return null
    return apps.filter { words(label(it)).containsAll(wanted) }.minByOrNull { label(it).length }
}
