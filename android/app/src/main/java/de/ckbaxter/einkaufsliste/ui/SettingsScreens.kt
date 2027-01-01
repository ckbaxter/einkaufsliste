package de.ckbaxter.einkaufsliste.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ckbaxter.einkaufsliste.R
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.AppJson
import de.ckbaxter.einkaufsliste.data.Device
import de.ckbaxter.einkaufsliste.data.PairingCode
import de.ckbaxter.einkaufsliste.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

@Composable
private fun WidgetRow(onClick: () -> Unit) = Panel(color = MaterialTheme.colorScheme.primaryContainer) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val ink = MaterialTheme.colorScheme.onPrimaryContainer
        Column(Modifier.weight(1f)) {
            Text("Widget hinzufügen", color = ink, fontWeight = FontWeight.Bold)
            Text("Liste eines Ladens auf dem Startbildschirm, abhaken ohne die App zu öffnen", color = ink, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.Filled.Add, null, tint = ink)
    }
}

@Composable
fun SettingsScreen(app: AppScope, data: Snapshot) {
    val prefs = app.c.prefs
    val context = LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    var explainWidget by remember { mutableStateOf(false) }
    /** null = wird noch abgefragt. */
    var serverVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (Variant.SOLO) return@LaunchedEffect
        serverVersion = try {
            app.c.api.serverVersion().ifBlank { "unbekannt" }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "nicht erreichbar"
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) app.online(then = { app.notify("Export gespeichert.") }) {
            val text = get("/export")
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
        }
    }

    Screen(app, "Einstellungen", status = true) {
        ScrollBody {
            Heading("Design")
            Choice(listOf("system" to "Automatisch", "hell" to "Hell", "dunkel" to "Dunkel"), prefs.theme) { prefs.theme = it }
            Hint("Automatisch folgt der Einstellung deines Handys.")

            Heading("Beim Einkaufen")
            Panel {
                SwitchRow(
                    "Bildschirm anlassen", "Solange eine Liste offen ist, geht das Handy nicht von selbst aus." + if (Variant.SOLO) "" else " Gilt nur auf diesem Handy.",
                    prefs.keepScreenOn,
                ) { prefs.keepScreenOn = it }
            }

            if (data.stores.isNotEmpty()) {
                Heading("Startbildschirm")
                WidgetRow { if (!app.c.widgets.requestPin()) explainWidget = true }
            }

            Heading("Artikel steht auf mehreren Listen")
            Choice(listOf("ask" to "Fragen", "all" to "Überall", "never" to "Nur hier"), prefs.duplicates) { prefs.duplicates = it }
            Hint(
                when (prefs.duplicates) {
                    "all" -> "Beim Abhaken wird der Artikel ohne Nachfrage auf allen Listen abgehakt."
                    "never" -> "Beim Abhaken bleiben die anderen Listen unverändert."
                    else -> "Beim Abhaken fragt die App, ob der Artikel auf den anderen Listen auch weg kann."
                },
            )

            if (data.stores.isNotEmpty()) {
                Heading("Gangfolge")
                Panel {
                    data.storeList().forEach { store ->
                        LinkRow(store.name, if (store.id in prefs.walkOrders) "eigene Reihenfolge" else null) { app.open("order/${store.id}") }
                    }
                }
            }

            Heading("Verwalten")
            Panel {
                LinkRow("Läden", "Name, Farbe, Logo, Reihenfolge") { app.open("manage") }
                LinkRow("Kategorien", "Symbole und Unterkategorien") { app.open("categories") }
                LinkRow("Bekannte Artikel", "Kategorie ändern, Vorschläge aufräumen") { app.open("products") }
                if (!Variant.SOLO) LinkRow("Geräte", "Koppeln und sperren") { app.open("devices") }
                if (!Variant.SOLO) LinkRow("Exportieren", "Alle Listen als JSON-Datei") { export.launch("einkaufsliste.json") }
            }
            if (!Variant.SOLO) Hint("Der Export enthält alle Einträge unverschlüsselt. Lege ihn nur dort ab, wo niemand sonst mitliest.")

            if (!Variant.SOLO) {
                Heading("Dieses Gerät")
                Panel {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Verbunden mit")
                        Text(
                            prefs.serverUrl.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton({ confirmLogout = true }) { Text("Abmelden") }
            }

            Heading("Version")
            Panel {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    VersionRow("App", app.c.updater.installedVersion)
                    if (!Variant.SOLO) VersionRow("Server", serverVersion ?: "wird abgefragt …")
                }
            }

            Heading("Updates")
            UpdateSection()
        }
    }
    if (explainWidget) {
        AlertDialog(
            onDismissRequest = { explainWidget = false },
            title = { Text("Widget hinzufügen") },
            text = {
                Text("Auf dem Startbildschirm eine freie Stelle lange drücken, „Widgets“ und dann „${stringResource(R.string.app_name)}“ wählen.")
            },
            confirmButton = { TextButton({ explainWidget = false }) { Text("Schließen") } },
        )
    }
    if (confirmLogout) {
        val waiting = app.c.repo.view.collectAsState().value.waiting
        ConfirmDialog(
            "Dieses Gerät abmelden?",
            (if (waiting > 0) "$waiting noch nicht gesendete Änderungen gehen verloren. " else "") +
                "Die Listen werden von diesem Handy gelöscht. Zum Weiternutzen brauchst du einen neuen Kopplungscode.",
            "Abmelden", { confirmLogout = false },
        ) { app.c.logout() }
    }
}

