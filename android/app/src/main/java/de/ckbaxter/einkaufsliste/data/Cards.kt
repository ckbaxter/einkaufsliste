package de.ckbaxter.einkaufsliste.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import de.ckbaxter.einkaufsliste.domain.CustomerCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.Collator
import java.util.Locale
import java.util.UUID

private const val CARD_PIXELS = 2048 // so bleiben auch feine Strichcodes lesbar

/** Auf dem Handy installierte App, die sich öffnen lässt. */
class InstalledApp(val packageName: String, val label: String)

/** Kundenkarten der Läden. Sie bleiben auf diesem Gerät, der Server erfährt nichts davon. */
class Cards(private val context: Context, private val prefs: Prefs) {
    private val dir: File = context.filesDir.resolve("karten")

    suspend fun useApp(storeId: String, packageName: String) = set(storeId, CustomerCard(app = packageName))

    suspend fun useImage(storeId: String, bytes: ByteArray) {
        val name = UUID.randomUUID().toString()
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            dir.resolve(name).writeBytes(bytes)
        }
        set(storeId, CustomerCard(image = name))
    }

    suspend fun remove(storeId: String) = set(storeId, null)

    private suspend fun set(storeId: String, card: CustomerCard?) {
        prefs.cards = if (card == null) prefs.cards - storeId else prefs.cards + (storeId to card)
        val used = prefs.cards.values.mapNotNull { it.image }
        withContext(Dispatchers.IO) { dir.listFiles()?.filter { it.name !in used }?.forEach { it.delete() } }
    }

    fun clear() {
        prefs.cards = emptyMap()
        dir.deleteRecursively()
    }

    /** Das gespeicherte Bild oder null, wenn es sich nicht lesen lässt. */
    suspend fun image(card: CustomerCard): ImageBitmap? = withContext(Dispatchers.IO) {
        val bytes = try {
            dir.resolve(card.image ?: return@withContext null).readBytes()
        } catch (_: IOException) {
            return@withContext null
        }
        cardBitmap(bytes)
    }

    /** Alle Apps mit Symbol auf dem Startbildschirm, alphabetisch. Die Liste verlässt das Gerät nicht. */
    suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val packages = context.packageManager
        val order = Collator.getInstance(Locale.GERMAN)
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedWith { a, b -> order.compare(a.label, b.label) }
    }
}

fun cardBitmap(bytes: ByteArray): ImageBitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()

/** Liest das Bild einer Karte. Sehr große Fotos werden verkleinert. */
suspend fun readCardImage(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1f, CARD_PIXELS.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val out = ByteArrayOutputStream()
    if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 95, out)) throw IOException("Bild lässt sich nicht speichern")
    out.toByteArray()
}
