package de.ckbaxter.einkaufsliste

import android.app.Application
import de.ckbaxter.einkaufsliste.data.Api
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.ServerApi
import okhttp3.OkHttpClient

/** Was die beiden Apps unterscheidet. Hier: die App für den Serverbetrieb. Gegenstück in src/solo. */
object Variant {
    const val SOLO = false

    @Suppress("UNUSED_PARAMETER")
    fun api(app: Application, prefs: Prefs, client: OkHttpClient, streamClient: OkHttpClient): Api =
        ServerApi(prefs, client, streamClient)
}
