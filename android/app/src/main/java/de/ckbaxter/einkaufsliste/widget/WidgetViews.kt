package de.ckbaxter.einkaufsliste.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.ImageBitmap
import de.ckbaxter.einkaufsliste.MainActivity
import de.ckbaxter.einkaufsliste.R
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.data.View as ListView
import de.ckbaxter.einkaufsliste.data.storeBitmap
import de.ckbaxter.einkaufsliste.domain.Category
import de.ckbaxter.einkaufsliste.domain.CheckedState
import de.ckbaxter.einkaufsliste.domain.Line
import de.ckbaxter.einkaufsliste.domain.OfferState
import de.ckbaxter.einkaufsliste.domain.Store
import de.ckbaxter.einkaufsliste.domain.blend
import de.ckbaxter.einkaufsliste.domain.offerLabel
import de.ckbaxter.einkaufsliste.domain.openCount
import de.ckbaxter.einkaufsliste.domain.widgetRows
import de.ckbaxter.einkaufsliste.domain.widgetStatus
import java.time.LocalDate

/** Mehr Zeilen passen nicht sicher in eine Übertragung an den Startbildschirm. */
private const val MAX_ROWS = 100
private const val TILE_PIXELS = 120

/** Ab dieser Höhe (dp) bekommt „Auch bei …“ eine eigene Zeile, darunter bliebe sonst kein Platz für die Liste. */
private const val TALL_DP = 260

/** Der gemeinsame Stand für alle Widgets. [checkedIn]: Laden, dessen Widget die Leiste „Rückgängig“ zeigt. */
class WidgetState(
    val view: ListView,
    val paired: Boolean,
    val offline: Boolean,
    val refreshing: Boolean,
    val unsaved: Boolean,
    val checked: CheckedState?,
    val checkedIn: String?,
    val askOthers: Boolean,
    val theme: String,
)

/** Farbe im hellen und im dunklen Design. Dieselben Werte wie in ui/Theme.kt. */
private class Tone(val light: Int, val dark: Int)

private fun tone(light: Long, dark: Long) = Tone(light.toInt(), dark.toInt())

private val BACKGROUND = tone(0xFFF6F7F4, 0xFF121412)
private val TEXT = tone(0xFF1B1F1C, 0xFFEEF1EC)
private val MUTED = tone(0xFF4A524C, 0xFFB4BDB6)
private val CARD = tone(0xFFFFFFFF, 0xFF1E211F)
private val PRIMARY = tone(0xFF2E7D5B, 0xFF7FD3A8)
private val ON_PRIMARY = tone(0xFFFFFFFF, 0xFF00391F)
private val ALSO = tone(0xFFE3EEF9, 0xFF1B3A5C)
private val ON_ALSO = tone(0xFF0D47A1, 0xFFCFE2FF)
private val WARNING = tone(0xFFB45309, 0xFFFFB068)
private val ERROR = tone(0xFFB3261E, 0xFFF2B8B5)
private val OFFER = tone(0xFF9A4A00, 0xFFFFB77A)
private val ON_OFFER = tone(0xFFFFFFFF, 0xFF3B1D00)
private val NEXT_OFFER = tone(0xFFE3E8E2, 0xFF3A403C)
private val PAST_OFFER = tone(0xFF5F6561, 0xFF4A524C)
private val ON_PAST_OFFER = tone(0xFFFFFFFF, 0xFFEEF1EC)

/** Baut die Ansicht eines Widgets. Der Startbildschirm zeichnet sie, deshalb gehen nur einfache Bausteine. */
class WidgetViews(private val context: Context, private val widgetId: Int, private val state: WidgetState) {
    private val data = state.view.data

    fun build(store: Store?, logo: ImageBitmap?, order: List<String>, options: Bundle): RemoteViews {
        if (!state.paired) return message("Die App ist noch nicht eingerichtet. Zum Öffnen antippen.", openApp(null, type = false))
        if (store == null) return message("Laden auswählen", setup())
        val tile = storeBitmap(store.name, store.color, logo, TILE_PIXELS, TILE_PIXELS * 0.84f)
        // Android nimmt die größte Fassung, die in das Widget passt
        return RemoteViews(
            mapOf(
                SizeF(110f, 110f) to small(store).apply { setImageViewBitmap(R.id.tile, tile) },
                SizeF(230f, 50f) to views(R.layout.widget_bar).apply { header(store); setImageViewBitmap(R.id.tile, tile) },
                SizeF(230f, 150f) to list(store, order, options).apply { setImageViewBitmap(R.id.tile, tile) },
            ),
        )
    }