@Composable
private fun VersionRow(label: String, value: String) =
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** Reihenfolge der Kategorien, wie man durch den Laden läuft. Gilt nur auf diesem Handy, bis man sie für alle übernimmt. */
@Composable
fun WalkOrderScreen(app: AppScope, data: Snapshot, store: Store) {
    val prefs = app.c.prefs
    val own = prefs.walkOrders[store.id]
    val order = remember(data.categories, own, store.categoryOrder) { walkOrder(data.categories.values, own ?: store.categoryOrder) }

    Screen(app, "Gangfolge ${store.name}") {
        ScrollBody {
            Text("Ziehe die Kategorien am Griff in die Reihenfolge, in der du durch den Laden läufst.")
            if (!Variant.SOLO) {
                Hint(if (own == null) "Gerade gilt die gemeinsame Reihenfolge. Sobald du etwas verschiebst, bekommt dieses Handy seine eigene." else "Diese Reihenfolge gilt nur auf diesem Handy.")
            }
            ReorderList(
                order, { it.id }, { it.name },
                onOrder = { list -> prefs.walkOrders += store.id to list.filter { !it.fallback }.map { it.id } },
                fixed = { it.fallback },
            ) { category ->
                Text(category.icon, fontSize = 20.sp)
                Text(category.name, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (category.fallback) Hint("immer unten", Modifier.padding(end = 16.dp))
            }
            if (own != null) {
                if (!Variant.SOLO) Button({
                    app.online(then = {
                        prefs.walkOrders -= store.id
                        app.notify("Gilt jetzt für alle Handys ohne eigene Reihenfolge.")
                    }) {
                        patch("/stores/${store.id}", buildJsonObject {
                            put("version", store.version)
                            putJsonArray("categoryOrder") { own.filter { it in data.categories }.forEach { add(JsonPrimitive(it)) } }
                        })
                    }
                }, Modifier.fillMaxWidth()) { Text("Für alle Handys übernehmen") }
                OutlinedButton({ prefs.walkOrders -= store.id }, Modifier.fillMaxWidth()) { Text(if (Variant.SOLO) "Zurück zur Standardreihenfolge" else "Zurück zur gemeinsamen Reihenfolge") }
            }
        }
    }
}

// ---------- Kategorien ----------

private data class CategoryForm(val category: Category?, val parent: Category?, val position: Int)

@Composable
fun CategoriesScreen(app: AppScope, data: Snapshot) {
    var form by remember { mutableStateOf<CategoryForm?>(null) }
    val mains = alphabeticalMains(data.categories.values)
    Screen(app, "Kategorien") {
        ScrollBody {
            Hint("Antippen zum Ändern. Neue Artikel ordnet die App selbst zu, deine Korrekturen merkt sie sich.")
            OutlinedButton({ form = CategoryForm(null, null, mains.size) }) { Text("Neue Kategorie") }
            mains.forEach { main ->
                val subs = alphabeticalSubs(data.categories.values, main.id)
                Panel {
                    LinkRow(main.name, icon = main.icon) { form = CategoryForm(main, null, 0) }
                    subs.forEach { sub ->
                        Box(Modifier.padding(start = 32.dp)) { LinkRow(sub.name, icon = sub.icon) { form = CategoryForm(sub, main, 0) } }
                    }
                    if (!main.fallback) {
                        TextButton({ form = CategoryForm(null, main, subs.size) }, Modifier.padding(start = 36.dp)) { Text("Unterkategorie hinzufügen") }
                    }
                }
            }
        }
    }
    form?.let { CategoryDialog(app, it) { form = null } }
}

@Composable
private fun CategoryDialog(app: AppScope, form: CategoryForm, onDismiss: () -> Unit) {
    val old = form.category
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var icon by remember { mutableStateOf(old?.icon.orEmpty()) }
    var color by remember { mutableStateOf(old?.color ?: form.parent?.color ?: PALETTE[form.position % PALETTE.size]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old != null) "Kategorie ändern" else if (form.parent != null) "Neu unter ${form.parent.name}" else "Neue Kategorie") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(icon, { icon = it.trim().take(16) }, Modifier.weight(1f), label = { Text("Emoji") }, singleLine = true)
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(2.4f), label = { Text("Name") }, singleLine = true)
                }
                ColorPicker(color) { color = it }
                if (old != null && !old.fallback) {
                    TextButton({ app.online(then = onDismiss) { delete("/categories/${old.id}?version=${old.version}") } }) { Text("Kategorie löschen") }
                    Hint("Ihre Artikel wandern nach ${form.parent?.name ?: "Sonstiges"}.")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && icon.isNotBlank(), onClick = {
                app.online(then = onDismiss) {
                    val body = buildJsonObject {
                        put("name", name.trim())
                        put("icon", icon)
                        put("color", color)
                        if (old == null) {
                            put("sortOrder", form.position)
                            form.parent?.let { put("parentId", it.id) }
                        } else {
                            put("version", old.version)
                        }
                    }
                    if (old == null) post("/categories", body) else patch("/categories/${old.id}", body)
                }
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

// ---------- Bekannte Artikel ----------

@Composable
fun ProductsScreen(app: AppScope, data: Snapshot) {
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    val shown = if (query.isBlank()) data.products.values.sortedBy { nameKey(it.name) } else data.matchProducts(query, limit = 100)
    Screen(app, "Bekannte Artikel") {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Suchen") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
        )
        Hint("Diese Artikel schlägt die App beim Eintippen vor. Antippen ändert die Kategorie, Vertippte kannst du löschen.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, bottom = 32.dp)) {
            items(shown, key = { it.id }) { product ->
                val category = data.categories[product.categoryId]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.weight(1f).clickable(onClickLabel = "Kategorie ändern", role = Role.Button) { editing = product.id }.heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(category?.icon.orEmpty(), fontSize = 20.sp)
                        Column(Modifier.weight(1f)) {
                            Text(product.name)
                            Hint(category?.name.orEmpty())
                        }
                    }
                    IconButton({ app.online { delete("/products/${product.id}?version=${product.version}") } }) {
                        Icon(Icons.Filled.Delete, "${product.name} löschen")
                    }
                }
            }
        }
    }
    // Immer der aktuelle Stand: Hat jemand anderes den Artikel gelöscht, schließt sich das Fenster
    editing?.let { data.products[it] }?.let { product -> ProductSheet(app, data, product) { editing = null } }
}

