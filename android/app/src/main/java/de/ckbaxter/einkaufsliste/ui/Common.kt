package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.ApiException
import de.ckbaxter.einkaufsliste.domain.Connection
import de.ckbaxter.einkaufsliste.domain.OfferState
import de.ckbaxter.einkaufsliste.domain.Store
import de.ckbaxter.einkaufsliste.domain.freshness
import de.ckbaxter.einkaufsliste.domain.whiteTextOn
import kotlinx.coroutines.delay
import java.time.LocalDate

fun colorOf(hex: String): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)

/** Kategoriefarbe als Hintergrund: so weit abgeschwächt, dass Text in beiden Designs lesbar bleibt. */
@Composable
fun tintOf(hex: String): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return colorOf(hex).copy(alpha = if (dark) 0.26f else 0.18f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)
}

/** Das heutige Datum. Läuft weiter, damit am Montag aus „% bis So“ von selbst „% vorbei“ wird. */
@Composable
fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now()
            delay(20_000)
        }
    }
    return today
}

/** Hintergrund und Schrift für „im Angebot“. */
@Composable
fun offerColors(): Pair<Color, Color> =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFFB77A) to Color(0xFF3B1D00) else Color(0xFF9A4A00) to Color.White

/** Farben der Auswahl „% Angebot“ beim Eintippen, passend zum Schild. */
@Composable
fun offerChipColors(): SelectableChipColors {
    val (back, front) = offerColors()
    return FilterChipDefaults.filterChipColors(selectedContainerColor = back, selectedLabelColor = front, selectedLeadingIconColor = front)
}

/** Schild hinter dem Namen, z. B. „% bis So“. Höchstens 20 dp hoch, damit die Zeile gleich hoch bleibt. */
@Composable
fun OfferBadge(state: OfferState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val (back, front) = when (state) {
        OfferState.OPEN, OfferState.NOW -> offerColors()
        OfferState.NEXT -> Color.Transparent to scheme.onSurfaceVariant
        OfferState.PAST -> if (dark) Color(0xFF4A524C) to Color(0xFFEEF1EC) else Color(0xFF5F6561) to Color.White
    }
    BadgeText(
        state.badge, back, front,
        modifier.border(1.5.dp, if (state == OfferState.NEXT) front else Color.Transparent, BadgeShape),
        if (state == OfferState.OPEN) 5.dp else 8.dp,
    )
}

/** Schild in der Übersicht, z. B. „3 Angebote“. */
@Composable
fun OfferCount(count: Int) {
    val (back, front) = offerColors()
    BadgeText(if (count == 1) "1 Angebot" else "$count Angebote", back, front)
}

private val BadgeShape = RoundedCornerShape(10.dp)

@Composable
private fun BadgeText(text: String, back: Color, front: Color, modifier: Modifier = Modifier, side: Dp = 8.dp) {
    Text(
        text, Modifier.background(back, BadgeShape).then(modifier).padding(horizontal = side, vertical = 2.dp),
        color = front, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
    )
}

fun Throwable.userMessage(): String = when {
    this is ApiException && code == "version_conflict" -> "Das wurde inzwischen geändert und neu geladen. Bitte noch einmal versuchen."
    this is ApiException -> message.orEmpty()
    Variant.SOLO -> "Das hat nicht geklappt. Bitte noch einmal versuchen."
    else -> "Keine Verbindung zum Server. Diese Änderung geht nur online."
}

