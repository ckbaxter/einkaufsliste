package de.ckbaxter.einkaufsliste.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ckbaxter.einkaufsliste.R
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.Tip
import de.ckbaxter.einkaufsliste.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

private const val RECENT_LIMIT = 12
private const val SUGGESTION_LIMIT = 3 // mehr passt mit Angebot und „Auch auf“ nicht über die Tastatur
private const val GESTURE_TIP = "tipp" // Schlüssel der Zeile
private const val TAP_HINT = "antippen = eintragen"

/** Die Liste eines Ladens: Eingabe oben, offene Artikel in Gangfolge, darunter „Zuletzt abgehakt“. */
@Composable
fun ListScreen(app: AppScope, data: Snapshot, store: Store) {
    val repo = app.c.repo
    val entryState = rememberTextFieldState()
    val text = entryState.text.toString()
    var also by rememberSaveable { mutableStateOf(listOf<String>()) } // weitere Läden, gilt nur für den nächsten Artikel
    var offer by rememberSaveable { mutableStateOf<String?>(null) } // Angebot, gilt nur für den nächsten Artikel in diesem Laden
    var price by rememberSaveable { mutableStateOf("") } // Inhalt des Preisfelds, gehört zum Angebot
    val today = rememberToday()
    val typed = remember(data, text) { data.readEntry(text) }
    // Ein mit eingetippter Preis heißt „im Angebot“, ohne gewählten Zeitraum diese Woche
    val offerNow = offer ?: thisWeek(today).takeIf { typed.price != null }
    // Die Karte mit Vorschlägen und Angebot. Geschlossen bleibt sie, bis weitergetippt oder das Feld angetippt wird
    var cardClosed by remember(text) { mutableStateOf(false) }
    val cardOpen = text.isNotBlank() && !cardClosed
    val focusManager = LocalFocusManager.current
    fun closeCard() {
        cardClosed = true
        focusManager.clearFocus() // schließt auch die Tastatur
    }
    var menu by remember { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var missing by rememberSaveable { mutableStateOf<String?>(null) } // Eintrag, den es heute nicht gibt
    var removing by rememberSaveable { mutableStateOf<String?>(null) } // abgehakter Eintrag, zu dem die App vor dem ersten Entfernen fragt
    var asking by remember { mutableStateOf<Line?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var settingCard by rememberSaveable { mutableStateOf(false) }
    val card = app.c.prefs.cards[store.id]
    val context = LocalContext.current
    LaunchedEffect(store.id) {
        app.c.prefs.lastStore = store.id
        app.c.prefs.openedStore(store.id)
    }

    val window = LocalView.current
    if (app.c.prefs.keepScreenOn) {
        DisposableEffect(window) {
            window.keepScreenOn = true
            onDispose { window.keepScreenOn = false }
        }
    }

    // Über das App-Symbol geöffnet: gleich lostippen. Die Tastatur erscheint erst, wenn das Fenster den Fokus hat.
    val entryFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(app.c.typeInto, windowFocused) {
        if (app.c.typeInto != store.id || !windowFocused) return@LaunchedEffect
        entryFocus.requestFocus()
        keyboard?.show()
        app.c.typeInto = null
    }

    val sections = data.sections(store.id, app.c.prefs.walkOrders[store.id] ?: store.categoryOrder, today)
    val missed = data.missedRows(store.id, today)
    val recent = data.recentlyDone(store.id)
    val gestureTip = sections.isNotEmpty() && app.c.prefs.tipDue(Tip.GESTURES)

    // Neues über der obersten sichtbaren Zeile zeigen. Muss vor dem nächsten Zeichnen feststehen, daher keine Coroutine
    val listState = rememberLazyListState()
    var justAdded by remember { mutableStateOf<String?>(null) } // Name des gerade eingetragenen Artikels, bis er in der Liste steht
    val keys = (if (gestureTip) listOf(GESTURE_TIP) else emptyList()) + sections.keys()
    DisposableEffect(keys, justAdded) {
        val added = justAdded?.let { name -> sections.flatMap { it.rows }.firstOrNull { nameKey(it.product.name) == name } }?.item?.id
        val first = listState.firstVisibleItemIndex
        val top = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key as? String
        scrollTarget(keys, top, first == 0 && listState.firstVisibleItemScrollOffset == 0, added)?.let { listState.requestScrollToItem(it) }
        if (added != null) justAdded = null
        onDispose {}
    }

    fun add(entry: Entry) {
        if (entry.name.isEmpty()) return
        if (entry.price != null) app.c.prefs.tipDone(Tip.PRICE)
        val known = data.productByName(nameKey(entry.name))
        val name = known?.name ?: entry.name
        val offered = offer ?: thisWeek(today).takeIf { entry.price != null }
        val cost = (entry.price ?: parsePrice(price)).takeIf { offered != null }
        val (added, present) = data.place(entry.name, entry.quantity, listOf(store.id) + also, offerIn = store.id.takeIf { offered != null })
        val several = added.size + present.size > 1
        entryState.edit { replace(0, length, "") }
        also = emptyList()
        val ops = added.map {
            val here = it.id == store.id
            Op.Add(UUID.randomUUID().toString(), it.id, entry.name, entry.quantity, offer = offered.takeIf { here }, price = cost.takeIf { here })
        }
        if (price.isNotEmpty()) entryFocus.requestFocus() // das Preisfeld verschwindet, weiter geht es mit dem nächsten Artikel
        offer = null
        price = ""
        if (added.any { it.id == store.id }) justAdded = nameKey(name)
        if (ops.isNotEmpty()) repo.change(*ops.toTypedArray())

        val where = listOfNotNull(
            added.takeIf { it.isNotEmpty() }?.let { "Eingetragen: ${it.names()}." },
            present.takeIf { it.isNotEmpty() }?.let { "Steht schon auf: ${it.names()}." },
        ).joinToString(" ")
        if (known == null) {
            val category = suggestCategory(name, data.categories.values) ?: data.categories.values.firstOrNull { it.fallback }
            val message = "$name: ${category?.name.orEmpty()}" + if (several) ". $where" else ""
            // Ein neuer Artikel steht noch nirgends, der erste Eintrag ist also der auf dieser Liste
            app.notify(message, "Kategorie ändern") { editing = ops.first().itemId }
        } else if (several) {
            app.notify("$name: $where")
        } else if (present.isNotEmpty()) {
            app.notify("„$name“ steht schon auf der Liste.")
        }
    }

    fun addTyped(raw: String) = add(data.readEntry(raw.take(100)))

    /** Der Preis steht künftig nur noch im Preisfeld oder gar nicht mehr. */
    fun dropTypedPrice() {
        if (typed.price != null) entryState.edit { replace(0, length, splitPrice(text).first) }
    }

    fun chooseOffer(value: String?) {
        offer = value
        if (value != null) return
        price = ""
        dropTypedPrice()
    }

    fun changePrice(value: String) {
        offer = offerNow
        price = value
        dropTypedPrice()
    }

    /** „Fertig“ im Preisfeld. Gibt es nur ähnliche Artikel, ist offen, welcher gemeint ist: Dann entscheidet ein Tipp auf den Artikel. */
    fun priceDone() {
        val clear = data.productByName(nameKey(typed.name)) != null || data.findProducts(text, typed, 1).isEmpty()
        if (clear) add(typed) else focusManager.clearFocus()
    }

    /** Meldung nach dem Abhaken. „Rückgängig“ öffnet alles wieder, was damit abgehakt wurde. */
    fun offerUndo(row: Line, others: List<Item>) {
        val also = if (others.isEmpty()) "" else ", auch bei ${data.storeNames(others)}"
        app.notify("${row.product.name} abgehakt$also", "Rückgängig") {
            // Der Stand von jetzt: Inzwischen kann ein Eintrag seine ID vom Server bekommen haben oder wieder offen sein
            val items = repo.view.value.data.items
            val done = (listOf(row.item) + others).mapNotNull { old ->
                items[old.id] ?: items.values.firstOrNull { it.storeId == old.storeId && it.productId == old.productId }
            }.filter { it.done }
            repo.change(*done.map { repo.setDone(it, false) }.toTypedArray())
        }
    }

    fun check(row: Line) {
        val others = row.alsoIn
        val everywhere = app.c.prefs.duplicates == "all"
        repo.change(*(listOf(row.item) + if (everywhere) others else emptyList()).map { repo.setDone(it, true) }.toTypedArray())
        // Mit Nachfrage kommt die Meldung erst nach der Antwort, das Blatt würde sie verdecken
        if (others.isNotEmpty() && app.c.prefs.duplicates == "ask") asking = row
        else offerUndo(row, if (everywhere) others else emptyList())
    }

    fun showAgain(id: String) {
        val item = repo.view.value.data.items[id] ?: return
        repo.change(Op.Edit(id, item.version, item, missed = ""))
    }

    fun showTomorrow(row: Line) {
        repo.change(Op.Edit(row.item.id, row.item.version, row.item, missed = LocalDate.now().toString()))
        app.notify("${row.product.name}: morgen wieder", "Rückgängig") { showAgain(row.item.id) }
    }

    Screen(
        app, store.name, status = true, symbol = { StoreTile(store, 32) },
        actions = {
            card?.let {
                IconButton({ openCard(app, context, store, it) { settingCard = true } }) { Icon(painterResource(R.drawable.ic_card), "Kundenkarte zeigen") }
            }
            IconButton({ app.open("suche") }) { Icon(Icons.Filled.Search, "Suchen") }
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(
                    { Text("Liste als Text teilen") }, { menu = false; shareText(context, sections.asText(store.name)) },
                    enabled = sections.isNotEmpty(),
                )
                DropdownMenuItem({ Text(if (card == null) "Kundenkarte einrichten" else "Kundenkarte ändern") }, { menu = false; settingCard = true })
                DropdownMenuItem({ Text("Gangfolge sortieren") }, { menu = false; app.open("order/${store.id}") })
                DropdownMenuItem({ Text("Abgehakte entfernen") }, { menu = false; confirmClear = true }, enabled = recent.isNotEmpty())
                DropdownMenuItem({ Text("Tipps") }, { menu = false; app.open("tipps") })
            }
        },
    ) {
        BackHandler(cardOpen) { closeCard() }
        EntryField(entryState, entryFocus, onFocus = { cardClosed = false }, ::addTyped)
        // Die Karte schwebt über der Liste, damit diese beim Tippen nicht springt
        Box(Modifier.fillMaxSize()) {
            // Was unter der Karte liegt, soll auch TalkBack nicht vorlesen
            Box(if (cardOpen) Modifier.clearAndSetSemantics {} else Modifier) {
                Refreshable(app) {
                    LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 88.dp)) { // Platz für die Meldung
                        if (sections.isEmpty()) {
                            item(key = "leer") { Text(if (missed.isEmpty()) "Alles erledigt." else "Sonst alles erledigt.", Modifier.padding(vertical = 24.dp)) }
                        }
                        if (gestureTip) {
                            item(key = GESTURE_TIP) { GestureTip(onMore = { app.open("tipps") }) { app.c.prefs.tipDone(Tip.GESTURES) } }
                        }
                        sections.forEach { section ->
                            item(key = section.key) { SectionHeader(section.category) }
                            items(section.rows, key = { it.item.id }) { row ->
                                OpenRow(data, row, section.category, today, onCheck = { check(row) }, onEdit = { editing = row.item.id }, onMissed = { missing = row.item.id })
                            }
                        }
                        if (missed.isNotEmpty()) {
                            item(key = "heute-nicht") { MissedHeader() }
                            items(missed, key = { it.item.id }) { row -> MissedRow(row) { showAgain(row.item.id) } }
                        }
                        if (recent.isNotEmpty()) {
                            item(key = "abgehakt") { Heading("Zuletzt abgehakt", Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                            items(if (showAll) recent else recent.take(RECENT_LIMIT), key = { it.item.id }) { row ->
                                val ask = app.c.prefs.tipDue(Tip.SWIPE_DONE)
                                DoneRow(row, ask, onRemove = { if (ask) removing = row.item.id else repo.change(Op.Remove(row.item.id, row.item.version)) }) {
                                    // Ein abgelaufenes Angebot gehört zum vorigen Einkauf und ist hier nicht verpasst
                                    val old = Op.Edit(row.item.id, row.item.version, row.item, offer = "")
                                        .takeIf { offerState(row.item.offer, today) == OfferState.PAST }
                                    repo.change(*listOfNotNull(repo.setDone(row.item, false), old).toTypedArray())
                                }
                            }
                            if (!showAll && recent.size > RECENT_LIMIT) {
                                item(key = "alle") { TextButton({ showAll = true }) { Text("Alle ${recent.size} anzeigen") } }
                            }
                        }
                    }
                }
            }
            if (cardOpen) {
                EntryCard(onClose = ::closeCard) {
                    Suggestions(data, store, text, typed, offerLabel(offerNow, today, typed.price ?: parsePrice(price)), ::add)
                    EntryOptions(
                        data.storeList().filter { it.id != store.id }, also, { also = if (it in also) also - it else also + it },
                    ) { OfferBox(offerNow, today, ::chooseOffer, typed.price?.let(::priceText) ?: price, ::changePrice, ::priceDone) { if (typed.price == null) PriceTip(app.c.prefs) } }
                }
            }
        }
    }

    editing?.let { id ->
        // Bekommt ein neuer Eintrag beim Senden eine andere ID, schließt sich das Blatt
        val row = data.items[id]?.let(data::row)
        if (row != null) ItemSheet(app, data, row) { editing = null } else LaunchedEffect(id) { editing = null }
    }
    missing?.let { id ->
        val row = data.items[id]?.takeIf { !it.done }?.let(data::row)
        if (row != null) MissedSheet(app, data, row, onLater = { showTomorrow(row) }) { missing = null } else LaunchedEffect(id) { missing = null }
    }
    removing?.let { id ->
        val row = data.items[id]?.takeIf { it.done }?.let(data::row)
        if (row == null) LaunchedEffect(id) { removing = null }
        else ConfirmDialog(
            "${row.product.name} entfernen?",
            "Nach links wischen entfernt einen Artikel aus „Zuletzt abgehakt“${if (Variant.SOLO) "" else ", auf allen Handys"}.\n\n" +
                "• Es gibt kein „Rückgängig“.\n• Eine Notiz am Artikel geht verloren.\n• Beim Eintippen wird er weiter vorgeschlagen.\n\n" +
                "Diese Frage kommt nur beim ersten Mal. Danach entfernt Wischen sofort.",
            "Entfernen", { removing = null; app.c.prefs.tipDone(Tip.SWIPE_DONE) },
        ) { repo.change(Op.Remove(row.item.id, row.item.version)) }
    }
    asking?.let { row ->
        DuplicateSheet(app, data, row) { also ->
            asking = null
            offerUndo(row, also)
        }
    }
    if (settingCard) CardSheet(app, store) { settingCard = false }
    if (confirmClear) {
        ConfirmDialog(
            "Abgehakte entfernen?", "Der Bereich „Zuletzt abgehakt“ wird ${if (Variant.SOLO) "" else "für alle Handys "}geleert. Die Artikel bleiben als Vorschläge erhalten.",
            "Entfernen", { confirmClear = false },
        ) { app.online { post("/stores/${store.id}/clear-done") } }
    }
}

fun Snapshot.storeNames(items: List<Item>): String = items.mapNotNull { stores[it.storeId] }.names()

private fun List<Store>.names(): String = joinToString(", ") { it.name }

@Composable
private fun EntryField(state: TextFieldState, focus: FocusRequester, onFocus: () -> Unit, onAdd: (String) -> Unit) = OutlinedTextField(
    state,
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(48.dp).focusRequester(focus)
        .onFocusChanged { if (it.isFocused) onFocus() },
    placeholder = { Text("Artikel eintippen, z. B. Milch 2 l") },
    lineLimits = TextFieldLineLimits.SingleLine,
    // Bei 48 dp Höhe braucht der Text keinen Innenabstand oben und unten, sonst wird er abgeschnitten
    contentPadding = OutlinedTextFieldDefaults.contentPadding(start = 16.dp, top = 0.dp, end = 8.dp, bottom = 0.dp),
    shape = RoundedCornerShape(16.dp),
    colors = OutlinedTextFieldDefaults.colors(
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    ),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    // Die Tastatur bleibt offen, damit sich mehrere Artikel hintereinander eintippen lassen
    onKeyboardAction = { onAdd(state.text.toString()) },
    trailingIcon = {
        FilledIconButton({ onAdd(state.text.toString()) }, Modifier.size(36.dp), enabled = state.text.isNotBlank()) {
            Icon(Icons.Filled.Add, "Hinzufügen", Modifier.size(20.dp))
        }
    },
)

/**
 * Angaben zum eingetippten Artikel: ob er hier im Angebot ist und auf welche weiteren Listen er kommt. Die Läden stehen
 * alphabetisch, ein kürzerer rückt vor, wenn er eine Zeile noch füllt.
 */
@Composable
private fun EntryOptions(
    stores: List<Store>, chosen: List<String>, onToggle: (String) -> Unit, offerBox: @Composable () -> Unit,
) {
    offerBox()
    if (stores.isNotEmpty()) AlsoBox(stores, chosen, onToggle)
}

private class AlsoColors(val back: Color, val border: Color, val ink: Color, val chip: Color, val line: Color, val on: Color, val onInk: Color)

/** Dezentes Blau, damit sich „Auch auf“ vom orangen Angebotsfeld darüber absetzt. */
@Composable
private fun alsoColors() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    AlsoColors(Color(0xFF1B2D42), Color(0xFF4A6C94), Color(0xFFCFE2F8), Color(0xFF111412), Color(0xFF4A6C94), Color(0xFF9CC3F0), Color(0xFF0B2440))
} else {
    AlsoColors(Color(0xFFE6F0FA), Color(0xFF7FA6D4), Color(0xFF17406B), Color.White, Color(0xFF9DBCE0), Color(0xFF2F66A8), Color.White)
}

