package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.Serializable

/** Zeile aus einem geteilten Text. [chosen]: vom Nutzer an- oder abgewählt, null = Vorauswahl der App. */
@Serializable
data class SharedLine(val name: String, val quantity: String? = null, val note: String? = null, val chosen: Boolean? = null)

private const val MAX_TEXT = 20_000
private const val MAX_LINES = 100
private const val MAX_PLAIN_NAME = 40 // länger ist ohne Menge eher ein Satz als ein Artikel

private val BULLETS = Regex("^(?:(?:[-–—•·*▪◦‣○☐☑✓✔✅]|\\[[ xX]?])\\s*)+")
private val NUMBERING = Regex("^\\d{1,2}[.)]\\s+")
private val ABOUT = Regex("^(?:ca\\.?|circa|etwa)\\s+", RegexOption.IGNORE_CASE)
private val RANGE = Regex("^\\d+(?:[.,]\\d+)?\\s*(?:-|–|bis)\\s*(?=\\d)")
private val FRACTION = Regex("^(?:(\\d+)\\s*)?([½¼¾⅓⅔])\\s*")
private val SLASH_FRACTION = Regex("^(?:(\\d+)\\s+)?(1/2|1/4|3/4|1/3|2/3)(?!\\d)")
private val SLASHES = mapOf("1/2" to "½", "1/4" to "¼", "3/4" to "¾", "1/3" to "⅓", "2/3" to "⅔")
private val DECIMALS = mapOf("½" to "5", "¼" to "25", "¾" to "75", "⅓" to "33", "⅔" to "67")
private val IN_BRACKETS = Regex("^(.+?)\\s*\\(([^()]*)\\)$")
private val NOT_FOR_SALE = Regex("^(?:portion|person|minute|min\\b|stunde|std\\b|grad\\b|kcal\\b).*", RegexOption.IGNORE_CASE)
private val END = charArrayOf(' ', ',', ';', ':', '-', '–', '*')

/**
 * Liest Artikel aus einem geteilten Text, z. B. den Zutaten eines Rezepts: eine Zeile je Artikel, eine einzelne Zeile
 * wird an den Kommas getrennt. Links und Überschriften („Zutaten:“) fallen weg.
 */
fun sharedLines(text: String): List<SharedLine> {
    val lines = text.take(MAX_TEXT).lines().map { it.trim() }.filter { it.isNotEmpty() }
    return (lines.singleOrNull()?.split(", ", "; ") ?: lines)
        .mapNotNull(::sharedLine)
        .distinctBy { nameKey(it.name) }
        .take(MAX_LINES)
}

private fun sharedLine(raw: String): SharedLine? {
    if ("://" in raw || raw.startsWith("www.") || raw.endsWith(":")) return null
    val text = cleanName(raw).replace(BULLETS, "").replace(NUMBERING, "").replace(ABOUT, "").replace(RANGE, "")
        .replace(SLASH_FRACTION) { it.groupValues[1] + SLASHES.getValue(it.groupValues[2]) }
        .replace(FRACTION) { "${it.groupValues[1].ifEmpty { "0" }},${DECIMALS.getValue(it.groupValues[2])} " }

    val (body, inBrackets) = IN_BRACKETS.matchEntire(text)?.destructured?.let { (a, b) -> a to b.trim() } ?: (text to "")
    var entry = parseIngredient(body)
    var note = inBrackets
    if (entry.quantity == null && note.isNotEmpty()) {
        // „Spaghetti (400 g)“: In der Klammer steht die Menge
        parseIngredient("$body $note").takeIf { it.quantity != null && nameKey(it.name) == nameKey(body) }?.let {
            entry = it
            note = ""
        }
    }
    if (entry.quantity != null && NOT_FOR_SALE.matches(entry.name)) entry = Entry(body, null)
    // „Zwiebeln, fein gehackt“: Das hinter dem Komma gehört nicht zum Artikel
    val name = entry.name.substringBefore(", ")
    note = listOf(entry.name.substringAfter(", ", ""), note).filter { it.isNotBlank() }.joinToString(", ")
    val clean = name.trimEnd(*END).take(80).trim()
    if (clean.none { it.isLetter() }) return null
    return SharedLine(clean, entry.quantity, note.take(200).trim().ifEmpty { null })
}

/**
 * Die offenen Artikel als Text zum Teilen, in Gangfolge. [sharedLines] liest ihn wieder ein: Die Überschrift fällt dort
 * wegen des Doppelpunkts weg, die Menge steht in Klammern.
 */
fun List<Section>.asText(storeName: String): String = flatMap { it.rows }.joinToString("\n", "Einkaufsliste $storeName:\n\n") { row ->
    "• ${row.product.name}" + row.item.quantity?.let { " ($it)" }.orEmpty()
}

/** Der Artikel steht in diesem Laden schon offen auf der Liste. */
fun Snapshot.isOpen(name: String, storeId: String): Boolean {
    val product = productByName(nameKey(name)) ?: return false
    return items.values.any { it.storeId == storeId && it.productId == product.id && !it.done }
}

/**
 * Welche Zeilen ausgewählt sind. Ohne Zutun des Nutzers: was eine Menge hat oder als Artikel bekannt ist und noch nicht
 * auf der Liste steht. Hat keine Zeile eine Menge, ist es eine einfache Liste, dann zählt jede kurze Zeile.
 */
fun Snapshot.chosen(lines: List<SharedLine>, storeId: String): List<Boolean> {
    val plain = lines.none { it.quantity != null }
    return lines.map { line ->
        line.chosen ?: when {
            isOpen(line.name, storeId) -> false
            line.quantity != null || productByName(nameKey(line.name)) != null -> true
            else -> plain && line.name.length <= MAX_PLAIN_NAME
        }
    }
}
