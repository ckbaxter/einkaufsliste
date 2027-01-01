package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.Tip
import de.ckbaxter.einkaufsliste.domain.*
import java.time.LocalDate
import java.time.YearMonth

/** Helle Fläche und Schrift darauf, passend zum Schild „im Angebot“. */
@Composable
private fun offerBoxColors(): Pair<Color, Color> =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF45290F) to Color(0xFFFFDCC2) else Color(0xFFFFE7D3) to Color(0xFF3B1D00)

/**
 * Hervorgehobenes Feld beim Eintippen: Ist der Artikel im Angebot, und wie lange? Ein Tipp genügt, noch einmal antippen
 * nimmt die Auswahl zurück. Erst mit einem Zeitraum erscheint das Feld für den Preis, er ist freiwillig. Passen die Schaltflächen nicht nebeneinander, brechen sie um.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfferBox(
    offer: String?, today: LocalDate, onOffer: (String?) -> Unit,
    price: String, onPrice: (String) -> Unit, onPriceDone: () -> Unit, tip: @Composable () -> Unit = {},
) {
    var dating by rememberSaveable { mutableStateOf(false) }
    val (back, front) = offerBoxColors()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 6.dp, bottom = 4.dp),
        shape = RoundedCornerShape(16.dp), color = back, contentColor = front, border = BorderStroke(1.5.dp, offerColors().first),
    ) {
        // Die Schaltflächen reservieren oben und unten schon je 4 dp zum Antippen
        Column(Modifier.padding(horizontal = 8.dp).padding(top = 6.dp, bottom = 3.dp)) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("% Angebot", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    offerStatus(offer, today), Modifier.weight(1f).padding(start = 8.dp), fontSize = 12.sp, lineHeight = 16.sp,
                    textAlign = if (offer == null) TextAlign.End else null,
                )
                if (offer != null) PriceField(price, onPrice, onPriceDone)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                offerChoices(today).forEach { (value, label) ->
                    OfferButton(label.replace("Woche", "Wo."), label, offer == value) { onOffer(value.takeIf { it != offer }) }
                }
                val span = offerSpan(offer)?.takeIf { isCustomOffer(offer) }
                val dates = span?.let { offerDates(it, today) }
                OfferButton(dates ?: "Datum", dates?.let { "Datum: $it" } ?: "Datum", span != null, calendar = true) {
                    if (span == null) dating = true else onOffer(null)
                }
            }
            if (offer != null) tip()
        }
    }
    if (dating) OfferDates(null, today, { dating = false }) { onOffer(it) }
}

/** Verrät, dass der Preis auch ohne das Preisfeld geht. Kommt nur die ersten Male, siehe [Prefs.priceTipShown]. */
@Composable
fun PriceTip(prefs: Prefs) {
    // Beim Erscheinen entschieden, damit der Tipp beim letzten Mal nicht gleich wieder verschwindet
    val due = rememberSaveable { prefs.tipDue(Tip.PRICE) }
    var counted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (due && !counted) prefs.priceTipShown()
        counted = true
    }
    if (due) Text("Tipp: Preis gleich mit angeben, z. B. „Butter 1,49“", Modifier.padding(horizontal = 4.dp, vertical = 4.dp), fontSize = 13.sp, lineHeight = 18.sp)
}

@Composable
private fun PriceField(price: String, onPrice: (String) -> Unit, onDone: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        price, { if (isPriceInput(it)) onPrice(it) },
        Modifier.width(112.dp).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Angebotspreis in Euro, freiwillig" },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        cursorBrush = SolidColor(offerColors().first),
    ) { input ->
        Row(
            Modifier.heightIn(min = 40.dp).background(scheme.surface, RoundedCornerShape(10.dp))
                .border(if (focused) 2.dp else 1.dp, offerColors().first, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), Alignment.CenterStart) {
                if (price.isEmpty()) Text("Preis", Modifier.clearAndSetSemantics {}, color = scheme.onSurfaceVariant, fontSize = 14.sp)
                input()
            }
            Text("€", Modifier.clearAndSetSemantics {}, color = scheme.onSurface)
        }
    }
}