    private fun views(layout: Int) = RemoteViews(context.packageName, layout).apply { back(android.R.id.background, BACKGROUND) }

    private fun message(text: String, target: PendingIntent) = views(R.layout.widget_message).apply {
        text(R.id.message, text, TEXT)
        setOnClickPendingIntent(android.R.id.background, target)
    }

    private fun small(store: Store) = views(R.layout.widget_small).apply {
        val open = data.openCount(store.id, LocalDate.now())
        text(R.id.name, store.name, TEXT)
        text(R.id.count, "$open", TEXT)
        if (state.unsaved) text(R.id.status, "nicht gespeichert", ERROR)
        else if (!Variant.SOLO && state.offline) text(R.id.status, "offline", WARNING)
        else text(R.id.status, "offen", MUTED)
        setOnClickPendingIntent(android.R.id.background, openApp(store, type = false))
        addButton(store)
    }

    private fun RemoteViews.header(store: Store) {
        text(R.id.name, store.name, TEXT)
        val open = data.openCount(store.id, LocalDate.now())
        when {
            state.unsaved -> text(R.id.status, "Speichern fehlgeschlagen", ERROR)
            Variant.SOLO -> text(R.id.status, "$open offen", MUTED)
            state.refreshing -> text(R.id.status, "wird aktualisiert …", MUTED)
            else -> text(
                R.id.status, widgetStatus(open, data.syncedAt, state.view.waiting, state.offline, System.currentTimeMillis()),
                if (state.offline) WARNING else MUTED,
            )
        }
        setOnClickPendingIntent(R.id.title, openApp(store, type = false))
        setViewVisibility(R.id.refresh, if (Variant.SOLO) View.GONE else View.VISIBLE)
        icon(R.id.refresh, MUTED)
        setOnClickPendingIntent(R.id.refresh, action(ListWidget.REFRESH))
        addButton(store)
    }

    private fun RemoteViews.addButton(store: Store) {
        back(R.id.add, PRIMARY)
        icon(R.id.add, ON_PRIMARY)
        setOnClickPendingIntent(R.id.add, openApp(store, type = true))
    }

    private fun list(store: Store, order: List<String>, options: Bundle) = views(R.layout.widget_list).apply {
        header(store)
        val today = LocalDate.now()
        val rows = data.widgetRows(store.id, order, today)
        setViewVisibility(R.id.list, if (rows.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)
        text(R.id.empty, "Alles erledigt.", MUTED)

        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(2)
        rows.take(MAX_ROWS).forEach { (section, line) -> items.addItem(stableId(line.item.id), row(section, line, today)) }
        if (rows.size > MAX_ROWS) {
            items.addItem(0, RemoteViews(context.packageName, R.layout.widget_more).apply {
                text(R.id.more, "${rows.size - MAX_ROWS} weitere in der App", MUTED)
            })
        }
        setRemoteAdapter(R.id.list, items.build())
        // Veränderlich, weil der Startbildschirm die angetippte Zeile einträgt. Das Ziel steht fest.
        setPendingIntentTemplate(R.id.list, action(ListWidget.CHECK, PendingIntent.FLAG_MUTABLE))
        checkedBar(store, options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) >= TALL_DP)
    }

