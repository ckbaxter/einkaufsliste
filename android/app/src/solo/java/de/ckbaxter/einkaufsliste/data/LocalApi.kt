package de.ckbaxter.einkaufsliste.data

import de.ckbaxter.einkaufsliste.domain.Record
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Ab so vielen Löschmarkierungen räumt die App beim Start auf. */
private const val MAX_TOMBSTONES = 500
private const val MAX_IMAGE_BYTES = 64 * 1024
private val PRICE = Regex("(0|[1-9][0-9]{0,3})\\.[0-9]{2}")
private val COLOR = Regex("#[0-9A-Fa-f]{6}")

/** Antworten nennen wie am Server jedes Feld, auch leere. */
private val FullJson = Json { encodeDefaults = true }

/** Felder einer Anfrage, geprüft wie in app/einkaufsliste/schemas.py. */
private class Fields(private val body: JsonObject) {
    private fun raw(key: String): JsonPrimitive? = when (val value = body[key]) {
        null -> null
        is JsonPrimitive -> value
        else -> throw wrong()
    }

    /** Null, wenn das Feld fehlt. */
    fun text(key: String, max: Int, min: Int = 1): String? {
        val value = raw(key) ?: return null
        if (!value.isString) throw wrong()
        val text = value.content.trim()
        if (text.codePointCount(0, text.length) !in min..max || text.any(Char::isISOControl)) throw wrong()
        return text
    }

    /** Wie [text], aber null und leerer Text sind erlaubt und heißen beide „keine Angabe“. */
    fun optional(key: String, max: Int): String? = if (body[key] is JsonNull) "" else text(key, max, min = 0)

    fun int(key: String): Int? = raw(key)?.let { it.takeUnless(JsonPrimitive::isString)?.intOrNull ?: throw wrong() }
    fun version(): Int = int("version")?.takeIf { it >= 1 } ?: throw wrong()
    fun bool(key: String): Boolean = raw(key)?.booleanOrNull ?: throw wrong()
    fun color(): String? = text("color", 7)?.also { if (!COLOR.matches(it)) throw wrong() }
    fun id(key: String): String? = if (body[key] is JsonNull) null else text(key, 64)

    /** Angebotspreis in Euro wie „1.49“ oder leer. */
    fun price(): String? = optional("price", 7)?.also { if (it.isNotEmpty() && !PRICE.matches(it)) throw wrong() }

    /** Tag, an dem es den Artikel nicht gab, oder leer. */
    fun missed(): String? = optional("missed", 10)?.also { if (it.isNotEmpty()) day(it) }

    /** „open“, der Montag der Angebotswoche, ein Zeitraum „von/bis“ oder leer (kein Angebot). */
    fun offer(): String? = optional("offer", 21)?.also {
        if (it.isEmpty() || it == "open") return@also
        val days = it.split("/").map(::day)
        val from = days.first()
        val valid = when (days.size) {
            1 -> from.dayOfWeek == DayOfWeek.MONDAY
            2 -> from <= days[1]
            else -> false
        }
        if (!valid) throw wrong()
    }

    private fun day(text: String): LocalDate = try {
        LocalDate.parse(text)
    } catch (_: DateTimeParseException) {
        throw wrong()
    }

    fun ids(key: String): List<String>? = body[key]?.let { list ->
        (list as? JsonArray ?: throw wrong()).map { (it as? JsonPrimitive)?.content ?: throw wrong() }
    }

    fun <T> need(value: T?): T = value ?: throw wrong()

    private fun wrong() = invalid("Eingabe ungültig.")
}

/**
 * Beantwortet die Anfragen der App auf dem Handy selbst, mit denselben Regeln wie der Server ([LocalRules]). Dadurch
 * bleiben Oberfläche, Warteschlange und Abgleich für beide Apps gleich. Eine Änderung ist erst bestätigt, wenn sie
 * gespeichert ist. Klappt das nicht, bleibt sie in der Warteschlange.
 */
