package de.ckbaxter.einkaufsliste.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.Api
import de.ckbaxter.einkaufsliste.data.ApiException
import de.ckbaxter.einkaufsliste.data.AppJson
import de.ckbaxter.einkaufsliste.data.readLogo
import de.ckbaxter.einkaufsliste.domain.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.LocalDate

/** Übersicht aller Läden mit der Zahl offener Artikel und den Angeboten, die gerade gelten. */
@Composable
fun StoresScreen(app: AppScope, data: Snapshot) {
    var editing by remember { mutableStateOf<StoreForm?>(null) }
    val stores = data.storeList()
    val today = rememberToday()
    LaunchedEffect(Unit) { app.c.prefs.lastStore = null }

    Screen(
        app, "Einkaufen", status = true, back = false,
        actions = { IconButton({ app.open("settings") }) { Icon(Icons.Filled.Settings, "Einstellungen") } },
        fab = {
            ExtendedFloatingActionButton(
                // Der Knopf meldet Vorleseprogrammen nur die Beschreibung des Symbols, nicht seinen Text
                text = { Text("Neuer Laden") }, icon = { Icon(Icons.Filled.Add, "Neuer Laden") },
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
                stores.forEach { StoreCard(data, it, today) { app.open("list/${it.id}") } }
                Spacer(Modifier.height(72.dp)) // Platz für den Knopf
            }
        }
    }
    editing?.let { StoreDialog(app, it) { editing = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(app: AppScope, content: @Composable BoxScope.() -> Unit) {
    if (Variant.SOLO) { // nichts abzugleichen
        Box(Modifier.fillMaxSize(), content = content)
        return
    }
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
private fun StoreCard(data: Snapshot, store: Store, today: LocalDate, onClick: () -> Unit) {
    val open = data.sections(store.id, store.categoryOrder, today).flatMap { it.rows }
    val missed = data.missedRows(store.id, today)
    val (offers, others) = open.offersFirst(today)
    val offerStyle = SpanStyle(color = if (offers.isEmpty()) Color.Unspecified else offerColors().first, fontWeight = FontWeight.Bold)
    Panel {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StoreTile(store)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        store.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (offers.isEmpty()) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (offers.isNotEmpty()) OfferCount(offers.size)
                }
                Text(
                    buildAnnotatedString {
                        if (open.isEmpty()) append(if (missed.isEmpty()) "Alles erledigt" else "Heute nicht bekommen: ${missed.joinToString(", ") { it.product.name }}")
                        withStyle(offerStyle) { append(offers.joinToString(", ") { it.product.name }) }
                        if (offers.isNotEmpty() && others.isNotEmpty()) append(", ")
                        append(others.joinToString(", ") { it.product.name })
                    },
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
    val store = form.store
    var name by remember { mutableStateOf(store?.name.orEmpty()) }
    var color by remember { mutableStateOf(store?.color ?: PALETTE[(form.position * 5) % PALETTE.size]) }
    var website by remember { mutableStateOf(store?.website.orEmpty()) }
    var picked by remember { mutableStateOf<ByteArray?>(null) } // eigenes Bild, schon verkleinert
    var removed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var pickFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val image = runCatching { readLogo(resolver, uri) }.getOrNull()
            pickFailed = image == null
            if (image != null) {
                picked = image
                removed = false
                website = ""
            }
        }
    }
    val preview = remember(picked) { picked?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    val shownStore = Store(store?.id.orEmpty(), name.trim(), color, logo = store?.logo.takeUnless { removed })

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (store == null) "Neuer Laden" else "Laden bearbeiten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true)
                ColorPicker(color) { color = it }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (preview != null) LogoTile(preview) else StoreTile(shownStore)
                    TextButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text("Eigenes Bild")
                    }
                    if (preview != null || shownStore.logo != null) {
                        TextButton({ picked = null; removed = true; website = "" }) { Text("Entfernen") }
                    }
                }
                if (pickFailed) Hint("Dieses Bild lässt sich nicht öffnen.")
                OutlinedTextField(
                    website, { website = it.take(200); picked = null },
                    label = { Text("Webseite für das Logo") }, placeholder = { Text("z. B. lidl.de") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !saving, onClick = {
                saving = true
                app.online(then = onDismiss) {
                    val body = buildJsonObject {
                        put("name", name.trim())
                        put("color", color)
                        if (store == null) put("sortOrder", form.position) else put("version", store.version)
                    }
                    val answer = if (store == null) post("/stores", body) else patch("/stores/${store.id}", body)
                    val saved = AppJson.decodeFromString(Store.serializer(), answer)
                    // Klappt nur das Logo nicht, ist der Laden trotzdem gespeichert
                    try {
                        saveLogo(saved, website.trim(), picked, removed)
                    } catch (e: ApiException) {
                        app.notify("Der Laden ist gespeichert, das Logo nicht. ${e.message}")
                    } catch (_: IOException) {
                        app.notify("Der Laden ist gespeichert, das Logo nicht. Keine Verbindung zum Server.")
                    }
                }.invokeOnCompletion { saving = false }
            }) { Text(if (saving) "Speichert …" else "Speichern") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

private suspend fun Api.saveLogo(store: Store, website: String, picked: ByteArray?, removed: Boolean) {
    val path = "/stores/${store.id}/logo"
    when {
        picked != null -> putImage(path, picked)
        website.isNotEmpty() -> if (removed || store.logo == null || website != store.website) {
            post(path, buildJsonObject { put("website", website) })
        }
        store.logo != null && (removed || store.website != null) -> delete(path)
    }
}

/** Reihenfolge der Läden, Name, Farbe, Logo und Löschen. */
@Composable
fun ManageStoresScreen(app: AppScope, data: Snapshot) {
    var editing by remember { mutableStateOf<StoreForm?>(null) }
    var deleting by remember { mutableStateOf<Store?>(null) }
    val scope = rememberCoroutineScope()
    val stores = data.storeList()

    Screen(app, "Läden") {
        ScrollBody {
            Hint((if (Variant.SOLO) "" else "Die Reihenfolge gilt für alle Handys. ") + "Zum Ändern am Griff ziehen.")
            if (stores.isNotEmpty()) {
                ReorderList(stores, { it.id }, { it.name }, onOrder = { order ->
                    app.online {
                        order.forEachIndexed { i, s ->
                            if (s.sortOrder != i) patch("/stores/${s.id}", buildJsonObject { put("version", s.version); put("sortOrder", i) })
                        }
                    }
                }) { store ->
                    StoreTile(store, 32)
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
            (if (open == 0) "" else "Auf der Liste stehen noch $open offene Artikel. ") + if (Variant.SOLO) "Die Liste wird gelöscht." else "Die Liste verschwindet auf allen Handys.",
            "Löschen", { deleting = null },
        ) {
            app.online(then = { scope.launch { app.c.cards.remove(store.id) } }) { delete("/stores/${store.id}?version=${store.version}") }
        }
    }
}

/** Zeigt [content] für den Laden oder geht zurück, wenn es ihn nicht mehr gibt. */
@Composable
fun StoreGuard(app: AppScope, data: Snapshot, id: String, content: @Composable (Store) -> Unit) {
    val store = data.stores[id]
    if (store != null) content(store) else LaunchedEffect(id) { app.back() }
}