@Composable
private fun AlsoBox(stores: List<Store>, chosen: List<String>, onToggle: (String) -> Unit) {
    val colors = alsoColors()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp), color = colors.back, contentColor = colors.ink, border = BorderStroke(1.5.dp, colors.border),
    ) {
        // Die Felder reservieren oben und unten schon je 8 dp zum Antippen
        FilledRows(8.dp, Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Text("Auch auf", Modifier.padding(horizontal = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            // Ohne Haken: Er würde das Feld breiter machen, und die Läden sprängen beim Antippen in andere Zeilen
            stores.byName().forEach { store ->
                val on = store.id in chosen
                FilterChip(
                    on, { onToggle(store.id) }, { Text(store.name, maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = colors.chip, labelColor = colors.ink,
                        selectedContainerColor = colors.on, selectedLabelColor = colors.onInk,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true, selected = on, borderColor = colors.line, selectedBorderColor = colors.on, selectedBorderWidth = 1.dp,
                    ),
                )
            }
        }
    }
}

/** Zeilen, die möglichst voll werden, siehe [fillRows]. */
@Composable
private fun FilledRows(gap: Dp, modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { measurables, constraints ->
    val parts = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
    val rows = fillRows(parts.map { it.width }, constraints.maxWidth, gap.roundToPx()).map { row -> row.map(parts::get) }
    val heights = rows.map { row -> row.maxOf { it.height } }
    layout(constraints.maxWidth, heights.sum()) {
        var y = 0
        rows.forEachIndexed { i, row ->
            var x = 0
            row.forEach {
                it.placeRelative(x, y + (heights[i] - it.height) / 2)
                x += it.width + gap.roundToPx()
            }
            y += heights[i]
        }
    }
}

/**
 * Schwebende Karte unter dem Eingabefeld. Die Liste dahinter ist abgedunkelt: Ein Tipp daneben schließt nur die Karte
 * und hakt nichts ab. Reicht die Höhe über der Tastatur nicht, lässt sich die Karte scrollen.
 */
@Composable
private fun EntryCard(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
            .clickable(interactionSource = null, indication = null, onClickLabel = "Vorschläge schließen", onClick = onClose),
    )
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)
            .pointerInput(Unit) { detectTapGestures {} }, // ein Tipp zwischen die Felder schließt die Karte nicht
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp), content = content)
    }
}

