package de.ckbaxter.einkaufsliste.domain

/** Änderungen einer App-Version. [date] im Format JJJJ-MM-TT, sofern bekannt. */
data class ReleaseNotes(val version: String, val date: String?, val entries: List<String>)

/**
 * Anfang der Einträge, die scripts/android_dependency_release.py für reine Bibliotheks-Updates schreibt.
 * Versionen, die nur daraus bestehen, melden sich nach dem Update nicht mit einem Fenster.
 */
private const val TECHNICAL_PREFIX = "Technische Komponenten im Hintergrund wurden aktualisiert"

private val VERSION_HEADING = Regex("""^## \[(\d+\.\d+\.\d+)](?:\s+-\s+(\d{4}-\d{2}-\d{2}))?.*""")

/** Zerlegt Markdown-Stichpunkte in einzelne Einträge. Fortsetzungszeilen gehören zum Eintrag davor. */
fun parseEntries(text: String): List<String> {
    val entries = mutableListOf<String>()
    var open = false
    for (raw in text.lines()) {
        val line = raw.trim()
        when {
            line.isEmpty() -> open = false
            line.startsWith("- ") || line.startsWith("* ") -> {
                entries += line.drop(2).trim()
                open = true
            }
            open -> entries[entries.lastIndex] += " $line"
            else -> {
                entries += line.trimStart('#').trim()
                open = true
            }
        }
    }
    return entries.filter { it.isNotEmpty() }
}

/** Liest android/CHANGELOG.md. Einleitung und „Unreleased“ entfallen, die Reihenfolge bleibt. */
fun parseChangelog(text: String): List<ReleaseNotes> {
    val result = mutableListOf<ReleaseNotes>()
    var heading: MatchResult? = null
    val body = StringBuilder()
    fun finish() {
        heading?.let { result += ReleaseNotes(it.groupValues[1], it.groupValues[2].ifEmpty { null }, parseEntries(body.toString())) }
        body.clear()
    }
    for (line in text.lines()) {
        if (line.startsWith("## ")) {
            finish()
            heading = VERSION_HEADING.matchEntire(line.trim())
        } else {
            body.append(line).append('\n')
        }
    }
    finish()
    return result
}

/**
 * Versionen für das Fenster „Neu in Version X“: alles nach [lastSeen] bis einschließlich [installed].
 * Ist [lastSeen] unbekannt, zählt nur die installierte Version. Reine Technik-Updates entfallen.
 */
fun newSince(changelog: List<ReleaseNotes>, installed: String, lastSeen: String?): List<ReleaseNotes> =
    changelog.filter { r ->
        val isNew = if (lastSeen == null) {
            compareVersions(r.version, installed) == 0
        } else {
            compareVersions(r.version, lastSeen) > 0 && compareVersions(r.version, installed) <= 0
        }
        isNew && r.entries.any { !it.startsWith(TECHNICAL_PREFIX) }
    }

/** Überschrift einer Version, z. B. „Version 1.6.0 · 23.12.2026“. */
fun versionHeading(notes: ReleaseNotes): String =
    "Version ${notes.version}" + notes.date?.let { " · " + it.split('-').reversed().joinToString(".") }.orEmpty()

/** Zerlegt einen Eintrag an `**` in Abschnitte (Text, fett). Code-Zeichen entfallen. */
fun boldParts(entry: String): List<Pair<String, Boolean>> {
    val parts = entry.replace("`", "").split("**")
    if (parts.size % 2 == 0) return listOf(parts.joinToString("**") to false) // ohne Gegenstück: unverändert lassen
    return parts.mapIndexed { i, part -> part to (i % 2 == 1) }.filter { it.first.isNotEmpty() }
}
