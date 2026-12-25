package de.ckbaxter.einkaufsliste.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

// Gespeichert wird „open“ oder der Montag der Angebotswoche. Was heute gilt, rechnet jedes Gerät selbst aus, auch
// offline und genau wie die Weboberfläche (web/logic.js).

const val OFFER_OPEN = "open"

/** Zustand eines Angebots: Text im Schild und was Vorleseprogramme dazu sagen. */
enum class OfferState(val badge: String, val spoken: String) {
    OPEN("%", "im Angebot"),
    NOW("% bis So", "im Angebot bis Sonntag"),
    NEXT("% ab Mo", "Angebot ab Montag"),
    PAST("% vorbei", "Angebot abgelaufen"),
}

private fun monday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

private fun offerWeek(offer: String?): LocalDate? = runCatching { LocalDate.parse(offer) }.getOrNull()

/** null: kein Angebot. */
fun offerState(offer: String?, today: LocalDate): OfferState? {
    if (offer == OFFER_OPEN) return OfferState.OPEN
    val week = offerWeek(offer) ?: return null
    val current = monday(today)
    return when {
        week < current -> OfferState.PAST
        week > current -> OfferState.NEXT
        else -> OfferState.NOW
    }
}

/** Zeiträume zur Auswahl: gespeicherter Wert und Beschriftung. */
fun offerChoices(today: LocalDate): List<Pair<String, String>> {
    val current = monday(today)
    return listOf("$current" to "Diese Woche", "${current.plusWeeks(1)}" to "Nächste Woche", OFFER_OPEN to "Ohne Ende")
}

/** Erklärung unter der Auswahl, null ohne Angebot. */
fun offerHint(offer: String?, today: LocalDate): String? {
    val state = offerState(offer, today) ?: return null
    val week = offerWeek(offer) ?: return "Das % bleibt, bis der Artikel abgehakt wird."
    fun day(d: LocalDate) = "${d.dayOfMonth}.${d.monthValue}."
    val sunday = day(week.plusDays(6))
    return when (state) {
        OfferState.PAST -> "Das Angebot galt bis Sonntag, $sunday"
        OfferState.NEXT -> "Von Montag, ${day(week)} bis Sonntag, $sunday"
        else -> "Bis Sonntag, $sunday Nicht gekauft? Dann steht ab Montag „% vorbei“ dran."
    }
}