/** Bildschirm mit Titelzeile. [status] zeigt darunter den Abgleich, [symbol] steht links vom Titel (höchstens 40 dp hoch). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(
    app: AppScope,
    title: String,
    status: Boolean = false,
    back: Boolean = true,
    symbol: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    symbol?.let { Box(Modifier.clearAndSetSemantics {}) { it() } } // nur Schmuck, der Name steht daneben
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        if (status) StatusLine(app)
                    }
                }
            },
            navigationIcon = {
                if (back) IconButton(onClick = app::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            },
            actions = actions,
        )
    },
    floatingActionButton = fab,
    snackbarHost = { SnackbarHost(app.snackbar) },
) { pad -> Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(), content = content) }

/** Inhalt zum Scrollen mit den üblichen Abständen. */
@Composable
fun ScrollBody(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** „● synchron · Stand 16:12“. Die Uhr läuft weiter, damit „evtl. veraltet“ rechtzeitig erscheint. */
@Composable
fun StatusLine(app: AppScope, modifier: Modifier = Modifier) {
    val view by app.c.repo.view.collectAsState()
    val connection by app.c.repo.connection.collectAsState()
    if (Variant.SOLO) {
        // Ohne Server gibt es nichts abzugleichen. Zu melden ist nur, wenn das Speichern nicht klappt.
        val problem = app.c.api.problem.takeIf { connection == Connection.OFFLINE } ?: return
        Text(problem, modifier, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.error)
        return
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(view, connection) {
        while (true) {
            now = System.currentTimeMillis()
            delay(20_000)
        }
    }
    val state = freshness(connection, view.data.syncedAt, view.waiting, now)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val dot = when {
        connection == Connection.OFFLINE -> if (dark) Color(0xFFFFB068) else Color(0xFFB45309)
        connection == Connection.CONNECTING -> MaterialTheme.colorScheme.onSurfaceVariant
        state.stale -> if (dark) Color(0xFFF2D35E) else Color(0xFF8A6A00)
        else -> MaterialTheme.colorScheme.primary
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(state.text, fontSize = 12.sp, lineHeight = 16.sp, color = if (connection == Connection.OFFLINE) dot else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(top = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(
    modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = color,
    contentColor = MaterialTheme.colorScheme.onSurface,
) { Column(content = content) }

/** Zeile, die zu einem weiteren Bildschirm führt oder eine Aktion auslöst. */
@Composable
fun LinkRow(title: String, detail: String? = null, icon: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    icon?.let { Text(it, fontSize = 20.sp) }
    Column(Modifier.weight(1f)) {
        Text(title)
        detail?.let { Hint(it) }
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Zeile mit Schalter. Schaltet auf der ganzen Breite um. */
@Composable
fun SwitchRow(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title)
        Hint(detail)
    }
    Switch(on, null)
}

/** Auswahl aus wenigen Möglichkeiten nebeneinander. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Choice(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (key, label) ->
            SegmentedButton(
                selected = key == selected,
                onClick = { onSelect(key) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) { Text(label, maxLines = 1) }
        }
    }

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
)

/** Logo eines Ladens. Ohne Logo, oder solange es noch nicht geladen ist, der Anfangsbuchstabe. */
@Composable
fun StoreTile(store: Store, size: Int = 48) {
    val images by LocalContainer.current.logos.images.collectAsState()
    val image = store.logo?.let(images::get)
    if (image != null) LogoTile(image, size) else LetterTile(store.name, store.color, size)
}

/** Immer auf weißem Grund, damit auch dunkle Logos im dunklen Design zu erkennen sind. */
@Composable
fun LogoTile(image: ImageBitmap, size: Int = 48) {
    val shape = RoundedCornerShape((size / 3.4f).dp)
    Image(
        image, null,
        Modifier.size(size.dp).background(Color.White, shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding((size / 12f).dp).clip(RoundedCornerShape((size / 5f).dp)),
        contentScale = ContentScale.Fit,
    )
}

/** Farbiges Quadrat mit dem Anfangsbuchstaben eines Ladens. */
@Composable
fun LetterTile(name: String, color: String, size: Int = 48) {
    Box(
        Modifier.size(size.dp).background(colorOf(color), RoundedCornerShape((size / 3.4f).dp)),
        contentAlignment = Alignment.Center,
    ) {
        val text = if (runCatching { whiteTextOn(color) }.getOrDefault(true)) Color.White else Color.Black
        Text(name.take(1).uppercase(), color = text, fontWeight = FontWeight.Bold, fontSize = (size / 2.4f).sp)
    }
}

val PALETTE = listOf(
    "#C62828", "#D9480F", "#B08900", "#3D8B40", "#2E7D5B", "#0C8599", "#1565C0", "#3949AB",
    "#7B1FA2", "#C2255C", "#8B4513", "#607D8B",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: String, onSelect: (String) -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    val colors = if (PALETTE.any { it.equals(selected, ignoreCase = true) }) PALETTE else PALETTE + selected
    colors.forEachIndexed { i, hex ->
        val chosen = hex.equals(selected, ignoreCase = true)
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .selectable(chosen, role = Role.RadioButton) { onSelect(hex) }
                .semantics { contentDescription = "Farbe ${i + 1}" }
                .padding(6.dp).background(colorOf(hex), CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (chosen) Icon(Icons.Filled.Check, null, tint = if (whiteTextOn(hex)) Color.White else Color.Black) }
    }
}

private val ROW_HEIGHT = 56.dp

/**
 * Liste zum Sortieren: Am Griff links ziehen. Einträge, für die [fixed] gilt, bleiben stehen.
 * [onOrder] bekommt nach dem Loslassen die neue Reihenfolge.
 */
@Composable
fun <T> ReorderList(
    items: List<T>,
    key: (T) -> String,
    name: (T) -> String,
    onOrder: (List<T>) -> Unit,
    fixed: (T) -> Boolean = { false },
    row: @Composable RowScope.(T) -> Unit,
) {
    var order by remember(items) { mutableStateOf(items) }
    var dragged by remember(items) { mutableStateOf<String?>(null) }
    var offset by remember(items) { mutableFloatStateOf(0f) }
    val height = with(LocalDensity.current) { ROW_HEIGHT.toPx() }

    fun move(id: String, step: Int): Boolean {
        val from = order.indexOfFirst { key(it) == id }
        val to = from + step
        if (from < 0 || to !in order.indices || fixed(order[to])) return false
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }

    Panel {
        order.forEach { item ->
            val id = key(item)
            key(id) {
                val active = dragged == id
                Row(
                    Modifier.fillMaxWidth().height(ROW_HEIGHT)
                        .zIndex(if (active) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (active) offset else 0f
                            shadowElevation = if (active) 8.dp.toPx() else 0f
                        }
                        .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (fixed(item)) {
                        Spacer(Modifier.width(56.dp))
                    } else {
                        Box(
                            Modifier.size(56.dp)
                                .pointerInput(items, id) {
                                    detectDragGestures(
                                        onDragStart = { dragged = id; offset = 0f },
                                        onDragEnd = { dragged = null; if (order != items) onOrder(order) },
                                        onDragCancel = { dragged = null; order = items },
                                    ) { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                        while (offset > height / 2 && move(id, 1)) offset -= height
                                        while (offset < -height / 2 && move(id, -1)) offset += height
                                    }
                                }
                                .semantics {
                                    contentDescription = "${name(item)} verschieben"
                                    customActions = listOf(
                                        CustomAccessibilityAction("Nach oben") { move(id, -1).also { if (it) onOrder(order) } },
                                        CustomAccessibilityAction("Nach unten") { move(id, 1).also { if (it) onOrder(order) } },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Menu, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    row(item)
                }
            }
        }
    }
}
