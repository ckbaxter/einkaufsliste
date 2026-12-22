package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.domain.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Übersicht aller Läden mit der Zahl offener Artikel. */
@Composable
fun StoresScreen(app: AppScope, data: Snapshot) {
    var editing by remember { mutableStateOf<StoreForm?>(null) }
    val stores = data.storeList()
    LaunchedEffect(Unit) { app.c.prefs.lastStore = null }

    Screen(
        app, "Einkaufen", status = true, back = false,
        actions = { IconButton({ app.open("settings") }) { Icon(Icons.Filled.Settings, "Einstellungen") } },
        fab = {
            ExtendedFloatingActionButton(
                text = { Text("Neuer Laden") }, icon = { Icon(Icons.Filled.Add, null) },
                onClick = { editing = StoreForm(null, stores.size) },
            )
        },
    ) {
        Refreshable(app) {
            ScrollBody {
                if (stores.isEmpty()) {
                    Text(
                        if (data.syncedAt == null) "Die Listen werden geladen …" else "Noch keine Läden. Lege unten den ersten an.",
                        Modifier.padding(top = 24.dp),
                    )
                }
                stores.forEach { StoreCard(data, it) { app.open("list/${it.id}") } }
                Spacer(Modifier.height(72.dp)) // Platz für den Knopf
            }
        }
    }
    editing?.let { StoreDialog(app, it) { editing = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(app: AppScope, content: @Composable BoxScope.() -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                runCatching { app.c.repo.sync() }.onFailure { app.notify("Keine Verbindung zum Server.") }
                refreshing = false
            }
        },
        modifier = Modifier.fillMaxSize(),
        content = content,
    )
}

@Composable
private fun StoreCard(data: Snapshot, store: Store, onClick: () -> Unit) {
    val open = data.sections(store.id, store.categoryOrder).flatMap { it.rows }
    Panel {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StoreTile(store.name, store.color)
            Column(Modifier.weight(1f)) {
                Text(store.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (open.isEmpty()) "Alles erledigt" else open.joinToString(", ") { it.product.name },
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open.isNotEmpty()) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("${open.size} offen", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** Neuer Laden ([store] null) oder ein vorhandener zum Bearbeiten. */
data class StoreForm(val store: Store?, val position: Int)

@Composable
fun StoreDialog(app: AppScope, form: StoreForm, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(form.store?.name.orEmpty()) }
    var color by remember { mutableStateOf(form.store?.color ?: PALETTE[(form.position * 5) % PALETTE.size]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (form.store == null) "Neuer Laden" else "Laden bearbeiten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true)
                ColorPicker(color) { color = it }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                app.online(then = onDismiss) {
                    val body = buildJsonObject {
                        put("name", name.trim())
                        put("color", color)
                        if (form.store == null) put("sortOrder", form.position) else put("version", form.store.version)
                    }
                    if (form.store == null) post("/stores", body) else patch("/stores/${form.store.id}", body)
                }
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

/** Reihenfolge der Läden, Name, Farbe und Löschen. */
@Composable
fun ManageStoresScreen(app: AppScope, data: Snapshot) {
    var editing by remember { mutableStateOf<StoreForm?>(null) }
    var deleting by remember { mutableStateOf<Store?>(null) }
    val stores = data.storeList()

    Screen(app, "Läden") {
        ScrollBody {
            Hint("Die Reihenfolge gilt für alle Handys. Zum Ändern am Griff ziehen.")
            if (stores.isNotEmpty()) {
                ReorderList(stores, { it.id }, { it.name }, onOrder = { order ->
                    app.online {
                        order.forEachIndexed { i, s ->
                            if (s.sortOrder != i) patch("/stores/${s.id}", buildJsonObject { put("version", s.version); put("sortOrder", i) })
                        }
                    }
                }) { store ->
                    StoreTile(store.name, store.color, 32)
                    Text(store.name, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ editing = StoreForm(store, 0) }) { Text("Ändern") }
                    TextButton({ deleting = store }) { Text("Löschen") }
                }
            }
            OutlinedButton({ editing = StoreForm(null, stores.size) }) { Text("Neuer Laden") }
        }
    }
    editing?.let { StoreDialog(app, it) { editing = null } }
    deleting?.let { store ->
        val open = data.openCount(store.id)
        ConfirmDialog(
            "„${store.name}“ löschen?",
            (if (open == 0) "" else "Auf der Liste stehen noch $open offene Artikel. ") + "Die Liste verschwindet auf allen Handys.",
            "Löschen", { deleting = null },
        ) { app.online { delete("/stores/${store.id}?version=${store.version}") } }
    }
}

/** Zeigt [content] für den Laden oder geht zurück, wenn es ihn nicht mehr gibt. */
@Composable
fun StoreGuard(app: AppScope, data: Snapshot, id: String, content: @Composable (Store) -> Unit) {
    val store = data.stores[id]
    if (store != null) content(store) else LaunchedEffect(id) { app.back() }
}
