package de.ckbaxter.einkaufsliste.data

import android.util.AtomicFile
import de.ckbaxter.einkaufsliste.domain.Conflict
import de.ckbaxter.einkaufsliste.domain.Connection
import de.ckbaxter.einkaufsliste.domain.Item
import de.ckbaxter.einkaufsliste.domain.Op
import de.ckbaxter.einkaufsliste.domain.Snapshot
import de.ckbaxter.einkaufsliste.domain.SyncResponse
import de.ckbaxter.einkaufsliste.domain.applyOps
import de.ckbaxter.einkaufsliste.domain.resolveEdit
import de.ckbaxter.einkaufsliste.domain.withItemId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Was auf dem Gerät gespeichert wird: Kopie des Servers, die Warteschlange und noch nicht gezeigte Hinweise. */
@Serializable
data class Saved(val snapshot: Snapshot = Snapshot(), val queue: List<Op> = emptyList(), val notes: List<String> = emptyList())

/** Was die Oberfläche zeigt. */
data class View(val data: Snapshot, val waiting: Int)

/**
 * Hält die Listen. Änderungen an Einträgen landen zuerst in der Warteschlange und sind sofort sichtbar, gesendet
 * wird, sobald der Server erreichbar ist. Alles andere (Läden, Kategorien, Geräte) braucht eine Verbindung.
 */
class Repository(private val api: Api, file: File, private val scope: CoroutineScope) {
    private val file = AtomicFile(file)
    private val saved = MutableStateFlow(load())

    /** Zuletzt geschriebener Stand. Nur unter der Sperre von [save]. */
    private var written = saved.value

    val view: StateFlow<View> = saved.map(::viewOf).stateIn(scope, SharingStarted.Eagerly, viewOf(saved.value))

    /** Der Stand von jetzt. Anders als [view] auch unmittelbar nach [change] schon aktuell. */
    fun now(): View = viewOf(saved.value)

    private val _connection = MutableStateFlow(Connection.CONNECTING)
    val connection: StateFlow<Connection> = _connection.asStateFlow()

    /** Zahl der noch nicht gesendeten Änderungen. Anders als in [view] ohne Verzögerung. */
    val waiting: Int get() = saved.value.queue.size

    /**
     * Hinweise für den Nutzer, wenn der Server eine wartende Änderung abgelehnt hat. Sie bleiben gespeichert, bis sie
     * jemand abholt, denn gesendet wird auch, während die App nicht zu sehen ist.
     */
    val messages: Flow<String> = saved.map { it.notes }.distinctUntilChanged().transform { notes ->
        if (notes.isEmpty()) return@transform
        emit(notes.joinToString("\n"))
        saved.update { it.copy(notes = it.notes.drop(notes.size)) }
    }

    /** Wird aufgerufen, wenn der Server dieses Gerät nicht mehr kennt (gesperrt oder Datenbank ersetzt). */
    var onLockedOut: () -> Unit = {}

    private val syncLock = Mutex()

    /** Zählt [wipe] mit, damit eine noch laufende Antwort danach keine Daten zurückbringt. */
    private var generation = 0

    // Gelten bis zum Neustart der App. Alles hier läuft auf dem Hauptthread, nur Netz und Datei im Hintergrund.
    private val confirmed = mutableListOf<Op>()
    private val versions = mutableMapOf<String, Int>()

    /** Vorläufige ID → ID des Servers, wenn der Laden den Artikel schon hatte. */
    private val aliases = MutableStateFlow<Map<String, String>>(emptyMap())

    init {
        scope.launch(Dispatchers.IO) { saved.collect { save() } }
    }

    private fun viewOf(s: Saved) = View(s.snapshot.applyOps(s.queue), s.queue.size)

    private fun load(): Saved = try {
        AppJson.decodeFromString(Saved.serializer(), String(file.readFully()))
    } catch (_: IOException) {
        Saved()
    } catch (_: IllegalArgumentException) {
        Saved() // unlesbar, der Stand kommt neu vom Server
    }

    /**
     * Wartet, bis der Stand von jetzt auf dem Gerät gespeichert ist. Nötig, wenn Android die App gleich danach beenden
     * kann, z. B. nach dem Abhaken im Widget. False: Das Speichern hat nicht geklappt.
     */
    suspend fun flush(): Boolean = withContext(Dispatchers.IO) { save() }

    /** Schreibt immer den neuesten Stand und nie zwei gleichzeitig, sonst könnte ein älterer den neueren ersetzen. */
    private fun save(): Boolean = synchronized(file) {
        val value = saved.value
        if (value === written) return true
        val out = try {
            file.startWrite()
        } catch (_: IOException) {
            return false
        }
        try {
            out.write(AppJson.encodeToString(Saved.serializer(), value).toByteArray())
            file.finishWrite(out)
            written = value
            true
        } catch (_: IOException) {
            file.failWrite(out)
            false
        }
    }

    /** Löscht alle Daten von diesem Gerät. */
    fun wipe() {
        generation++
        confirmed.clear()
        versions.clear()
        aliases.value = emptyMap()
        saved.value = Saved()
        _connection.value = Connection.CONNECTING
    }

    // ---------- Einträge ändern (auch offline) ----------

    fun change(vararg ops: Op) {
        saved.update { s -> s.copy(queue = s.queue + ops.map { resolveAlias(it) }) }
        scope.launch { runCatching { sync() } }
    }

    fun setDone(item: Item, done: Boolean) = Op.SetDone(item.id, item.version, done, nowIso())

    private fun resolveAlias(op: Op): Op = aliases.value[op.itemId]?.let(op::withItemId) ?: op

    private fun nowIso(): String = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString()

