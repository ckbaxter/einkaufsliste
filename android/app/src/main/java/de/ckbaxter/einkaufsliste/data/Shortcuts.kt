package de.ckbaxter.einkaufsliste.data

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import de.ckbaxter.einkaufsliste.MainActivity
import de.ckbaxter.einkaufsliste.domain.quickStores
import de.ckbaxter.einkaufsliste.domain.whiteTextOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Der Launcher schneidet das Bild selbst zu. Sicher sichtbar ist nur die Mitte (66 von 108 Teilen).
private const val ICON_PIXELS = 216
private const val VISIBLE_PIXELS = 112f

/** Zuletzt genutzte Läden beim langen Drücken auf das App-Symbol. Sie öffnen die Liste mit offener Tastatur. */
class Shortcuts(private val app: Application, repo: Repository, logos: Logos, prefs: Prefs, scope: CoroutineScope) {
    private data class Target(val id: String, val name: String, val color: String, val logo: ImageBitmap?)

    init {
        scope.launch {
            combine(repo.view, logos.images, prefs.recentStores) { view, images, recent ->
                view.data.quickStores(recent).map { Target(it.id, it.name, it.color, it.logo?.let(images::get)) }
            }.distinctUntilChanged().collectLatest { targets ->
                // Schlägt es fehl (z. B. vor dem ersten Entsperren), bleibt der alte Stand. Die App selbst braucht ihn nicht.
                withContext(Dispatchers.Default) { runCatching { show(targets) } }
            }
        }
    }

    private fun show(targets: List<Target>) {
        app.getSystemService(ShortcutManager::class.java).dynamicShortcuts = targets.mapIndexed { i, target ->
            ShortcutInfo.Builder(app, target.id)
                .setShortLabel(target.name)
                .setLongLabel("${target.name}: Artikel hinzufügen")
                .setIcon(Icon.createWithAdaptiveBitmap(icon(target)))
                .setRank(i)
                .setIntent(
                    Intent(Intent.ACTION_VIEW, null, app, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_STORE, target.id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                )
                .build()
        }
    }

    /** Wie in der App: das Logo auf Weiß, sonst der Anfangsbuchstabe auf der Farbe des Ladens. */
    private fun icon(target: Target): Bitmap {
        val bitmap = Bitmap.createBitmap(ICON_PIXELS, ICON_PIXELS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val middle = ICON_PIXELS / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (target.logo != null) {
            val logo = target.logo.asAndroidBitmap()
            val scale = VISIBLE_PIXELS / maxOf(logo.width, logo.height)
            val (halfWidth, halfHeight) = logo.width * scale / 2 to logo.height * scale / 2
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(logo, null, RectF(middle - halfWidth, middle - halfHeight, middle + halfWidth, middle + halfHeight), paint)
        } else {
            canvas.drawColor(runCatching { Color.parseColor(target.color) }.getOrDefault(Color.GRAY))
            paint.color = if (runCatching { whiteTextOn(target.color) }.getOrDefault(true)) Color.WHITE else Color.BLACK
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = VISIBLE_PIXELS * 0.8f
            canvas.drawText(target.name.take(1).uppercase(), middle, middle - (paint.ascent() + paint.descent()) / 2, paint)
        }
        return bitmap
    }
}
