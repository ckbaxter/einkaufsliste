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
                .setIcon(Icon.createWithAdaptiveBitmap(storeBitmap(target.name, target.color, target.logo, ICON_PIXELS, VISIBLE_PIXELS)))
                .setRank(i)
                .setIntent(
                    Intent(Intent.ACTION_VIEW, null, app, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_STORE, target.id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                )
                .build()
        }
    }
}

/**
 * Bild eines Ladens außerhalb der App, wie dort: das Logo auf Weiß, sonst der Anfangsbuchstabe auf der Farbe des Ladens.
 * [visible]: Kantenlänge des Logos in der Mitte.
 */
fun storeBitmap(name: String, color: String, logo: ImageBitmap?, pixels: Int, visible: Float): Bitmap {
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val middle = pixels / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (logo != null) {
        val image = logo.asAndroidBitmap()
        val scale = visible / maxOf(image.width, image.height)
        val (halfWidth, halfHeight) = image.width * scale / 2 to image.height * scale / 2
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(image, null, RectF(middle - halfWidth, middle - halfHeight, middle + halfWidth, middle + halfHeight), paint)
    } else {
        canvas.drawColor(runCatching { Color.parseColor(color) }.getOrDefault(Color.GRAY))
        paint.color = if (runCatching { whiteTextOn(color) }.getOrDefault(true)) Color.WHITE else Color.BLACK
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = pixels * 0.415f
        canvas.drawText(name.take(1).uppercase(), middle, middle - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return bitmap
}