/**
 * Bekannte Artikel zum eingetippten Text, der beste umrandet. Antippen setzt sie mit der eingetippten Menge auf die
 * Liste. Gibt es keinen, steht dort der neue Artikel und lässt sich genauso antippen.
 */
@Composable
private fun Suggestions(data: Snapshot, store: Store, text: String, entry: Entry, badge: OfferLabel?, onAdd: (Entry) -> Unit) {
    val found = data.findProducts(text, entry, SUGGESTION_LIMIT)
    if (found.isEmpty()) {
        if (entry.name.isNotEmpty()) {
            SuggestionRow(null, entry.name, listOfNotNull("neu", entry.quantity).joinToString(" · "), badge, TAP_HINT, best = true) { onAdd(entry) }
        }
        return
    }
    val quantity = entry.quantity?.takeIf { nameKey(entry.name) != nameKey(text) }
    found.forEachIndexed { i, product ->
        val present = data.items.values.any { it.storeId == store.id && it.productId == product.id && !it.done }
        SuggestionRow(
            data.categories[product.categoryId]?.icon.orEmpty(), product.name, quantity, badge,
            if (present) "steht drauf" else TAP_HINT.takeIf { i == 0 }, best = i == 0,
        ) { onAdd(Entry(product.name, quantity, entry.price)) }
    }
}

