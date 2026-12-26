package de.ckbaxter.einkaufsliste

import android.app.Application
import de.ckbaxter.einkaufsliste.data.Api
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.ServerApi
import de.ckbaxter.einkaufsliste.domain.ANDROID_TAG_PREFIX
import okhttp3.OkHttpClient

/** Was die beiden Apps unterscheidet. Hier: die App für den Serverbetrieb. Gegenstück in src/solo. */
object Variant {
    const val SOLO = false

    /** Releases dieser App auf GitHub. */
    const val TAG_PREFIX = ANDROID_TAG_PREFIX

    /** Erste Version dieser App. Ältere Einträge im gemeinsamen Changelog gehen sie nichts an. */
    const val FIRST_VERSION = "0.0.0"

    @Suppress("UNUSED_PARAMETER")
    fun api(app: Application, prefs: Prefs, client: OkHttpClient, streamClient: OkHttpClient): Api =
        ServerApi(prefs, client, streamClient)
}
