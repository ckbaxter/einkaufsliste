package de.ckbaxter.einkaufsliste.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import de.ckbaxter.einkaufsliste.domain.Connection
import de.ckbaxter.einkaufsliste.domain.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

private const val LOGO_PIXELS = 256
private const val RETRY_FIRST_MS = 10_000L
private const val RETRY_MAX_MS = 300_000L
private val LOGO_ID = Regex("[0-9a-f]{1,64}")

/**
 * Logos der Läden, als Dateien auf dem Gerät, damit sie auch offline da sind. Der Dateiname ist die Prüfsumme vom
 * Server ([Store.logo]): Ein neues Bild hat einen neuen Namen, ein vorhandenes wird nie noch einmal geladen.
 */
class Logos(private val api: Api, private val repo: Repository, private val dir: File, scope: CoroutineScope) {
    private val _images = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())

    /** Prüfsumme → Bild. Was noch fehlt, kommt nach, sobald der Server erreichbar ist. */
    val images: StateFlow<Map<String, ImageBitmap>> = _images.asStateFlow()

    init {
        scope.launch {
            combine(repo.view, repo.connection) { view, connection ->
                // Logo → Laden, bei dem es zu holen ist
                val wanted = view.data.stores.values.mapNotNull { s -> s.logo?.takeIf(LOGO_ID::matches)?.let { it to s.id } }.toMap()
                wanted to (connection == Connection.ONLINE)
            }.distinctUntilChanged().collectLatest { (wanted, online) ->
                var pause = RETRY_FIRST_MS
                while (!update(wanted, online) && online) {
                    delay(pause)
                    pause = (pause * 2).coerceAtMost(RETRY_MAX_MS)
                }
            }
        }
    }

    /** Das Logo, wenn es schon auf dem Gerät liegt. Für das Widget, das nicht auf [images] warten kann. */
    suspend fun local(logo: String): ImageBitmap? {
        if (!LOGO_ID.matches(logo)) return null
        return _images.value[logo] ?: withContext(Dispatchers.IO) {
            try {
                decode(dir.resolve(logo).readBytes())
            } catch (_: IOException) {
                null
            }
        }
    }

    /** Lädt, was fehlt. false: Mindestens ein Logo fehlt noch. */
    private suspend fun update(wanted: Map<String, String>, online: Boolean): Boolean {
        withContext(Dispatchers.IO) { dir.listFiles()?.filter { it.name !in wanted }?.forEach { it.delete() } }
        _images.value = _images.value.filterKeys { it in wanted }
        for ((logo, storeId) in wanted) {
            if (logo in _images.value) continue
            val image = try {
                load(logo, storeId, online)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // bis zum nächsten Versuch bleibt der Anfangsbuchstabe
            } ?: continue
            _images.value += logo to image
        }
        return wanted.keys.all { it in _images.value }
    }

    private suspend fun load(logo: String, storeId: String, online: Boolean): ImageBitmap? {
        val file = dir.resolve(logo)
        withContext(Dispatchers.IO) { if (file.exists()) decode(file.readBytes()) else null }?.let { return it }
        if (!online) return null
        val bytes = api.bytes("/stores/$storeId/logo?v=$logo")
        return withContext(Dispatchers.IO) {
            decode(bytes)?.also {
                dir.mkdirs()
                val part = dir.resolve("$logo.neu")
                part.writeBytes(bytes)
                part.renameTo(file)
            }
        }
    }

    private fun decode(bytes: ByteArray): ImageBitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        if (longest <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = maxOf(1, longest / LOGO_PIXELS)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }
}

/** Liest ein gewähltes Bild und verkleinert es, damit es unter der Grenze von 64 KB je Anfrage bleibt. */
suspend fun readLogo(resolver: ContentResolver, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val scale = minOf(1f, LOGO_PIXELS.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val out = ByteArrayOutputStream()
    if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, out)) throw IOException("Bild lässt sich nicht speichern")
    out.toByteArray()
}
