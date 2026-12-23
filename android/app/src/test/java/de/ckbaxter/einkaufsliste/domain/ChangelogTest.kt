package de.ckbaxter.einkaufsliste.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChangelogTest {

    private val technical = "Technische Komponenten im Hintergrund wurden aktualisiert (okhttp 5.5.0 → 5.5.1)."
    private val text = """
        # Änderungen

        Einleitung mit `## [Unreleased]` im Text.

        ## [Unreleased]

        - Noch nicht veröffentlicht

        ## [1.2.1] - 2026-12-21

        - $technical

        ## [1.2.0] - 2026-12-20

        - Erstens
          geht weiter
        - Zweitens

        ## [1.1.0]
        - Alt
    """.trimIndent()
    private val log = parseChangelog(text)

    private fun versions(installed: String, seen: String?) = newSince(log, installed, seen).map { it.version }

    @Test
    fun abschnitteLesen() {
        assertEquals(
            listOf(
                ReleaseNotes("1.2.1", "2026-12-21", listOf(technical)),
                ReleaseNotes("1.2.0", "2026-12-20", listOf("Erstens geht weiter", "Zweitens")),
                ReleaseNotes("1.1.0", null, listOf("Alt")),
            ),
            log,
        )
        assertEquals("Version 1.2.0 · 20.12.2026", versionHeading(log[1]))
        assertEquals("Version 1.1.0", versionHeading(log[2]))
    }

    @Test
    fun releaseTextVonGithub() {
        assertEquals(listOf("Eins", "Zwei"), parseEntries("- Eins\r\n- Zwei\r\n"))
        assertEquals(emptyList<String>(), parseEntries(""))
    }

    @Test
    fun neuesSeitDerZuletztGesehenenVersion() {
        assertEquals(listOf("1.2.0", "1.1.0"), versions("1.2.1", "1.0.0"))
        assertEquals(listOf("1.2.0"), versions("1.2.0", "1.1.0"))
        assertEquals(listOf("1.2.0"), versions("1.2.0", null))
    }

    @Test
    fun keinFensterOhneNeuerungen() {
        assertTrue(versions("1.2.1", "1.2.0").isEmpty()) // nur Technik
        assertTrue(versions("1.2.0", "1.2.0").isEmpty())
        assertTrue(versions("1.1.0", "1.2.0").isEmpty()) // ältere Version installiert
        assertTrue(versions("0.1.0-dev", null).isEmpty())
    }

    @Test
    fun fettUndCode() {
        assertEquals(listOf("Wichtig:" to true, " in .env" to false), boldParts("**Wichtig:** in `.env`"))
        assertEquals(listOf("2 ** 3" to false), boldParts("2 ** 3"))
    }

    /** Das echte Changelog muss sich lesen lassen, sonst bleiben die Fenster leer. */
    @Test
    fun echtesChangelog() {
        val real = parseChangelog(File("../CHANGELOG.md").readText())
        assertTrue(real.size > 5)
        assertTrue(real.all { it.date != null && it.entries.isNotEmpty() })
    }
}
