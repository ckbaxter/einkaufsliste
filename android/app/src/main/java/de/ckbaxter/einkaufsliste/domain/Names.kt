package de.ckbaxter.einkaufsliste.domain

import java.text.Normalizer

// Rechnet wie app/einkaufsliste/names.py auf dem Server, damit Vorschläge auch offline stimmen.
// Beide Seiten prüfen dieselben Beispiele aus tests/suggestion_cases.json.

private const val MIN_PART_LENGTH = 4
private val SPACES = Regex("\\s+")
private val WORD = Regex("\\p{L}+")

fun cleanName(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC).trim().replace(SPACES, " ")

/** Schlüssel für „derselbe Artikel“: ohne Groß-/Kleinschreibung und doppelte Leerzeichen. */
fun nameKey(name: String): String = cleanName(name).lowercase()

/** Ganzes Wort vor Wortende vor Wortanfang, danach das längere Stichwort: Apfelsaft ist ein Saft, kein Apfel. */
private fun score(key: String, words: List<String>, keyword: String): Int {
    val kind = when {
        key == keyword || keyword in words -> 3
        keyword.length < MIN_PART_LENGTH -> 0
        words.any { it.endsWith(keyword) } -> 2
        words.any { it.startsWith(keyword) } -> 1
        else -> 0
    }
    return if (kind == 0) 0 else kind * 1000 + keyword.length
}

/** Kategorie mit dem am besten passenden Stichwort oder null. */
fun suggestCategory(name: String, categories: Collection<Category>): Category? {
    val key = nameKey(name)
    val words = WORD.findAll(key).map { it.value }.toList()
    return categories
        .sortedWith(compareBy({ it.parentId != null }, { it.sortOrder }, { it.id }))
        .map { c -> c to (c.keywords.maxOfOrNull { score(key, words, it) } ?: 0) }
        .filter { it.second > 0 }
        .maxByOrNull { it.second }
        ?.first
}

/** [price]: Angebotspreis wie in [Item.price], z. B. „1.49“. */
data class Entry(val name: String, val quantity: String?, val price: String? = null)

private const val UNITS =
    "g|kg|mg|ml|cl|l|liter|stk|stück|st|pck|pkg|packung|packungen|päckchen|dose|dosen|flasche|flaschen|" +
        "glas|gläser|kiste|kisten|kasten|kästen|bund|becher|beutel|tüte|tüten|rolle|rollen|x|mal"
private const val NUMBER = "\\d{1,4}(?:[.,]\\d{1,2})?"

private class Patterns(units: String) {
    val leading = Regex("^($NUMBER)\\s*(?:($units)\\s)?\\s*(\\D.*)$", RegexOption.IGNORE_CASE)
    val trailing = Regex("^(.*\\D)\\s($NUMBER)\\s*($units)$", RegexOption.IGNORE_CASE)
}

private val TYPED = Patterns(UNITS)

// Nur für geteilte Texte: Beim Eintippen rechnet die Weboberfläche genauso und kennt diese Einheiten nicht
private val RECIPE = Patterns(
    "$UNITS|el|tl|esslöffel|teelöffel|prise|prisen|msp|zehe|zehen|scheibe|scheiben|stange|stangen|zweig|zweige|" +
        "blatt|blätter|handvoll|würfel|tasse|tassen|knolle|knollen|kopf|köpfe|×",
)

/**
 * Trennt eine eingetippte Menge vom Namen: „2 Paprika“, „500 g Hack“, „Milch 1,5 l“.
 * „Milch 3,5%“ und „7up“ bleiben ganz, weil dort keine Menge gemeint ist. Ein Preis am Ende wird vorher abgetrennt.
 */
fun parseEntry(text: String): Entry {
    val (rest, price) = splitPrice(text)
    return parse(rest, TYPED).copy(price = price)
}

/** Wie [parseEntry], aber ein bekannter Name bleibt ganz, auch wenn er wie eine Menge oder ein Preis aussieht. */
fun Snapshot.readEntry(text: String): Entry =
    if (productByName(nameKey(text)) != null) Entry(cleanName(text), null) else parseEntry(text)

/** Wie [parseEntry], kennt aber auch die Einheiten aus Rezepten: „2 EL Öl“, „1 Prise Salz“. */
fun parseIngredient(text: String): Entry = parse(text, RECIPE)

private fun parse(text: String, patterns: Patterns): Entry {
    val clean = cleanName(text)
    patterns.trailing.matchEntire(clean)?.let { m ->
        val (name, number, unit) = m.destructured
        return Entry(name.trim(), quantityOf(number, unit))
    }
    patterns.leading.matchEntire(clean)?.let { m ->
        val (number, unit, name) = m.destructured
        val separated = unit.isNotEmpty() || clean.getOrNull(number.length) == ' '
        if (separated && name.first().isLetter()) return Entry(name.trim(), quantityOf(number, unit))
    }
    return Entry(clean, null)
}

private fun quantityOf(number: String, unit: String): String = when (unit.lowercase()) {
    "", "x", "×", "mal" -> "$number×"
    else -> "$number $unit"
}
