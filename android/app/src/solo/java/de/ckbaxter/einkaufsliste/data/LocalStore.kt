package de.ckbaxter.einkaufsliste.data

import de.ckbaxter.einkaufsliste.domain.Category
import de.ckbaxter.einkaufsliste.domain.Item
import de.ckbaxter.einkaufsliste.domain.Product
import de.ckbaxter.einkaufsliste.domain.Store
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Ein Datensatz mit den Angaben für den Abgleich. [seq]: Nummer der letzten Änderung. [doneVersion]: Version, in der
 * ein Eintrag zuletzt ab- oder wieder angehakt wurde.
 */
@Serializable
data class Row<T>(val value: T, val seq: Long, val updatedAt: String, val doneVersion: Int = 1)

/** Alle Daten von „Einkaufsliste Solo“, aufgebaut wie die Datenbank des Servers. Gelöschtes bleibt als Markierung. */
@Serializable
data class Book(
    val epoch: String, // ohne Vorgabe: Eine Datei ohne diese Angabe gilt als beschädigt und nicht als leer
    val seq: Long,
    val stores: Map<String, Row<Store>> = emptyMap(),
    val categories: Map<String, Row<Category>> = emptyMap(),
    val products: Map<String, Row<Product>> = emptyMap(),
    val items: Map<String, Row<Item>> = emptyMap(),
)

class DamagedException(cause: Throwable) : Exception(cause)

/** [previous]: Es ist der vorletzte Stand, weil der letzte fehlt oder unlesbar ist. */
class Loaded(val book: Book, val previous: Boolean)

/**
 * Speichert die Daten in einer Datei und behält den Stand davor als Kopie. Ohne Server gibt es keinen zweiten Ort,
 * von dem sie wiederkommen könnten. Deshalb: erst vollständig schreiben, dann austauschen, und eine unlesbare Datei
 * ist ein Fehler und nie eine leere Liste.
 */
class LocalStore(private val dir: File) {
    private val current = dir.resolve("daten.json")
    private val before = dir.resolve("daten.vorher.json")
    private val fresh = dir.resolve("daten.neu.json")

    /** Nur ein lesbarer Stand darf die Kopie ersetzen. */
    private var currentIsGood = false

    /** Null beim allerersten Start. Wirft [DamagedException], wenn es Daten gibt, aber keine davon lesbar sind. */
    fun load(): Loaded? {
        currentIsGood = false
        var damage: DamagedException? = null
        if (current.exists()) {
            try {
                return Loaded(read(current), previous = false).also { currentIsGood = true }
            } catch (e: DamagedException) {
                damage = e
            }
        }
        if (before.exists()) return Loaded(read(before), previous = true)
        if (damage != null) throw damage
        return null
    }

    private fun read(file: File): Book {
        val text = file.readText()
        return try {
            AppJson.decodeFromString(Book.serializer(), text)
        } catch (e: IllegalArgumentException) {
            throw DamagedException(e)
        }
    }

    fun save(book: Book) {
        Files.createDirectories(dir.toPath())
        FileOutputStream(fresh).use { out ->
            out.write(AppJson.encodeToString(Book.serializer(), book).toByteArray())
            out.fd.sync()
        }
        if (currentIsGood && current.exists()) replace(current, before)
        replace(fresh, current)
        currentIsGood = true
    }

    private fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}
