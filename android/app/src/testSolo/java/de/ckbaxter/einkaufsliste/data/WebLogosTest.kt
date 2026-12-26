package de.ckbaxter.einkaufsliste.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wie tests/test_logos.py am Server. Ein „Bild“ ist hier der Text „bild“ mit seiner Größe. */
class WebLogosTest {
    private val pages = mutableMapOf<String, Any>()
    private val calls = mutableListOf<String>()
    private var time = 0L

    private val logos = WebLogos(
        request = { url, limit, _ ->
            calls += url
            when (val page = pages[url]) {
                null -> WebAnswer(404, null, "fehlt".toByteArray())
                is String -> WebAnswer(302, page, ByteArray(0))
                is ByteArray -> WebAnswer(200, null, page.copyOf(minOf(page.size, limit + 1)))
                else -> throw IOException("aus")
            }
        },
        imageSize = { Regex("bild(\\d+)").matchEntire(it.decodeToString())?.let { m -> m.groupValues[1].toInt().let { n -> n to n } } },
        clock = { time },
    )

    private fun image(size: Int) = "bild$size".toByteArray()
    private val google = "https://www.google.com/s2/favicons?domain=laden.example&sz=128"

    @Test
    fun logoVonDerWebseite() {
        pages["https://laden.example/"] = "https://www.laden.example/start"
        pages["https://www.laden.example/start"] = """<!-- <link rel="apple-touch-icon" href="/alt.png"> -->
            <link rel="icon" sizes="512x512" href="/gross.png"><LINK rel='apple-touch-icon' sizes=76x76 href='klein.png'>
            <link sizes="180x180" rel="apple-touch-icon" href="/a.png?x=1&amp;y=2"/>""".toByteArray()
        pages["https://www.laden.example/a.png?x=1&y=2"] = image(180)
        assertArrayEquals(image(180), logos.find("laden.example"))
        assertEquals("Google wird nicht gefragt", 3, calls.size)
    }

    @Test
    fun reihenfolgeDerSymbole() {
        val html = """<base href="/teile/"><link rel="shortcut icon" sizes="32x32" href="winzig.png">
            <link rel="icon" sizes="96x96" href="mittel.png"><link rel="icon" sizes="192x192" href="gross.png">
            <link rel="icon" type="image/svg+xml" sizes="512x512" href="x"><link rel="icon" sizes="2048x2048" href="riesig.png">
            <link rel="apple-touch-icon" href="https://cdn.example/apple.png">"""
        assertEquals(
            listOf(
                "https://cdn.example/apple.png", "https://laden.example/apple-touch-icon.png",
                "https://laden.example/teile/gross.png", "https://laden.example/teile/mittel.png",
            ),
            WebLogos.iconUrls("https://laden.example/seite/", html),
        )
    }

    @Test
    fun sonstHilftGoogle() {
        pages[google] = image(128)
        assertArrayEquals(image(128), logos.find("laden.example"))
        pages["https://laden.example/"] = 0 // Verbindung scheitert
        assertArrayEquals(image(128), logos.find("laden.example"))
        pages[google] = image(16)
        assertNull("zu klein", logos.find("laden.example"))
    }

    @Test
    fun nurVerschluesseltUndNurNamen() {
        listOf(
            "http://laden.example/", "https://laden.example:8443/", "https://192.168.1.1/", "https://router/", "https://[::1]/",
            "https://x@laden.example/", "file:///etc/hosts", "https://a b/",
        ).forEach { target ->
            calls.clear()
            pages["https://laden.example/"] = target
            assertNull(logos.find("laden.example"))
            assertEquals(target, listOf("https://laden.example/", google), calls)
        }
    }

    @Test
    fun endloseWeiterleitungUndZeitgrenze() {
        pages["https://laden.example/"] = "/"
        assertNull(logos.find("laden.example"))
        assertEquals(6, calls.size)
    }

    @Test
    fun zuGrosseBilderZaehlenNicht() {
        pages["https://laden.example/"] = """<link rel="apple-touch-icon" href="a.png">""".toByteArray() + ByteArray(600 * 1024) { 32 }
        pages["https://laden.example/a.png"] = ByteArray(257 * 1024)
        assertNull(logos.find("laden.example"))
        assertEquals("Die Seite selbst darf größer sein", "https://laden.example/a.png", calls[1])
    }

    @Test
    fun pngAusIco() {
        val (small, large) = image(48) to image(64)
        val ico = ByteBuffer.allocate(38 + small.size + large.size).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(1).putShort(2)
        fun entry(data: ByteArray, offset: Int) = ico.putLong(0).putInt(data.size).putInt(offset)
        entry(small, 38)
        entry(large, 38 + small.size)
        pages[google] = ico.put(small).put(large).array()
        assertArrayEquals(large, logos.find("laden.example"))
        pages[google] = byteArrayOf(0, 0, 1, 0, 9, 0, 1) // abgeschnitten
        assertNull(logos.find("laden.example"))
    }

    @Test
    fun nameDerWebseite() {
        mapOf(
            "lidl.de" to "lidl.de", " https://www.Lidl.de/angebote?x " to "www.lidl.de", "müller.de" to "xn--mller-kva.de",
            "rewe" to null, "" to null, "10.0.0.1" to null, "a..de" to null, "-x.de" to null,
        ).forEach { (text, host) -> assertEquals(text, host, WebLogos.hostOf(text)) }
    }
}
