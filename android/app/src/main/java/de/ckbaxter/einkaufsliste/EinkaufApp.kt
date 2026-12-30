package de.ckbaxter.einkaufsliste

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.ckbaxter.einkaufsliste.data.Cards
import de.ckbaxter.einkaufsliste.data.Logos
import de.ckbaxter.einkaufsliste.data.Prefs
import de.ckbaxter.einkaufsliste.data.Repository
import de.ckbaxter.einkaufsliste.data.SendJob
import de.ckbaxter.einkaufsliste.data.Shortcuts
import de.ckbaxter.einkaufsliste.data.SyncEngine
import de.ckbaxter.einkaufsliste.data.Updater
import de.ckbaxter.einkaufsliste.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Text, den eine andere App mit der Einkaufsliste geteilt hat. [shown]: Die Seite dazu ging schon auf. */
class SharedText(val text: String) {
    val id: String = UUID.randomUUID().toString()
    var shown = false
}

/** Hält die gemeinsamen Objekte der App. Eine Instanz pro Prozess. */
class EinkaufApp : Application() {
    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        container = Container(this)
    }
}

class Container(private val app: Application) {
    /** Läuft so lange wie die App: Eine gerade abgehakte Änderung wird noch gesendet, wenn man die App verlässt. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefs = Prefs(app)
    val cards = Cards(app, prefs)

    // Weiterleitungen folgt der Client nicht: Der Token geht nur an die eingerichtete Adresse.
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    // Der Server schickt etwa alle 25 Sekunden einen Ping. Bleibt er aus, ist die Verbindung tot.
    private val streamClient = client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    val api = Variant.api(app, prefs, client, streamClient)
    val repo = Repository(api, app.filesDir.resolve("listen.json"), scope)
    val logos = Logos(api, repo, app.filesDir.resolve("logos"), scope)
    val sync = SyncEngine(api, repo, scope)
    val updater = Updater(app, prefs, client.newBuilder().followRedirects(true).build())

    init {
        Shortcuts(app, repo, logos, prefs, scope)
    }

    /** Laden, dessen Liste nach dem Start über das App-Symbol aufgehen soll. */
    var startStore by mutableStateOf<String?>(null)

    /** Ob dabei gleich die Tastatur aufgehen soll. Vor [startStore] zu setzen. */
    var startTyping = true

    var shared by mutableStateOf<SharedText?>(null)

    /** Laden, in dessen Liste das Eingabefeld samt Tastatur aufgehen soll. */
    var typeInto by mutableStateOf<String?>(null)

    /** Bereit für die Listen: mit einem Server gekoppelt. Ohne Server gibt es nichts zu koppeln. */
    var paired by mutableStateOf(Variant.SOLO || (prefs.token != null && prefs.serverUrl != null))
        private set

    val widgets = Widgets(app, api, repo, logos, prefs, scope) { paired } // erst hier, denn es liest [paired] sofort

    /** Hinweis auf der Kopplungsseite, z. B. nachdem das Gerät gesperrt wurde. */
    var setupNotice by mutableStateOf<String?>(null)
        private set

    init {
        repo.onLockedOut = { forget("Dieses Gerät wurde abgemeldet. Die Listen wurden vom Gerät gelöscht.") }
    }

    fun onPaired(server: String, token: String) {
        prefs.serverUrl = server
        prefs.token = token
        setupNotice = null
        paired = true
    }

    /** Beim Verlassen der App: Was noch nicht gesendet ist, übernimmt Android. */
    fun leave() {
        sync.stop()
        if (repo.waiting > 0) SendJob.schedule(app)
    }

    /** Meldet das Gerät ab: lokal sofort, am Server im Hintergrund. */
    fun logout() {
        val server = prefs.serverUrl
        val token = prefs.token
        forget(null)
        if (server == null || token == null) return
        scope.launch {
            if (!api.revokeSelf(server, token)) {
                setupNotice = "Der Server war nicht erreichbar. Bitte dieses Gerät auf einem anderen Handy unter " +
                    "Einstellungen, Geräte sperren."
            }
        }
    }

    private fun forget(notice: String?) {
        sync.stop()
        prefs.token = null
        prefs.lastStore = null
        prefs.forgetRecentStores()
        cards.clear()
        startStore = null
        shared = null
        typeInto = null
        repo.wipe()
        setupNotice = notice
        paired = false
    }
}