@Composable
private fun OfferButton(text: String, spoken: String, on: Boolean, calendar: Boolean = false, onClick: () -> Unit) {
    val (strong, onStrong) = offerColors()
    Surface(
        on, onClick, Modifier.semantics { contentDescription = spoken },
        shape = RoundedCornerShape(10.dp),
        color = if (on) strong else MaterialTheme.colorScheme.surface,
        contentColor = if (on) onStrong else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, strong),
    ) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 9.dp).clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (calendar && !on) Icon(Icons.Filled.DateRange, null, Modifier.size(14.dp))
            Text(text, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else null, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * Kalender für ein Angebot mit Datum. „Bis“ ist Pflicht und zuerst gewählt, ohne „Von“ gilt es ab sofort. Nach „Von“
 * geht es von selbst mit „Bis“ weiter. [onPick] bekommt den Wert zum Speichern.
 */
@Composable
fun OfferDates(current: String?, today: LocalDate, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val old = remember { offerSpan(current)?.takeIf { it.to >= today } }
    var from by remember { mutableStateOf(old?.from) }
    var to by remember { mutableStateOf(old?.to) }
    var choosingFrom by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.from(old?.to ?: today)) }

    fun pick(day: LocalDate) {
        if (choosingFrom) {
            from = day
            if (to?.let { it < day } == true) to = null
            choosingFrom = false
        } else to = day
    }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 340.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField("Von", from?.withWeekday ?: "ab sofort", choosingFrom, Modifier.weight(1f)) { choosingFrom = true }
                    DateField("Bis", to?.withWeekday ?: "wählen", !choosingFrom, Modifier.weight(1f)) { choosingFrom = false }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ month = month.minusMonths(1) }, enabled = month > YearMonth.from(today)) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Voriger Monat")
                    }
                    Text(
                        "${MONTHS[month.monthValue - 1]} ${month.year}", Modifier.weight(1f),
                        textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                    )
                    IconButton({ month = month.plusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Nächster Monat") }
                }
                Column {
                    Row(Modifier.clearAndSetSemantics {}) {
                        listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So").forEach {
                            Box(Modifier.weight(1f), Alignment.Center) { Hint(it) }
                        }
                    }
                    monthWeeks(month).forEach { week ->
                        Row {
                            week.forEach { day ->
                                Box(Modifier.weight(1f).height(40.dp), Alignment.Center) {
                                    if (day != null) {
                                        val first = if (choosingFrom) today else from?.takeIf { it > today } ?: today
                                        Day(day, from, to, enabled = day >= first) { pick(day) }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (from == null) Hint("Ohne „Von“: ab sofort", Modifier.weight(1f))
                    else Box(Modifier.weight(1f)) { TextButton({ from = null }) { Text("Ab sofort") } }
                    TextButton(onDismiss) { Text("Abbrechen") }
                    TextButton({
                        to?.let { onPick(OfferSpan(from ?: today, it).value) }
                        onDismiss()
                    }, enabled = to != null) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun DateField(label: String, value: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) = Surface(
    active, onClick, modifier.semantics { contentDescription = "$label: $value" },
    shape = RoundedCornerShape(12.dp), color = Color.Transparent,
    border = if (active) BorderStroke(2.dp, offerColors().first) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).clearAndSetSemantics {}) {
        Hint(label)
        Text(value, fontSize = 18.sp, lineHeight = 24.sp, maxLines = 1)
    }
}

@Composable
private fun Day(day: LocalDate, from: LocalDate?, to: LocalDate?, enabled: Boolean, onClick: () -> Unit) {
    val (strong, onStrong) = offerColors()
    val (soft, onSoft) = offerBoxColors()
    val end = day == from || day == to
    val between = from != null && to != null && day > from && day < to
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().clip(if (between) RoundedCornerShape(0.dp) else CircleShape)
            .background(if (end) strong else if (between) soft else Color.Transparent)
            .selectable(end || between, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = day.spoken },
        Alignment.Center,
    ) {
        Text(
            "${day.dayOfMonth}", Modifier.clearAndSetSemantics {}, fontSize = 14.sp, fontWeight = if (end) FontWeight.Bold else null,
            color = when {
                end -> onStrong
                between -> onSoft
                enabled -> scheme.onSurface
                else -> scheme.onSurface.copy(alpha = 0.38f)
            },
        )
    }
}