    private fun row(section: Category, line: Line, today: LocalDate) = RemoteViews(context.packageName, R.layout.widget_row).apply {
        val offer = offerLabel(line.item.offer, today, line.item.price)
        back(R.id.row, Tone(blend(section.color, CARD.light, 0.18f), blend(section.color, CARD.dark, 0.26f)))
        icon(R.id.box, MUTED)
        text(R.id.name, line.product.name, TEXT)
        optional(R.id.quantity, line.item.quantity, MUTED)
        val sub = line.category.takeIf { it.parentId != null }?.let { "${it.icon} ${it.name}" }
        optional(R.id.sub, listOfNotNull(sub, line.item.note).joinToString(" · ").ifEmpty { null }, MUTED)
        optional(R.id.offer, offer?.badge, when (offer?.state) {
            OfferState.NEXT -> MUTED
            OfferState.PAST -> ON_PAST_OFFER
            else -> ON_OFFER
        })
        back(R.id.offer, when (offer?.state) {
            OfferState.NEXT -> NEXT_OFFER
            OfferState.PAST -> PAST_OFFER
            else -> OFFER
        })
        setContentDescription(R.id.row, listOfNotNull("${line.product.name} abhaken", line.item.quantity, offer?.spoken).joinToString(", "))
        setOnClickFillInIntent(R.id.row, Intent().putExtra(ListWidget.EXTRA_ITEM, line.item.id))
    }

    /** Leiste nach dem Abhaken. Sie ersetzt Meldung und Nachfrage der App, denn beides gibt es im Widget nicht. */
    private fun RemoteViews.checkedBar(store: Store, tall: Boolean) {
        val checked = state.checked?.takeIf { state.checkedIn == store.id }
        setViewVisibility(R.id.checked, if (checked == null) View.GONE else View.VISIBLE)
        if (checked == null) return
        back(R.id.checked, CARD)
        fun names(ids: List<String>) = ids.mapNotNull { data.stores[it]?.name }.joinToString(", ")
        val also = names(checked.done.map { it.storeId }.filter { it != store.id })
        text(R.id.checked_text, "${checked.name} abgehakt" + if (also.isEmpty()) "" else ", auch bei $also", TEXT)
        text(R.id.undo, "Rückgängig", PRIMARY)
        setOnClickPendingIntent(R.id.undo, action(ListWidget.UNDO))

        val others = if (state.askOthers) names(checked.others.map { it.storeId }) else ""
        for ((button, shown) in listOf(R.id.also to tall, R.id.also_short to !tall)) {
            setViewVisibility(button, if (shown && others.isNotEmpty()) View.VISIBLE else View.GONE)
            text(button, if (tall) "Auch bei $others abhaken" else "Auch bei $others", ON_ALSO)
            setContentDescription(button, "${checked.name} auch bei $others abhaken")
            back(button, ALSO)
            setOnClickPendingIntent(button, action(ListWidget.CHECK_OTHERS))
        }
    }

    // ---------- Farben ----------

    private fun Tone.lightNow() = if (state.theme == "dunkel") dark else light
    private fun Tone.darkNow() = if (state.theme == "hell") light else dark

    private fun RemoteViews.text(id: Int, text: String, tone: Tone) {
        setTextViewText(id, text)
        setColorInt(id, "setTextColor", tone.lightNow(), tone.darkNow())
    }

    private fun RemoteViews.optional(id: Int, text: String?, tone: Tone) {
        setViewVisibility(id, if (text == null) View.GONE else View.VISIBLE)
        if (text != null) text(id, text, tone)
    }

    private fun RemoteViews.icon(id: Int, tone: Tone) = setColorInt(id, "setColorFilter", tone.lightNow(), tone.darkNow())

    private fun RemoteViews.back(id: Int, tone: Tone) = setColorStateList(
        id, "setBackgroundTintList", ColorStateList.valueOf(tone.lightNow()), ColorStateList.valueOf(tone.darkNow()),
    )

    // ---------- Ziele: immer eine feste Klasse dieser App ----------

    private fun action(name: String, flag: Int = PendingIntent.FLAG_IMMUTABLE): PendingIntent = PendingIntent.getBroadcast(
        context, widgetId,
        Intent(context, ListWidget::class.java).setAction(name).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        flag or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Öffnet die Liste, mit [type] gleich mit offener Tastatur. */
    private fun openApp(store: Store?, type: Boolean): PendingIntent = PendingIntent.getActivity(
        context, widgetId,
        Intent(if (type) Intent.ACTION_EDIT else Intent.ACTION_VIEW, null, context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_STORE, store?.id)
            .putExtra(MainActivity.EXTRA_TYPE, type)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun setup(): PendingIntent = PendingIntent.getActivity(
        context, widgetId,
        Intent(context, WidgetSetupActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

private fun stableId(id: String): Long = id.fold(7L) { hash, c -> hash * 31 + c.code }
