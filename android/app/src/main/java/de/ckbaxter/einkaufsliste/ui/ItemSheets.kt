package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.data.Tip
import de.ckbaxter.einkaufsliste.domain.*
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Wie [Sheet], aber die Schaltflächen bleiben unten stehen, auch wenn die Tastatur den Inhalt verdrängt. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetWithFooter(
    onDismiss: () -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    Column(
        Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        footer()
    }
}

/** Eintrag bearbeiten: Name, Menge, Notiz, Angebot, Laden und Kategorie. Geht auch offline. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemSheet(app: AppScope, data: Snapshot, row: Line, onDismiss: () -> Unit) {
    val item = row.item
    var name by remember { mutableStateOf(row.product.name) }
    var quantity by remember { mutableStateOf(item.quantity.orEmpty()) }
    var note by remember { mutableStateOf(item.note.orEmpty()) }
    var savedNote by remember { mutableStateOf(item.note.orEmpty()) }
    var noteFocused by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf(row.category) }
    var storeId by remember { mutableStateOf(item.storeId) }
    var offer by remember { mutableStateOf(item.offer) }
    var price by remember { mutableStateOf(item.price?.let(::priceText).orEmpty()) }
    var dating by remember { mutableStateOf(false) }
    val today = rememberToday()
    val focus = LocalFocusManager.current

    // Die Notiz wird gespeichert, sobald das Feld verlassen wird (auch über „Fertig“ der Tastatur).
    fun saveNote() {
        val text = note.trim()
        if (text == savedNote) return
        savedNote = text
        app.c.repo.change(Op.Edit(item.id, item.version, item, note = text))
    }

    val product = data.productByName(nameKey(name))
    val target = data.stores[storeId]?.takeIf { it.id != item.storeId } // anderer Laden: verschieben
    val taken = target == null && product != null && product.id != row.product.id &&
        data.items.values.any { it.storeId == item.storeId && it.productId == product.id }
    val alreadyThere = target != null && product != null &&
        data.items.values.any { it.storeId == target.id && it.productId == product.id && !it.done }

    fun move(to: Store) {
        savedNote = note.trim() // zieht mit um, das Feld muss sie nicht mehr selbst speichern
        app.c.repo.change(
            Op.Move(
                item.id, item.version, UUID.randomUUID().toString(), to.id, cleanName(name),
                quantity = quantity.trim().ifEmpty { null },
                note = note.trim().ifEmpty { null },
                // Ein bekannter Artikel behält seine Kategorie, wenn sie hier niemand geändert hat
                categoryId = category.id.takeIf { it != row.category.id || product == null },
                offer = offer,
                price = parsePrice(price).takeIf { offer != null },
            ),
        )
        app.notify("${cleanName(name)} steht jetzt auf der Liste ${to.name}.")
    }

    SheetWithFooter(onDismiss, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({
                app.c.repo.change(Op.Remove(item.id, item.version))
                onDismiss()
            }, Modifier.weight(1f)) { Text("Entfernen") }
            if (target != null) {
                Button({
                    move(target)
                    onDismiss()
                }, Modifier.weight(1f), enabled = name.isNotBlank() && !alreadyThere) { Text("Verschieben") }
            } else Button({
                val edit = Op.Edit(
                    item.id, item.version, item,
                    name = cleanName(name).takeIf { nameKey(it) != nameKey(row.product.name) },
                    quantity = quantity.trim().takeIf { it != item.quantity.orEmpty() },
                    note = note.trim().takeIf { it != savedNote },
                    categoryId = category.id.takeIf { it != row.category.id },
                    offer = offer.orEmpty().takeIf { it != item.offer.orEmpty() },
                    price = parsePrice(price).takeIf { offer != null }.orEmpty().takeIf { it != item.price.orEmpty() },
                )
                if (listOf(edit.name, edit.quantity, edit.note, edit.categoryId, edit.offer, edit.price).any { it != null }) app.c.repo.change(edit)
                onDismiss()
            }, Modifier.weight(1f), enabled = name.isNotBlank() && !taken) { Text("Speichern") }
        }
    }) {
        Text("Artikel bearbeiten", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
            isError = taken, supportingText = if (taken) { { Text("Steht schon auf dieser Liste oder unter „Zuletzt abgehakt“.") } } else null,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(quantity, { quantity = it.take(20) }, Modifier.weight(1f), label = { Text("Menge") }, singleLine = true)
            OutlinedTextField(
                note, { note = it.take(200) },
                Modifier.weight(2f).onFocusChanged { state ->
                    if (noteFocused && !state.isFocused) saveNote()
                    noteFocused = state.isFocused
                },
                label = { Text("Notiz") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            )
        }
        Text("Angebot", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(offer == null, { offer = null }, { Text("Kein Angebot") })
            offerChoices(today).forEach { (value, label) -> FilterChip(offer == value, { offer = value }, { Text(label) }) }
            val span = offerSpan(offer)?.takeIf { isCustomOffer(offer) }
            FilterChip(span != null, { dating = true }, { Text(span?.let { "Datum: ${offerDates(it, today)}" } ?: "Datum") })
        }
        if (dating) OfferDates(offer.takeIf(::isCustomOffer), today, { dating = false }) { offer = it }
        offerHint(offer, today)?.let { Hint(it) }
        if (offer != null) {
            OutlinedTextField(
                price, { if (isPriceInput(it)) price = it }, Modifier.width(200.dp), label = { Text("Preis (freiwillig)") },
                suffix = { Text("€") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            )
        }
        if (data.stores.size > 1) {
            Text("Laden", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.storeList().forEach {
                    FilterChip(it.id == storeId, {
                        // Ein Angebot gilt nur in seinem Laden
                        if (it.id != storeId) {
                            offer = item.offer.takeIf { _ -> it.id == item.storeId }
                            price = item.price?.takeIf { _ -> it.id == item.storeId }?.let(::priceText).orEmpty()
                        }
                        storeId = it.id
                    }, { Text(it.name) })
                }
            }
            if (target != null) {
                val from = data.stores[item.storeId]?.name.orEmpty()
                Hint(
                    if (alreadyThere) "Steht bei ${target.name} schon auf der Liste. Willst du ihn hier nicht mehr, wähle „Entfernen“."
                    else "Wird von $from zu ${target.name} verschoben. Menge und Notiz ziehen mit um, ein Angebot nicht.",
                )
            }
        }
        CategoryPicker(data, category) { category = it }
        Hint("Die Kategorie gilt für diesen Artikel in allen Läden.")
    }
}

/** Hauptkategorien, darunter die Unterkategorien der gewählten. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(data: Snapshot, selected: Category, onSelect: (Category) -> Unit) {
    val main = data.mainCategory(selected)
    val subs = alphabeticalSubs(data.categories.values, main.id)

    @Composable
    fun chip(category: Category, active: Boolean) =
        FilterChip(active, { onSelect(category) }, { Text("${category.icon} ${category.name}") })

    Text("Kategorie", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        alphabeticalMains(data.categories.values).forEach { chip(it, it.id == main.id) }
    }
    if (subs.isNotEmpty()) {
        Text("Genauer (optional)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { subs.forEach { chip(it, it.id == selected.id) } }
    }
}

/**
 * Der Artikel ist hier schon abgehakt und steht noch auf anderen Listen: dort auch abhaken?
 * [onClose] bekommt die Einträge, die dabei zusätzlich abgehakt wurden.
 */
