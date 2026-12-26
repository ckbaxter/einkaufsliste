package de.ckbaxter.einkaufsliste.data

import android.app.Application
import de.ckbaxter.einkaufsliste.Variant
import de.ckbaxter.einkaufsliste.domain.GhRelease
import de.ckbaxter.einkaufsliste.domain.ReleaseNotes
import de.ckbaxter.einkaufsliste.domain.UPDATE_REPO
import de.ckbaxter.einkaufsliste.domain.UpdateInfo
import de.ckbaxter.einkaufsliste.domain.autoCheckDue
import de.ckbaxter.einkaufsliste.domain.compareVersions
import de.ckbaxter.einkaufsliste.domain.newSince
import de.ckbaxter.einkaufsliste.domain.parseChangelog
import de.ckbaxter.einkaufsliste.domain.pickUpdate
import de.ckbaxter.einkaufsliste.domain.updateCheckDue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Zustand der Update-Prüfung, beobachtbar für die Oberfläche. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val version: String) : UpdateState
    data class CheckFailed(val message: String) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
}

/** Fenster zu einem gefundenen Update. [manual]: Die Suche wurde von Hand gestartet. */
data class UpdatePrompt(val info: UpdateInfo, val manual: Boolean)

/**
 * Prüft die GitHub-Releases auf eine neuere App-Version. Herunterladen und Installieren übernimmt der
 * Browser bzw. der Paket-Installer von Android. Die App selbst braucht deshalb kein Installationsrecht
 * (`REQUEST_INSTALL_PACKAGES`), das Play Protect als Risiko einstuft.
 */
class Updater(
    private val app: Application,
    private val prefs: Prefs,
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var checkedThisRun = false

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Update, das gerade als Fenster gezeigt werden soll (null = kein Fenster). */
    private val _prompt = MutableStateFlow<UpdatePrompt?>(null)
    val prompt: StateFlow<UpdatePrompt?> = _prompt.asStateFlow()

    /** Änderungen für das Fenster „Neu in Version X“ nach einem Update (leer = kein Fenster). */
    private val _news = MutableStateFlow<List<ReleaseNotes>>(emptyList())
    val news: StateFlow<List<ReleaseNotes>> = _news.asStateFlow()
    private var newsChecked = false

    val installedVersion: String
        get() = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }
            .getOrNull() ?: "0.0.0"

    val busy: Boolean
        get() = _state.value is UpdateState.Checking

    /** Alle Versionen dieser App aus android/CHANGELOG.md, das beim Bauen in die App kopiert wird. */
    suspend fun changelog(): List<ReleaseNotes> = withContext(Dispatchers.IO) {
        try {
            parseChangelog(app.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() })
                .filter { compareVersions(it.version, Variant.FIRST_VERSION) >= 0 }
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Legt einmal pro Prozess fest, ob nach einem Update die Neuerungen gezeigt werden. */
    suspend fun checkNews() {
        if (newsChecked) return
        newsChecked = true
        val seen = prefs.seenVersion
        if (seen == installedVersion) return
        val found = if (seen == null && !updatedBefore()) emptyList() else newSince(changelog(), installedVersion, seen)
        if (found.isEmpty()) prefs.seenVersion = installedVersion else _news.value = found
    }

    /** Ob die App schon einmal aktualisiert wurde. Nach einer Neuinstallation gibt es nichts Neues zu melden. */
    private fun updatedBefore(): Boolean = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime }
    }.getOrDefault(false)

    /** Neuerungen gelesen: für diese Version nicht mehr zeigen. */
    fun dismissNews() {
        prefs.seenVersion = installedVersion
        _news.value = emptyList()
    }

    /**
     * Automatische Prüfung bei jedem Öffnen der App, auch aus dem Hintergrund. Geprüft wird einmal am Tag,
     * oder einmal je Programmlauf früher, wenn schon ein Update gefunden wurde.
     */
    fun checkOnOpen() {
        if (!prefs.autoUpdateCheck) return
        val knownUpdate = prefs.lastFoundVersion?.let { compareVersions(it, installedVersion) > 0 } == true
        if (!autoCheckDue(knownUpdate, checkedThisRun, prefs.lastUpdateCheck, System.currentTimeMillis())) return
        check(automatic = true)
    }

    /** Prüfung von Hand („Nach Updates suchen“). */
    fun checkNow() = check(automatic = false)

    private fun check(automatic: Boolean) {
        if (busy) return
        checkedThisRun = true
        scope.launch {
            val before = _state.value
            _state.value = UpdateState.Checking
            try {
                val info = fetchUpdate()
                prefs.lastUpdateCheck = System.currentTimeMillis()
                prefs.lastFoundVersion = info?.version
                _state.value = if (info == null) UpdateState.UpToDate(installedVersion) else UpdateState.Available(info)
                if (info != null && (!automatic || shouldPrompt(info))) _prompt.value = UpdatePrompt(info, manual = !automatic)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failed = UpdateState.CheckFailed(
                    when (e) {
                        is UpdateException -> e.message.orEmpty()
                        is IOException -> "Keine Verbindung zu GitHub."
                        else -> "Fehler: ${e.message ?: e.javaClass.simpleName}"
                    },
                )
                // Scheitert nur die automatische Prüfung, bleibt ein schon gefundenes Update stehen
                _state.value = if (automatic && before is UpdateState.Available) before else failed
            }
        }
    }

    private fun shouldPrompt(info: UpdateInfo): Boolean {
        if (prefs.skippedUpdateVersion == info.version) return false
        return updateCheckDue(prefs.lastUpdatePrompt, System.currentTimeMillis())
    }

    /** Fenster schließen, ohne sich etwas zu merken (Download gestartet oder Suche von Hand). */
    fun dismissPrompt() {
        _prompt.value = null
    }

    /** Hinweis „Später“: frühestens morgen wieder fragen. */
    fun snooze() {
        prefs.lastUpdatePrompt = System.currentTimeMillis()
        _prompt.value = null
    }

    /** Hinweis „Überspringen“: für diese Version nicht mehr von selbst fragen (unter Einstellungen bleibt sie sichtbar). */
    fun skip(info: UpdateInfo) {
        prefs.skippedUpdateVersion = info.version
        _prompt.value = null
    }

    private suspend fun fetchUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$UPDATE_REPO/releases?per_page=100")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Einkaufsliste-Android/$installedVersion")
            .build()
        http.newCall(req).execute().use { resp ->
            when {
                resp.code == 404 -> throw UpdateException("Keine Releases gefunden. Ist das Repository öffentlich?")
                resp.code == 403 || resp.code == 429 ->
                    throw UpdateException("GitHub begrenzt gerade die Anfragen. Bitte später erneut versuchen.")
                !resp.isSuccessful -> throw UpdateException("GitHub antwortet mit Fehler ${resp.code}.")
            }
            val releases = json.decodeFromString<List<GhRelease>>(resp.body!!.string())
            pickUpdate(releases, installedVersion, Variant.TAG_PREFIX)
        }
    }
}

class UpdateException(message: String) : Exception(message)