class LocalApi(
    private val dir: File,
    private val defaultCategories: () -> String,
    /** Bild zur Webseite eines Ladens oder null. */
    private val findLogo: (host: String) -> ByteArray?,
    private val now: () -> String = { Instant.now().truncatedTo(ChronoUnit.SECONDS).toString() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : Api {
    private val store = LocalStore(dir)
    private val logos = dir.resolve("logos")
    private val lock = Mutex()
    private var book: Book? = null

    @Volatile
    override var problem: String? = null
        private set

    // ---------- Speicher ----------

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block().also { problem = null }
            } catch (_: DamagedException) {
                throw storageProblem("damaged", "Die gespeicherten Listen sind beschädigt und lassen sich nicht lesen. Es wurde nichts gelöscht.")
            } catch (_: IOException) {
                // Kein 4xx: Die Änderung soll warten und später noch einmal versucht werden
                throw storageProblem("storage", "Die Listen ließen sich nicht speichern oder lesen. Ist der Speicher des Handys voll?")
            }
        }
    }

    private fun storageProblem(code: String, message: String): ApiException {
        problem = message
        return ApiException(500, code, message)
    }

    private fun current(): Book = book ?: open().also { book = it }

    private fun open(): Book {
        val loaded = store.load()
        if (loaded == null) {
            val rules = LocalRules(Book(newId(), 0), now, newId)
            rules.seedCategories(defaultCategories())
            return rules.book.also(store::save)
        }
        val clean = loaded.book.withoutOldTombstones()
        if (clean === loaded.book && !loaded.previous) return clean
        // Die Kopie der Oberfläche kann weiter sein als dieser Stand oder Aufgeräumtes noch kennen. Die neue Kennung
        // sagt ihr wie nach einem Wechsel der Server-Datenbank, dass sie alles neu holen muss.
        return clean.copy(epoch = newId()).also(store::save)
    }

    private fun Book.withoutOldTombstones(): Book {
        fun <T : Record> Map<String, Row<T>>.live() = filterValues { it.value.deletedAt == null }
        val clean = copy(stores = stores.live(), categories = categories.live(), products = products.live(), items = items.live())
        fun Book.size() = stores.size + categories.size + products.size + items.size
        return if (size() - clean.size() > MAX_TOMBSTONES) clean else this
    }

    private suspend fun <T> read(block: LocalRules.() -> T): T = locked { LocalRules(current(), now, newId).block() }

    /** Ändern und speichern. Erst danach gilt der neue Stand. */
    private suspend fun <T> change(block: LocalRules.() -> T): T = locked {
        val before = current()
        val rules = LocalRules(before, now, newId)
        val result = rules.block()
        if (rules.book !== before) {
            store.save(rules.book)
            book = rules.book
        }
        result
    }

    // ---------- Anfragen ----------

    private class Path(path: String) {
        val parts = path.substringBefore('?').trim('/').split('/')
        private val query = path.substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val id get() = parts[1]

        /** Der Pfad mit einem Stern anstelle der ID. */
        val route = parts.mapIndexed { i, part -> if (i == 1) "*" else part }.joinToString("/")
        val version get() = query["version"]?.toIntOrNull() ?: throw invalid("Eingabe ungültig.")
        val since get() = query["since"]?.toLongOrNull() ?: 0L
    }

    private fun unknown() = ApiException(404, "not_found", "Diese Adresse gibt es nicht.")

    override suspend fun get(path: String): String {
        val p = Path(path)
        return when (p.route) {
            "sync" -> read { sync(p.since) }
            else -> throw unknown()
        }
    }

    override suspend fun post(path: String, body: JsonObject?): String {
        val p = Path(path)
        val f = Fields(body ?: JsonObject(emptyMap()))
        return when (p.route) {
            "stores" -> change { json(STORES, createStore(f.need(f.text("name", 40)), f.need(f.color()), f.int("sortOrder") ?: 0)) }
            "stores/*/clear-done" -> change { clearDone(p.id) }.let { "" }
            "stores/*/logo" -> fetchLogo(p.id, f.need(f.text("website", 200)))
            "categories" -> change {
                json(CATEGORIES, createCategory(
                    f.need(f.text("name", 40)), f.need(f.text("icon", 16)), f.need(f.color()), f.id("parentId"), f.int("sortOrder") ?: 0,
                ))
            }
            "items" -> change {
                json(ITEMS, createItem(
                    f.id("id"), f.need(f.id("storeId")), f.need(f.text("name", 80)), f.optional("quantity", 20), f.optional("note", 200),
                    f.offer(), f.price(), f.id("categoryId"),
                ))
            }
            "items/*/done" -> change { json(ITEMS, setDone(p.id, f.version(), f.bool("done"))) }
            else -> throw unknown()
        }
    }

    override suspend fun patch(path: String, body: JsonObject): String {
        val p = Path(path)
        val f = Fields(body)
        return when (p.route) {
            "stores/*" -> change {
                json(STORES, updateStore(p.id, f.version(), f.text("name", 40), f.color(), f.int("sortOrder"), f.ids("categoryOrder")))
            }
            "categories/*" -> change {
                json(CATEGORIES, updateCategory(p.id, f.version(), f.text("name", 40), f.text("icon", 16), f.color(), f.int("sortOrder")))
            }
            "products/*" -> change { json(PRODUCTS, updateProduct(p.id, f.version(), f.need(f.id("categoryId")))) }
            "items/*" -> change {
                json(ITEMS, updateItem(
                    p.id, f.version(), f.text("name", 80), f.optional("quantity", 20), f.optional("note", 200), f.offer(), f.id("categoryId"),
                    f.missed(), f.price(),
                ))
            }
            else -> throw unknown()
        }
    }

    override suspend fun delete(path: String): String {
        val p = Path(path)
        when (p.route) {
            "stores/*" -> change { deleteStore(p.id, p.version) }
            "stores/*/logo" -> return changeLogo { json(STORES, setLogo(p.id, null, null)) }
            "categories/*" -> change { deleteCategory(p.id, p.version) }
            "products/*" -> change { deleteProduct(p.id, p.version) }
            "items/*" -> change { deleteItem(p.id, p.version) }
            else -> throw unknown()
        }
        if (p.route == "stores/*") removeUnusedLogos()
        return ""
    }

    private fun <T : Record> json(table: Table<T>, value: T): String = FullJson.encodeToString(table.serializer, value)

    // ---------- Abgleich ----------

    private fun <T : Record> array(table: Table<T>, rows: Collection<Row<T>>) = JsonArray(
        rows.sortedBy { it.seq }.map { row ->
            JsonObject(
                FullJson.encodeToJsonElement(table.serializer, row.value).jsonObject +
                    mapOf("seq" to JsonPrimitive(row.seq), "updatedAt" to JsonPrimitive(row.updatedAt)),
            )
        },
    )

    private fun LocalRules.sync(since: Long): String {
        fun <T : Record> changed(table: Table<T>) = array(table, table.rows(book).values.filter { it.seq > since })
        return buildJsonObject {
            put("cursor", book.seq)
            put("epoch", book.epoch)
            put("stores", changed(STORES))
            put("categories", changed(CATEGORIES))
            put("products", changed(PRODUCTS))
            put("items", changed(ITEMS))
        }.toString()
    }

    // ---------- Logos ----------

    override suspend fun bytes(path: String): ByteArray {
        val p = Path(path)
        if (p.route != "stores/*/logo") throw unknown()
        return read {
            val logo = find(STORES, p.id).value.logo
            logo?.let(logos::resolve)?.takeIf(File::exists)?.readBytes()
                ?: throw ApiException(404, "not_found", "Der Laden hat kein Logo.")
        }
    }

    override suspend fun putImage(path: String, image: ByteArray): String {
        val p = Path(path)
        if (p.route != "stores/*/logo") throw unknown()
        if (image.isEmpty() || image.size > MAX_IMAGE_BYTES) throw invalid("Das ist kein passendes Bild.")
        return saveLogo(p.id, image, website = null)
    }

    private suspend fun fetchLogo(id: String, website: String): String {
        val host = WebLogos.hostOf(website) ?: throw invalid("Bitte eine Webseite wie „lidl.de“ eingeben.")
        read { find(STORES, id) }
        // Dauert einige Sekunden, die Listen bleiben dabei frei
        val image = withContext(Dispatchers.IO) { findLogo(host) } ?: throw ApiException(
            422, "logo_not_found", "Zu $host wurde kein Logo gefunden. Bist du online? Du kannst auch ein eigenes Bild wählen.",
        )
        return saveLogo(id, image, host)
    }

    private suspend fun saveLogo(id: String, image: ByteArray, website: String?): String {
        val name = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }.take(32)
        return changeLogo {
            find(STORES, id)
            // Erst das Bild, dann der Verweis darauf
            logos.mkdirs()
            val part = logos.resolve("$name.neu")
            part.writeBytes(image)
            if (!part.renameTo(logos.resolve(name))) throw IOException("Logo lässt sich nicht speichern")
            json(STORES, setLogo(id, name, website))
        }
    }

    private suspend fun changeLogo(block: LocalRules.() -> String): String = change(block).also { removeUnusedLogos() }

    private suspend fun removeUnusedLogos() = read {
        val used = live(STORES).mapNotNull { it.value.logo }.toSet()
        logos.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
        Unit
    }

    // ---------- Gibt es ohne Server nicht ----------

    override suspend fun serverVersion(): String = ""
    override suspend fun pair(server: String, body: JsonObject): String = throw unknown()
    override suspend fun revokeSelf(server: String, token: String): Boolean = true

    /** Niemand sonst ändert die Listen. Wartet, bis die App in den Hintergrund geht. */
    override suspend fun listen(onChanged: suspend () -> Unit) = awaitCancellation()
}