@Composable
fun DuplicateSheet(app: AppScope, data: Snapshot, row: Line, onClose: (List<Item>) -> Unit) {
    val onDismiss = { onClose(emptyList()) }
    val repo = app.c.repo
    // Immer den aktuellen Stand nehmen: Jemand anderes kann inzwischen auch abgehakt haben
    val others = row.alsoIn.mapNotNull { data.items[it.id] }.filter { !it.done }
    var chosen by remember { mutableStateOf(row.alsoIn.map { it.id }.toSet()) }
    if (others.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    Sheet(onDismiss) {
        Text("${row.product.name} auch woanders abhaken?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Der Artikel steht noch auf ${if (others.size == 1) "einer anderen Liste" else "${others.size} anderen Listen"}.")
        others.forEach { item ->
            val store = data.stores[item.storeId] ?: return@forEach
            val on = item.id in chosen
            Panel {
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(on, role = Role.Checkbox) { chosen = if (it) chosen + item.id else chosen - item.id }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(on, null)
                    StoreTile(store, 32)
                    Text(store.name, Modifier.weight(1f))
                    item.quantity?.let { Hint(it) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onDismiss, Modifier.weight(1f)) { Text("Nur hier") }
            Button({
                val also = others.filter { it.id in chosen }
                repo.change(*also.map { repo.setDone(it, true) }.toTypedArray())
                onClose(also)
            }, Modifier.weight(1f), enabled = others.any { it.id in chosen }) { Text("Auch abhaken") }
        }
        Hint("Immer überall oder nie abhaken: in den Einstellungen festlegen.")
    }
}

/** Diesen Artikel gibt es heute nicht: morgen wieder zeigen oder in einem anderen Laden kaufen. Geht auch offline. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MissedSheet(app: AppScope, data: Snapshot, row: Line, onLater: () -> Unit, onDismiss: () -> Unit) {
    val item = row.item
    val others = data.storeList().filter { it.id != item.storeId }.byName()
    val there = row.alsoIn.map { it.storeId }
    val explain = rememberSaveable { app.c.prefs.tipDue(Tip.SWIPE_OPEN) } // bleibt beim Drehen des Handys stehen
    LaunchedEffect(Unit) { app.c.prefs.tipDone(Tip.SWIPE_OPEN) }
    Sheet(onDismiss) {
        Text("${row.product.name}: heute nicht bekommen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (explain) MissedTip()
        Panel {
            LinkRow("Morgen wieder zeigen", "Bis dahin steht der Artikel unten in der Liste") {
                onLater()
                onDismiss()
            }
        }
        if (others.isNotEmpty()) {
            Text("Oder in anderen Laden verschieben", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                others.forEach { store ->
                    AssistChip({
                        app.c.repo.change(
                            Op.Move(item.id, item.version, UUID.randomUUID().toString(), store.id, row.product.name, item.quantity, item.note),
                        )
                        app.notify("${row.product.name} steht jetzt auf der Liste ${store.name}.")
                        onDismiss()
                    }, { Text(store.name) }, enabled = store.id !in there)
                }
            }
            Hint(
                "Menge und Notiz ziehen mit um." +
                    if (there.isEmpty()) "" else " Steht schon auf: ${data.storeNames(row.alsoIn)}.",
            )
        }
    }
}
