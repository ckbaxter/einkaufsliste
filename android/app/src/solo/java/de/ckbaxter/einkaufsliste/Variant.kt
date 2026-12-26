package de.ckbaxter.einkaufsliste

import android.app.Application
import de.ckbaxter.einkaufsliste.data.Api
import de.ckbaxter.einkaufsliste.data.LocalApi
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.WebLogos
import de.ckbaxter.einkaufsliste.data.imageSize
import de.ckbaxter.einkaufsliste.data.webRequest
import okhttp3.OkHttpClient

/** Was die beiden Apps unterscheidet. Hier: „Einkaufsliste Solo“, die ohne Server läuft. Gegenstück in src/server. */
object Variant {
    const val SOLO = true

    @Suppress("UNUSED_PARAMETER")
    fun api(app: Application, prefs: Prefs, client: OkHttpClient, streamClient: OkHttpClient): Api =
        LocalApi(
            app.filesDir.resolve("solo"),
            { app.assets.open("default_categories.json").bufferedReader().use { it.readText() } },
            WebLogos(webRequest(client), ::imageSize)::find,
        )
}
