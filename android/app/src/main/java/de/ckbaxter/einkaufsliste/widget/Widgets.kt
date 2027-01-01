package de.ckbaxter.einkaufsliste.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.Api
import de.ckbaxter.einkaufsliste.data.AppJson
import de.ckbaxter.einkaufsliste.data.Logos
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.Repository
import de.ckbaxter.einkaufsliste.data.SendJob
import de.ckbaxter.einkaufsliste.domain.Checked
import de.ckbaxter.einkaufsliste.domain.Connection
import de.ckbaxter.einkaufsliste.domain.Op
import de.ckbaxter.einkaufsliste.domain.checkedState
import de.ckbaxter.einkaufsliste.domain.row
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Android gibt einem Empfänger etwa 10 Sekunden. */
private const val SYNC_LIMIT_MS = 7_000L

/**
 * Die Widgets auf dem Startbildschirm, jedes mit der Liste eines Ladens. Solange die App läuft, folgen sie jeder
 * Änderung. Sonst startet Android den Prozess nur kurz für einen [ListWidget]-Aufruf und kann ihn danach sofort
 * beenden. Was dabei abgehakt wird, muss deshalb gespeichert sein, bevor der Aufruf endet.
 */
class Widgets(
    private val app: Application,
    private val api: Api,
    private val repo: Repository,
    private val logos: Logos,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val paired: () -> Boolean,
) {
    private val sp = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    private val provider = ComponentName(app, ListWidget::class.java)
    private val rendering = Mutex()

    @Volatile
    private var refreshing = false

    @Volatile
    private var unsaved = false

    /** Stand, bei dem der Server zuletzt nicht rechtzeitig geantwortet hat. Mit einem neueren Stand ist das überholt. */
    @Volatile
    private var noAnswerAt: Long? = null

    private var checked: Checked?
        get() = sp.getString("checked", null)?.let { runCatching { AppJson.decodeFromString(Checked.serializer(), it) }.getOrNull() }
        set(value) = sp.edit { putString("checked", value?.let { AppJson.encodeToString(Checked.serializer(), it) }) }

    init {
        scope.launch {
            combine(
                repo.view, repo.connection, logos.images,
                snapshotFlow { listOf(prefs.theme, prefs.walkOrders, prefs.duplicates, paired()) },
            ) { _, _, _, _ -> }.collectLatest {
                delay(200) // mehrere Änderungen kurz hintereinander nur einmal zeichnen
                render()
            }
        }
    }

    fun launch(block: suspend Widgets.() -> Unit) {
        scope.launch { block() }
    }

    // ---------- Zuordnung Widget → Laden ----------

    fun storeOf(widgetId: Int): String? = sp.getString("store-$widgetId", null)

    fun assign(widgetId: Int, storeId: String) = sp.edit { putString("store-$widgetId", storeId) }

    fun forget(widgetIds: IntArray) = sp.edit { widgetIds.forEach { remove("store-$it") } }

    /** Nach dem Wechsel auf ein neues Handy haben die Widgets andere Nummern. */
    fun renumber(old: IntArray, new: IntArray) {
        val stores = old.map(::storeOf)
        sp.edit {
            old.forEach { remove("store-$it") }
            new.zip(stores).forEach { (id, store) -> store?.let { putString("store-$id", it) } }
        }
    }

    /** Ob es dieses Widget gibt und es zu dieser App gehört. */
    fun owns(widgetId: Int): Boolean = AppWidgetManager.getInstance(app)?.getAppWidgetInfo(widgetId)?.provider == provider

    /** Bittet den Startbildschirm, ein Widget abzulegen. False, wenn er das nicht kann. Den Laden wählt man danach. */
    fun requestPin(): Boolean {
        val manager = AppWidgetManager.getInstance(app) ?: return false
        return manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(provider, null, null)
    }

    // ---------- Aktionen ----------

    suspend fun check(itemId: String) {
        val data = repo.now().data
        // Das Widget kann einen alten Stand zeigen: Was schon abgehakt oder weg ist, bleibt es
        val row = data.items[itemId]?.takeIf { !it.done }?.let(data::row) ?: return render()
        val items = listOf(row.item) + if (prefs.duplicates == "all") row.alsoIn else emptyList()
        checked = Checked(row.product.name, row.item.storeId, items.map { it.storeId })
        save(items.map { repo.setDone(it, true) })
    }

    suspend fun undo() {
        val state = repo.now().data.checkedState(checked)
        checked = null
        save(state?.done.orEmpty().map { repo.setDone(it, false) })
    }

    /** Hakt den zuletzt abgehakten Artikel auch in den anderen Läden ab. */
    suspend fun checkOthers() {
        val last = checked
        val others = repo.now().data.checkedState(last)?.others.orEmpty()
        if (last != null) checked = last.copy(storeIds = last.storeIds + others.map { it.storeId })
        save(others.map { repo.setDone(it, true) })
    }

    private suspend fun save(ops: List<Op>) {
        if (ops.isEmpty()) return render()
        repo.change(*ops.toTypedArray())
        unsaved = !repo.flush()
        render()
        if (Variant.SOLO) {
            sync()
            render()
        } else if (repo.waiting > 0) {
            SendJob.schedule(app) // sendet auch dann, wenn Android die App gleich beendet
        }
    }

    /** „Rückgängig“ gilt nur bis zum nächsten Öffnen der App. */
    fun appOpened() {
        if (checked == null) return
        checked = null
        launch { render() }
    }

    /** Regelmäßiger Aufruf von Android, auch nach dem Ablegen, einem Neustart und einem Update der App. */
    suspend fun update() {
        render()
        if (Variant.SOLO) {
            sync()
            render()
        } else if (paired()) {
            WidgetJob.schedule(app)
        }
    }

    suspend fun refresh() {
        if (!paired()) return render()
        refreshing = true
        render()
        try {
            noAnswerAt = if (sync()) null else repo.now().data.syncedAt
        } finally {
            refreshing = false
        }
        render()
    }

    /** Eine hängende Verbindung lässt sich nicht abbrechen. Sie läuft im Hintergrund aus, gewartet wird darauf nicht. */
    private suspend fun sync(): Boolean {
        val attempt = scope.async {
            try {
                repo.sync()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false // Der Zustand steht in repo.connection
            }
        }
        return withTimeoutOrNull(SYNC_LIMIT_MS) { attempt.await() } ?: false
    }

    // ---------- Zeichnen ----------

    /** Zeichnet alle Widgets neu. Immer mit dem Stand von jetzt und nacheinander, damit kein älterer gewinnt. */
    suspend fun render() = withContext(Dispatchers.Default) {
        rendering.withLock {
            val manager = AppWidgetManager.getInstance(app) ?: return@withLock
            val ids = manager.getAppWidgetIds(provider)
            if (ids.isEmpty()) return@withLock
            val view = repo.now()
            val connection = repo.connection.value
            val synced = view.data.syncedAt
            val state = WidgetState(
                view = view,
                paired = paired(),
                offline = connection == Connection.OFFLINE || (synced != null && noAnswerAt == synced),
                refreshing = refreshing,
                unsaved = unsaved || (api.problem != null && connection == Connection.OFFLINE),
                checked = view.data.checkedState(checked),
                checkedIn = checked?.storeId,
                askOthers = prefs.duplicates == "ask",
                theme = prefs.theme,
            )
            for (id in ids) {
                val store = storeOf(id)?.let { view.data.stores[it] }
                val logo = store?.logo?.let { logos.local(it) }
                val order = store?.let { prefs.walkOrders[it.id] ?: it.categoryOrder }.orEmpty()
                try {
                    manager.updateAppWidget(id, WidgetViews(app, id, state).build(store, logo, order, manager.getAppWidgetOptions(id)))
                } catch (_: RuntimeException) {
                    // Android nimmt es gerade nicht an. Das alte Bild bleibt bis zum nächsten Mal.
                }
            }
        }
    }
}
