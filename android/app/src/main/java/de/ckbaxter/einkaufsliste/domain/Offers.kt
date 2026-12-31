package de.ckbaxter.einkaufsliste.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

// Gespeichert wird „open“, der Montag der Angebotswoche oder ein Zeitraum „von/bis“, z. B. „2027-01-07/2027-01-09“.
// Was heute gilt, rechnet jedes Gerät selbst aus, auch offline und genau wie die Weboberfläche (web/logic.js).

const val OFFER_OPEN = "open"

enum class OfferState { OPEN, NOW, NEXT, PAST }

/** Zeitraum eines Angebots, beide Tage gehören dazu. */
data class OfferSpan(val from: LocalDate, val to: LocalDate) {
    val value get() = "$from/$to"
}

/** Schild hinter dem Namen: Zustand, Text und was Vorleseprogramme dazu sagen. */
data class OfferLabel(val state: OfferState, val badge: String, val spoken: String)

private val DAYS = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
val MONTHS = listOf(
    "Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember",
)

private val LocalDate.weekday get() = DAYS[dayOfWeek.value - 1]
internal val LocalDate.short get() = "$dayOfMonth.$monthValue."

/** „9. Januar“ */
val LocalDate.spoken get() = "$dayOfMonth. ${MONTHS[monthValue - 1]}"

/** „Sa, 9.1.“ */
val LocalDate.withWeekday get() = "${weekday.take(2)}, $short"

private fun monday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