    // ---------- Abgleich ----------

    /** Sendet die Warteschlange und holt danach den neuen Stand. Fehler werden weitergeworfen. */
    suspend fun sync() = syncLock.withLock {
        try {
            sendQueue()
            pull()
            _connection.value = Connection.ONLINE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _connection.value = Connection.OFFLINE
            if (e is ApiException && e.code == "unauthorized") onLockedOut()
            throw e
        }
    }

    private suspend fun sendQueue() {
        for (op in saved.value.queue) {
            if (op in confirmed) continue
            try {
                send(op)
            } catch (e: ApiException) {
                if (!isFinal(e)) throw e
                if (!(e.status == 404 && op is Op.Remove)) {
                    val note = rejected(op, e)
                    saved.update { it.copy(notes = it.notes + note) }
                }
            }
            confirmed += op
        }
    }

    /** Endgültige Ablehnung durch unseren Server. Alles andere (Proxy, Überlast, 5xx) wird später wiederholt. */
    private fun isFinal(e: ApiException) =
        e.status in 400..499 && e.status != 429 && e.code != "unauthorized" && !e.code.startsWith("http_")

    private fun rejected(op: Op, e: ApiException): String {
        val data = view.value.data
        val name = when (op) {
            is Op.Add -> op.name
            is Op.Move -> op.name
            is Op.Edit -> data.products[op.before.productId]?.name
            else -> data.items[op.itemId]?.let { data.products[it.productId]?.name }
        } ?: "Eintrag"
        if (op is Op.Move && e.code == "version_conflict") {
            return "„$name“ steht jetzt auf beiden Listen, weil jemand anderes den Eintrag inzwischen geändert hat."
        }
        return "„$name“ nicht übernommen: " + when (e.code) {
            "version_conflict" -> "Jemand anderes hat den Eintrag inzwischen geändert."
            "not_found" -> "Den Eintrag oder Laden gibt es nicht mehr."
            else -> e.message
        }
    }

    private suspend fun send(op: Op) {
        val id = aliases.value[op.itemId] ?: op.itemId
        // Eigene, gerade bestätigte Änderungen am selben Eintrag haben dessen Version schon erhöht
        fun version(known: Int) = maxOf(known, versions[id] ?: 1)
        when (op) {
            is Op.Add -> sendAdd(op)
            is Op.Move -> {
                sendAdd(op.add)
                try {
                    api.delete("/items/$id?version=${version(op.version)}")
                } catch (e: ApiException) {
                    if (e.code != "not_found") throw e // sonst ist er hier schon weg
                }
            }
            is Op.SetDone -> versions[id] = item(api.post("/items/$id/done", buildJsonObject {
                put("version", version(op.version))
                put("done", op.done)
            })).version
            is Op.Remove -> api.delete("/items/$id?version=${version(op.version)}")
            is Op.Edit -> sendEdit(op, id, version(op.version))
        }
    }

    private suspend fun sendAdd(op: Op.Add) {
        val item = item(api.post("/items", buildJsonObject {
            put("id", op.itemId)
            put("storeId", op.storeId)
            put("name", op.name)
            op.quantity?.let { put("quantity", it) }
            op.note?.let { put("note", it) }
            op.offer?.let { put("offer", it) }
            op.price?.let { put("price", it) }
            op.categoryId?.let { put("categoryId", it) }
        }))
        if (item.id != op.itemId) aliases.update { it + (op.itemId to item.id) }
        versions[item.id] = item.version
    }

    private suspend fun sendEdit(op: Op.Edit, id: String, firstVersion: Int) {
        var version = firstVersion
        repeat(3) { attempt ->
            try {
                versions[id] = item(api.patch("/items/$id", buildJsonObject {
                    put("version", version)
                    op.name?.let { put("name", it) }
                    op.quantity?.let { put("quantity", it) }
                    op.note?.let { put("note", it) }
                    op.offer?.let { put("offer", it) }
                    op.price?.let { put("price", it) }
                    op.missed?.let { put("missed", it) }
                    op.categoryId?.let { put("categoryId", it) }
                })).version
                return
            } catch (e: ApiException) {
                val current = e.current?.takeIf { e.code == "version_conflict" }
                    ?.let { AppJson.decodeFromJsonElement(Item.serializer(), it) }
                when (current?.let { resolveEdit(op, it) }) {
                    Conflict.ALREADY_DONE -> return
                    Conflict.RETRY -> if (attempt == 2) throw e else version = current.version
                    else -> throw e
                }
            }
        }
    }

    private fun item(text: String): Item = AppJson.decodeFromString(Item.serializer(), text)

    private suspend fun pull() {
        val before = saved.value.snapshot
        val started = generation
        var response = fetch(if (before.outdated) 0 else before.cursor)
        val replaced = before.epoch != null && response.epoch != before.epoch
        if (replaced && !before.outdated) response = fetch(0)
        val fresh = replaced || before.outdated
        if (generation != started) return
        val done = confirmed.toList()
        saved.update { s ->
            s.copy(
                snapshot = (if (fresh) Snapshot() else s.snapshot).merge(response, System.currentTimeMillis()),
                queue = (s.queue - done.toSet()).map(::resolveAlias),
            )
        }
        confirmed.clear()
    }

    private suspend fun fetch(since: Long): SyncResponse =
        AppJson.decodeFromString(SyncResponse.serializer(), api.get("/sync?since=$since"))

    /** Führt eine Änderung aus, die eine Verbindung braucht, und holt danach den neuen Stand (auch nach Fehlern). */
    suspend fun <T> online(block: suspend Api.() -> T): T = try {
        api.block()
    } finally {
        runCatching { sync() }
    }
}
