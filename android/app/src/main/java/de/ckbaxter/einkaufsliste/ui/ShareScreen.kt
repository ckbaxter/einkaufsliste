package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.SharedText
import de.ckbaxter.einkaufsliste.data.AppJson
import de.ckbaxter.einkaufsliste.domain.*
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

private val LINES = ListSerializer(SharedLine.serializer())
private val LinesSaver = Saver<List<SharedLine>, String>(
    save = { AppJson.encodeToString(LINES, it) },
    restore = { AppJson.decodeFromString(LINES, it) },
)

/** Text aus einer anderen App: Zeilen auswählen und auf eine Liste setzen. */
@Composable
fun ShareScreen(app: AppScope, data: Snapshot, shared: SharedText) {
    var lines by rememberSaveable(shared.id, stateSaver = LinesSaver) { mutableStateOf(sharedLines(shared.text)) }
    var picked by rememberSaveable(shared.id) { mutableStateOf<String?>(null) }
    var editing by rememberSaveable(shared.id) { mutableStateOf<Int?>(null) }
    val stores = data.storeList()
    val store = data.stores[picked] ?: data.quickStores(app.c.prefs.recentStores.value, limit = 1).firstOrNull()

    fun change(index: Int, line: SharedLine) {
        lines = lines.toMutableList().also { it[index] = line }
    }

    Screen(app, "Artikel übernehmen") {
        if (store == null || lines.isEmpty()) {
            Text(
                if (store == null) "Es gibt noch keine Läden. Lege erst einen an und teile den Text dann noch einmal."
                else "In diesem Text stehen keine Artikel. Teile die Zutaten selbst, nicht nur den Link zur Seite.",
                Modifier.padding(16.dp),
            )
            return@Screen
        }
        val chosen = data.chosen(lines, store.id)
        val count = chosen.count { it }

        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Auf welche Liste?", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stores.forEach { FilterChip(it.id == store.id, { picked = it.id }, { Text(it.name) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count von ${lines.size} ausgewählt", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                val all = count == lines.size
                TextButton({ lines = lines.map { it.copy(chosen = !all) } }) { Text(if (all) "Keine auswählen" else "Alle auswählen") }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            itemsIndexed(lines) { index, line ->
                LineRow(data, line, chosen[index], data.isOpen(line.name, store.id), { change(index, line.copy(chosen = !chosen[index])) }) {
                    editing = index
                }
            }
            item { Hint("Antippen wählt aus oder ab, langes Drücken ändert Name und Menge.", Modifier.padding(top = 8.dp)) }
        }
        Button({
            val ops = lines.filterIndexed { i, _ -> chosen[i] }
                .map { Op.Add(UUID.randomUUID().toString(), store.id, it.name, it.quantity, note = it.note) }
            app.c.repo.change(*ops.toTypedArray())
            app.openList(store.id)
            app.notify(if (count == 1) "1 Artikel eingetragen." else "$count Artikel eingetragen.")
        }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), enabled = count > 0) {
            Text("$count Artikel auf ${store.name} setzen")
        }
    }

    editing?.let { index ->
        val line = lines.getOrNull(index)
        if (line != null) LineDialog(line, { editing = null }) { change(index, it) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LineRow(data: Snapshot, line: SharedLine, on: Boolean, open: Boolean, onToggle: () -> Unit, onEdit: () -> Unit) =
    Panel(Modifier.padding(bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .combinedClickable(onLongClickLabel = "Ändern", onClick = onToggle, onLongClick = onEdit)
                .semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(on)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(on, null, Modifier.size(width = 56.dp, height = 48.dp))
            Column(Modifier.weight(1f).padding(end = 12.dp, top = 6.dp, bottom = 6.dp)) {
                val product = data.productByName(nameKey(line.name))
                val category = if (product != null) data.categories[product.categoryId] else suggestCategory(line.name, data.categories.values)
                Text(product?.name ?: line.name)
                val detail = listOfNotNull(
                    if (open) "steht schon auf der Liste" else category?.let { "${it.icon} ${it.name}" },
                    line.note,
                )
                if (detail.isNotEmpty()) Hint(detail.joinToString(" · "))
            }
            line.quantity?.let { Text(it, Modifier.padding(end = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

@Composable
private fun LineDialog(line: SharedLine, onDismiss: () -> Unit, onSave: (SharedLine) -> Unit) {
    var name by rememberSaveable { mutableStateOf(line.name) }
    var quantity by rememberSaveable { mutableStateOf(line.quantity.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Artikel ändern") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(quantity, { quantity = it.take(20) }, label = { Text("Menge") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton({
                onSave(line.copy(name = cleanName(name), quantity = quantity.trim().ifEmpty { null }, chosen = true))
                onDismiss()
            }, enabled = name.isNotBlank()) { Text("Übernehmen") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}
