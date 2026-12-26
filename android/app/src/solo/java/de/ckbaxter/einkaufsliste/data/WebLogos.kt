package de.ckbaxter.einkaufsliste.data

import java.io.IOException
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val MIN_PIXELS = 32
private const val MAX_PIXELS = 1024
private const val MAX_IMAGE_BYTES = 256 * 1024
private const val MAX_PAGE_BYTES = 512 * 1024
private const val MAX_REDIRECTS = 4
private const val SITE_MILLIS = 8_000L
private const val GOOGLE_MILLIS = 4_000L

private val HOST = Regex("(?=.{4,100}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{2,59})")
private val TAG = Regex("<(link|base)\\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>", RegexOption.IGNORE_CASE)
private val ATTRIBUTE = Regex("([a-zA-Z-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val SIZE = Regex("(\\d{1,4})x\\d")

/** Antwort auf einen Abruf. [location]: Ziel einer Weiterleitung. */
class WebAnswer(val status: Int, val location: String?, val body: ByteArray)

/**
 * Holt das Logo eines Ladens von seiner Webseite, wie app/einkaufsliste/logos.py am Server: zuerst die Symbole der Seite,
 * danach der Favicon-Dienst von Google. Nur HTTPS auf dem üblichen Port, Größe, Zeit und Weiterleitungen sind begrenzt.
 */
class WebLogos(
    /** Eine Anfrage ohne Weiterleitung: Adresse, höchstens so viele Bytes (und eins mehr, wenn es mehr gibt), Frist in ms. */
    private val request: (url: String, limit: Int, millis: Long) -> WebAnswer,
    /** Breite und Höhe eines PNG-, JPEG- oder WebP-Bildes, sonst null. */
    private val imageSize: (ByteArray) -> Pair<Int, Int>?,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** Bild zur Webseite [host], oder null. Dauert einige Sekunden. */
    fun find(host: String): ByteArray? {
        val deadline = clock() + SITE_MILLIS
        val page = fetch("https://$host/", MAX_PAGE_BYTES, deadline, cut = true)
        val urls = page?.let { (url, body) -> iconUrls(url, body.decodeToString()) }.orEmpty()
        return urls.firstNotNullOfOrNull { image(it, deadline) }
            ?: image("https://www.google.com/s2/favicons?domain=$host&sz=128", clock() + GOOGLE_MILLIS)
    }

    private fun image(url: String, deadline: Long): ByteArray? =
        fetch(url, MAX_IMAGE_BYTES, deadline, cut = false)?.second?.let(::pngFromIco)?.takeIf(::usable)

    private fun usable(data: ByteArray): Boolean {
        val (width, height) = imageSize(data) ?: return false
        return width in MIN_PIXELS..MAX_PIXELS && height in MIN_PIXELS..MAX_PIXELS
    }

    /** Endgültige Adresse und Inhalt. [cut]: Zu große Antworten abschneiden statt ablehnen. */
    private fun fetch(start: String, limit: Int, deadline: Long, cut: Boolean): Pair<String, ByteArray>? {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            val left = deadline - clock()
            if (left <= 0 || !allowed(url)) return null
            val answer = try {
                request(url, limit, left)
            } catch (_: IOException) {
                return null
            }
            if (answer.location != null) {
                url = resolve(url, answer.location) ?: return null
                return@repeat
            }
            if (answer.status != 200 || answer.body.isEmpty() || (answer.body.size > limit && !cut)) return null
            return url to answer.body.copyOf(minOf(answer.body.size, limit))
        }
        return null
    }

    private fun allowed(url: String): Boolean {
        val uri = uriOrNull(url) ?: return false
        return uri.scheme == "https" && uri.port in listOf(-1, 443) && uri.userInfo == null && HOST.matches(uri.host.orEmpty().lowercase())
    }

    /** Das größte PNG aus einer ICO-Datei. Andere Dateien bleiben, wie sie sind. */
    private fun pngFromIco(data: ByteArray): ByteArray {
        if (data.size < 6 || !data.copyOf(4).contentEquals(byteArrayOf(0, 0, 1, 0))) return data
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = minOf(buffer.getShort(4).toInt() and 0xFFFF, 20)
        return (0 until count).mapNotNull { i ->
            val entry = 6 + 16 * i
            if (entry + 16 > data.size) return@mapNotNull null
            val (length, offset) = buffer.getInt(entry + 8) to buffer.getInt(entry + 12)
            if (length <= 0 || offset < 0 || offset > data.size - length) return@mapNotNull null
            data.copyOfRange(offset, offset + length).takeIf(::usable)
        }.maxByOrNull { imageSize(it)?.first ?: 0 } ?: data
    }

    companion object {
        /** Nur der Name der Webseite: „https://www.lidl.de/angebote“ wird zu „www.lidl.de“. Null, wenn es keiner ist. */
        fun hostOf(text: String): String? {
            val name = text.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            val host = try {
                IDN.toASCII(name).lowercase()
            } catch (_: IllegalArgumentException) {
                return null
            }
            return host.takeIf(HOST::matches)
        }

        private fun uriOrNull(url: String): URI? = try {
            URI(url)
        } catch (_: URISyntaxException) {
            null
        }

        private fun resolve(base: String, target: String): String? = try {
            uriOrNull(base)?.resolve(target.trim().replace(" ", "%20"))?.toString()
        } catch (_: IllegalArgumentException) {
            null
        }

        /** Adressen der Symbole, die besten zuerst: Apple-Symbole sind scharf und füllen die Kachel. */
        fun iconUrls(pageUrl: String, html: String): List<String> {
            var base = ""
            val apple = mutableListOf<Pair<Int, String>>()
            val other = mutableListOf<Pair<Int, String>>()
            for (tag in TAG.findAll(html.replace(COMMENT, ""))) {
                val values = ATTRIBUTE.findAll(tag.groupValues[2]).associate { a ->
                    a.groupValues[1].lowercase() to a.groupValues.drop(2).joinToString("").replace("&amp;", "&").trim()
                }
                val href = values["href"].orEmpty()
                if (href.isEmpty()) continue
                if (tag.groupValues[1].lowercase() == "base") {
                    if (base.isEmpty()) base = href
                    continue
                }
                if (".svg" in href.lowercase() || "svg" in values["type"].orEmpty().lowercase()) continue
                val rel = values["rel"].orEmpty().lowercase().split(' ')
                val size = SIZE.findAll(values["sizes"].orEmpty().lowercase()).maxOfOrNull { it.groupValues[1].toInt() } ?: 0
                if (size > MAX_PIXELS) continue
                if ("apple-touch-icon" in rel || "apple-touch-icon-precomposed" in rel) {
                    apple += (if (size == 0) 180 else size) to href
                } else if ("icon" in rel && size >= 64) {
                    other += size to href
                }
            }
            val root = if (base.isEmpty()) pageUrl else resolve(pageUrl, base) ?: pageUrl
            fun best(found: List<Pair<Int, String>>) = found.sortedByDescending { it.first }.mapNotNull { resolve(root, it.second) }.take(2)
            return (best(apple) + listOfNotNull(resolve(pageUrl, "/apple-touch-icon.png")) + best(other)).distinct()
        }
    }
}