/** Ein Artikel zum Antippen. Ohne [icon] ist er neu und bekommt ein +. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionRow(
    icon: String?, name: String, detail: String?, offer: OfferLabel?, hint: String?, best: Boolean, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val frame = if (best) MaterialTheme.colorScheme.primary else Color.Transparent
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(shape).border(2.dp, frame, shape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon == null) Icon(Icons.Filled.Add, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        else Text(icon, fontSize = 18.sp)
        // Passen Menge und Schild nicht neben den Namen, rutschen sie darunter
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(name)
            detail?.let { Hint(it) }
            offer?.let { OfferBadge(it) }
        }
        hint?.let { Hint(it) }
    }
}

@Composable
private fun SectionHeader(category: Category) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).semantics(mergeDescendants = true) { heading() },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box(Modifier.size(width = 4.dp, height = 18.dp).background(colorOf(category.color), CircleShape))
    Text(category.icon, fontSize = 16.sp)
    Text(category.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

/**
 * 48 dp hoch: niedriger lässt sich das Kästchen im Laden nicht mehr sicher treffen.
 * Zeilen mit Notiz oder „auch bei“ bleiben in dieser Höhe, weil der Text darin 42 dp bzw. 46 dp braucht.
 * Der Hintergrund kommt von der Hauptkategorie [section], damit ein Block auch mit Unterkategorien einfarbig bleibt.
 * Die Unterkategorie steht unter dem Namen, ohne die Zeile höher zu machen: allein etwas kleiner und enger, sonst in
 * der Zeile der Notiz oder neben „auch bei“.
 * Ein Angebot steht als Schild hinter dem Namen, ein langer Name wird dafür gekürzt.
 * Antippen hakt den Artikel über die ganze Breite ab, langes Drücken öffnet das Bearbeiten. Das Kästchen zeigt nur an.
 * Nach links wischen heißt „gibt’s heute nicht“.
 */