internal fun parseDay(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()

/** Ist der Zeitraum frei gewählt statt einer ganzen Woche? */
fun isCustomOffer(offer: String?): Boolean = offer != null && '/' in offer && offerSpan(offer) != null

/** Zeitraum einer Woche oder eines frei gewählten Angebots. Null ohne Ende, ohne Angebot und bei Unbekanntem. */
fun offerSpan(offer: String?): OfferSpan? {
    val days = offer?.split("/")?.map { parseDay(it) ?: return null } ?: return null
    return when (days.size) {
        1 -> OfferSpan(days[0], days[0].plusDays(6))
        2 -> OfferSpan(days[0], days[1])
        else -> null
    }
}

// ---------- Preis ----------

// Ohne € zählen nur zwei Stellen nach einem Komma: „Milch 1,5“ und „Kuchen 24.12“ sind keine Preise
private val TYPED_PRICE = Regex("^(.*\\p{L}.*?)\\s+(?:(\\d{1,4},\\d{2})|(\\d{1,4}(?:[.,]\\d{1,2})?)\\s*(?:€|euro))$", RegexOption.IGNORE_CASE)
private val PRICE_INPUT = Regex("^(\\d{0,4})(?:[.,](\\d{0,2}))?$")

/** Trennt einen mit eingetippten Angebotspreis ab: „Butter 1,49“ oder „Butter 2 €“. Null, wenn keiner dabei steht. */
fun splitPrice(text: String): Pair<String, String?> {
    val clean = cleanName(text)
    val (name, plain, euro) = TYPED_PRICE.matchEntire(clean)?.destructured ?: return clean to null
    val price = parsePrice(plain + euro) ?: return clean to null
    return name to price
}

/** Ob das Preisfeld diese Eingabe annimmt, auch halb fertig wie „1,“. */
fun isPriceInput(text: String): Boolean = PRICE_INPUT.matches(text)

/** „1,5“ aus dem Preisfeld wird zu „1.50“, wie es gespeichert wird. Null ohne Preis. */
fun parsePrice(text: String): String? {
    val (euros, cents) = PRICE_INPUT.matchEntire(text.trim())?.destructured ?: return null
    return "${euros.ifEmpty { "0" }.toInt()}.${cents.padEnd(2, '0')}".takeIf { it != "0.00" }
}

/** „1.49“ für die Anzeige: „1,49“. */
fun priceText(price: String): String = price.replace('.', ',')

// ---------- Was gilt heute ----------

/** null: kein Angebot. */
fun offerState(offer: String?, today: LocalDate): OfferState? {
    if (offer == OFFER_OPEN) return OfferState.OPEN
    val span = offerSpan(offer) ?: return null
    return when {
        span.to < today -> OfferState.PAST
        span.from > today -> OfferState.NEXT
        else -> OfferState.NOW
    }
}

/** Nahe Tage mit Wochentag („% bis So“), spätere mit Datum („% bis 9.1.“). Mit Preis „% 1,49 € bis So“, solange es nicht vorbei ist. */
fun offerLabel(offer: String?, today: LocalDate, price: String? = null): OfferLabel? {
    val state = offerState(offer, today) ?: return null
    val percent = if (price == null) "%" else "% ${priceText(price)} €"
    val cost = if (price == null) "" else " für ${priceText(price)} €"
    val span = offerSpan(offer) ?: return OfferLabel(state, percent, "im Angebot$cost")
    // Beginnt es heute in einer Woche, ist der Wochentag noch eindeutig, sonst würde es schon gelten
    fun near(day: LocalDate, days: Int) = ChronoUnit.DAYS.between(today, day) <= days
    return when (state) {
        OfferState.PAST -> OfferLabel(state, "% vorbei", "Angebot abgelaufen")
        OfferState.NEXT -> span.from.let {
            if (near(it, 7)) OfferLabel(state, "$percent ab ${it.weekday.take(2)}", "Angebot$cost ab ${it.weekday}")
            else OfferLabel(state, "$percent ab ${it.short}", "Angebot$cost ab ${it.spoken}")
        }
        else -> span.to.let {
            if (near(it, 6)) OfferLabel(state, "$percent bis ${it.weekday.take(2)}", "im Angebot$cost bis ${it.weekday}")
            else OfferLabel(state, "$percent bis ${it.short}", "im Angebot$cost bis ${it.spoken}")
        }
    }
}

/** Feste Zeiträume zur Auswahl: gespeicherter Wert und Beschriftung. */
fun offerChoices(today: LocalDate): List<Pair<String, String>> {
    val current = monday(today)
    return listOf("$current" to "Diese Woche", "${current.plusWeeks(1)}" to "Nächste Woche", OFFER_OPEN to "Ohne Ende")
}

/** Was ein mit eingetippter Preis bedeutet, wenn noch kein Zeitraum gewählt ist. */
fun thisWeek(today: LocalDate): String = monday(today).toString()

/** Kurz auf der Schaltfläche für das Datum: „bis 9.1.“, „7.–9.1.“ oder „30.1.–2.2.“. */
fun offerDates(span: OfferSpan, today: LocalDate): String = when {
    span.from <= today -> "bis ${span.to.short}"
    span.from == span.to -> "am ${span.to.short}"
    YearMonth.from(span.from) == YearMonth.from(span.to) -> "${span.from.dayOfMonth}.–${span.to.short}"
    else -> "${span.from.short}–${span.to.short}"
}

/** Eine Zeile zum gewählten Angebot beim Eintippen. */
fun offerStatus(offer: String?, today: LocalDate): String {
    val state = offerState(offer, today) ?: return "antippen, falls im Angebot"
    val span = offerSpan(offer) ?: return "bis zum Abhaken"
    fun day(d: LocalDate) = "${d.weekday.take(2)} ${d.short}"
    return when (state) {
        OfferState.PAST -> "galt bis ${day(span.to)}"
        OfferState.NEXT -> if (span.from == span.to) "gilt nur ${day(span.to)}" else "gilt ${day(span.from)} bis ${day(span.to)}"
        else -> "gilt bis ${day(span.to)}"
    }
}

/** Erklärung unter der Auswahl beim Bearbeiten, null ohne Angebot. */
fun offerHint(offer: String?, today: LocalDate): String? {
    val state = offerState(offer, today) ?: return null
    val span = offerSpan(offer) ?: return "Das % bleibt, bis der Artikel abgehakt wird."
    fun day(d: LocalDate) = "${d.weekday}, ${d.short}"
    return when (state) {
        OfferState.PAST -> "Das Angebot galt bis ${day(span.to)}"
        OfferState.NEXT -> if (span.from == span.to) "Nur am ${day(span.to)}" else "Von ${day(span.from)} bis ${day(span.to)}"
        else -> "Bis ${day(span.to)} Nicht gekauft? Dann steht danach „% vorbei“ dran."
    }
}

/** Tage eines Monats in Wochen ab Montag, null füllt auf. */
fun monthWeeks(month: YearMonth): List<List<LocalDate?>> {
    val before = List<LocalDate?>(month.atDay(1).dayOfWeek.value - 1) { null }
    val days = before + (1..month.lengthOfMonth()).map(month::atDay)
    return days.chunked(7) { week -> week + List<LocalDate?>(7 - week.size) { null } }
}
