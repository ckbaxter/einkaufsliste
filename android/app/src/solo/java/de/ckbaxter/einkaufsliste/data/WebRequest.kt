package de.ckbaxter.einkaufsliste.data

import android.graphics.BitmapFactory
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Kein Abruf ins eigene Netz, auch wenn ein Name dorthin zeigt. */
private object PublicDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).filter(::isPublic)
        .ifEmpty { throw UnknownHostException(hostname) }

    private fun isPublic(a: InetAddress) = !a.isSiteLocalAddress && !a.isLoopbackAddress && !a.isLinkLocalAddress &&
        !a.isAnyLocalAddress && !a.isMulticastAddress && !(a is Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC)
}

/** Abruf für [WebLogos]. Weiterleitungen folgt [client] nicht selbst. */
fun webRequest(client: OkHttpClient): (String, Int, Long) -> WebAnswer {
    val web = client.newBuilder().dns(PublicDns).followRedirects(false).build()
    return { url, limit, millis ->
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (compatible; Einkaufsliste)")
            .header("Accept", "text/html,image/png,image/*;q=0.8")
            .header("Accept-Language", "de")
            .build()
        val call = web.newCall(request)
        call.timeout().timeout(millis, TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            if (response.code in 300..399) {
                WebAnswer(response.code, response.header("Location").orEmpty(), ByteArray(0))
            } else {
                val source = response.body.source()
                source.request(limit + 1L)
                WebAnswer(response.code, null, source.buffer.readByteArray(minOf(source.buffer.size, limit + 1L)))
            }
        }
    }
}

/** Breite und Höhe, ohne das Bild zu entpacken. SVG und andere Arten sind nicht dabei. */
fun imageSize(data: ByteArray): Pair<Int, Int>? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    if (options.outMimeType !in setOf("image/png", "image/jpeg", "image/webp")) return null
    return options.outWidth to options.outHeight
}