@Composable
private fun OpenRow(data: Snapshot, row: Line, section: Category, today: LocalDate, onCheck: () -> Unit, onEdit: () -> Unit, onMissed: () -> Unit) {
    // Erst ab 40 % der Breite, wie unter „Zuletzt abgehakt“
    val swipe = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.4f })
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { swipe.snapTo(SwipeToDismissBoxValue.Settled) }
    SwipeToDismissBox(
        swipe,
        backgroundContent = {
            if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) MissedBackground()
        },
        modifier = Modifier.padding(bottom = 4.dp),
        enableDismissFromStartToEnd = false,
        // Es kommt erst die Auswahl, die Zeile bleibt also stehen
        onDismiss = {
            onMissed()
            scope.launch { swipe.reset() }
        },
    ) { OpenRowContent(data, row, section, today, onCheck, onEdit, onMissed) }
}

@Composable
private fun MissedBackground() = Row(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)).padding(end = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_clock), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Heute nicht", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun OpenRowContent(
    data: Snapshot, row: Line, section: Category, today: LocalDate, onCheck: () -> Unit, onEdit: () -> Unit, onMissed: () -> Unit,
) = Panel(color = tintOf(section.color)) {
    val offer = offerLabel(row.item.offer, today, row.item.price)
    val missed = missedLabel(row.item.missed, today)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .combinedClickable(onClickLabel = "Abhaken", onLongClickLabel = "Bearbeiten", onClick = onCheck, onLongClick = onEdit)
            .semantics {
                contentDescription = listOfNotNull("${row.product.name} abhaken", offer?.spoken, missed).joinToString(", ")
                // TalkBack kann nicht wischen und bekommt dafür eine eigene Aktion
                customActions = listOf(CustomAccessibilityAction("${row.product.name} heute nicht bekommen") { onMissed(); true })
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Ohne Klick-Handler ist das Kästchen nur eine Anzeige, die Zeile darum herum nimmt die Eingabe an
        Checkbox(false, null, Modifier.size(width = 56.dp, height = 48.dp).clearAndSetSemantics {})
        val sub = listOfNotNull(row.category.takeIf { it.parentId != null }?.let { "${it.icon} ${it.name}" }, missed)
            .joinToString(" · ").ifEmpty { null }
        val note = row.item.note
        val compact = sub != null && note == null && row.alsoIn.isEmpty()
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp),
        ) {
            // 22 + 14 sp ergeben genau die 36 dp einer Zeile mit Unterkategorie und passen in die 48 dp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    row.product.name, Modifier.weight(1f, fill = false), fontSize = 17.sp,
                    lineHeight = if (compact) 22.sp else TextUnit.Unspecified,
                    maxLines = if (offer == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                )
                offer?.let { OfferBadge(it, Modifier.clearAndSetSemantics {}) } // die Zeile sagt es schon an
            }
            if (compact) {
                Text(sub!!, fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            note?.let { Hint(listOfNotNull(sub, it).joinToString(" · ")) }
            if (row.alsoIn.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (sub != null && note == null) Hint(sub, Modifier.align(Alignment.CenterVertically))
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ) {
                        Text("auch bei ${data.storeNames(row.alsoIn)}", Modifier.padding(horizontal = 8.dp, vertical = 2.dp), fontSize = 12.sp)
                    }
                }
            }
        }
        row.item.quantity?.let { Text(it, Modifier.padding(end = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun MissedHeader() = Row(
    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).semantics(mergeDescendants = true) { heading() },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Icon(painterResource(R.drawable.ic_clock), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        "Heute nicht bekommen", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Hint("morgen wieder da")
}

/** Grau und ohne Kästchen: Der Pfeil holt den Artikel zurück an seinen Platz. */
@Composable
private fun MissedRow(row: Line, onBack: () -> Unit) = Panel(
    Modifier.padding(bottom = 4.dp), color = MaterialTheme.colorScheme.surfaceVariant,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(row.product.name, Modifier.weight(1f), fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        row.item.quantity?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        IconButton(onBack) {
            Icon(painterResource(R.drawable.ic_undo), "${row.product.name} zurück auf die Liste", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * Nach links wischen entfernt den Eintrag sofort, ohne „Rückgängig“. Nur beim ersten Mal kommt eine Rückfrage ([ask]),
 * dann bleibt die Zeile bis zur Antwort stehen.
 */
@Composable
private fun DoneRow(row: Line, ask: Boolean, onRemove: () -> Unit, onReopen: () -> Unit) {
    // Erst ab 40 % der Breite, damit beim Blättern nichts verloren geht
    val swipe = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.4f })
    val scope = rememberCoroutineScope()
    // Lehnt der Server das Entfernen ab, kommt die Zeile wieder und darf dann nicht weggewischt bleiben
    LaunchedEffect(Unit) { swipe.snapTo(SwipeToDismissBoxValue.Settled) }
    SwipeToDismissBox(
        swipe,
        backgroundContent = {
            if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(end = 16.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.onErrorContainer) }
            }
        },
        enableDismissFromStartToEnd = false,
        onDismiss = {
            onRemove()
            if (ask) scope.launch { swipe.reset() }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).heightIn(min = 48.dp).padding(start = 8.dp)
                // TalkBack kann nicht wischen und bekommt dafür eine eigene Aktion
                .semantics { customActions = listOf(CustomAccessibilityAction("${row.product.name} entfernen") { onRemove(); true }) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(row.category.icon, fontSize = 18.sp)
            Column(Modifier.weight(1f)) {
                Text(row.product.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val time = shortTime(row.item.doneAt, System.currentTimeMillis())
                Hint(listOfNotNull(row.item.quantity, time).joinToString(" · "))
            }
            IconButton(onReopen) { Icon(Icons.Filled.Add, "${row.product.name} wieder auf die Liste", tint = MaterialTheme.colorScheme.primary) }
        }
    }
}