/** Kategorie eines bekannten Artikels ändern. Braucht wie das Löschen eine Verbindung zum Server. */
@Composable
private fun ProductSheet(app: AppScope, data: Snapshot, product: Product, onDismiss: () -> Unit) {
    var category by remember(product.id) {
        mutableStateOf(data.categories[product.categoryId] ?: data.categories.values.first { it.fallback })
    }
    SheetWithFooter(onDismiss, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onDismiss, Modifier.weight(1f)) { Text("Abbrechen") }
            Button({
                if (category.id == product.categoryId) onDismiss() else app.online(then = onDismiss) {
                    patch("/products/${product.id}", buildJsonObject {
                        put("version", product.version)
                        put("categoryId", category.id)
                    })
                }
            }, Modifier.weight(1f)) { Text("Speichern") }
        }
    }) {
        Text(product.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        CategoryPicker(data, category) { category = it }
        Hint("Die Kategorie gilt für diesen Artikel in allen Läden.")
    }
}

// ---------- Geräte ----------

@Composable
fun DevicesScreen(app: AppScope) {
    var devices by remember { mutableStateOf<List<Device>?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var blocking by remember { mutableStateOf<Device?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload, code) {
        app.online { devices = AppJson.decodeFromString(ListSerializer(Device.serializer()), get("/devices")) }
    }

    Screen(app, "Geräte") {
        ScrollBody {
            Button({ app.online { code = AppJson.decodeFromString(PairingCode.serializer(), post("/devices/codes")).code } }) { Text("Neues Handy koppeln") }
            Hint("Ein gesperrtes Gerät verliert sofort den Zugriff. Seine Listen löscht es, sobald es den Server das nächste Mal erreicht.")
            if (devices == null) Text("Geräte werden geladen …")
            devices?.forEach { device ->
                Panel {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(device.name, fontWeight = FontWeight.SemiBold)
                            val seen = shortTime(device.lastSeenAt, System.currentTimeMillis())
                            Hint(
                                listOfNotNull(
                                    "dieses Handy".takeIf { device.current },
                                    "Dienst, darf nur Artikel hinzufügen".takeIf { device.role == "service" },
                                    if (seen == null) "noch nicht benutzt" else "zuletzt aktiv $seen",
                                ).joinToString(" · "),
                            )
                        }
                        if (!device.current) TextButton({ blocking = device }) { Text("Sperren") }
                    }
                }
            }
        }
    }
    blocking?.let { device ->
        ConfirmDialog(
            "„${device.name}“ sperren?", "Der Zugriff endet sofort. Um das Gerät wieder zu nutzen, muss es neu gekoppelt werden.",
            "Sperren", { blocking = null },
        ) { app.online(then = { reload++ }) { delete("/devices/${device.id}") } }
    }
    code?.let {
        AlertDialog(
            onDismissRequest = { code = null },
            title = { Text("Kopplungscode") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(it.chunked(3).joinToString(" "), fontSize = 40.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    Text("Gib ihn auf dem neuen Handy ein, zusammen mit dieser Adresse:")
                    Text(app.c.prefs.serverUrl.orEmpty(), fontWeight = FontWeight.SemiBold)
                    Hint("5 Minuten gültig, einmal verwendbar.")
                }
            },
            confirmButton = { TextButton({ code = null }) { Text("Fertig") } },
        )
    }
}
