package de.ckbaxter.einkaufsliste.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hält den Stand aktuell, solange die App im Vordergrund ist: beim Start sofort ein Abgleich, danach meldet der
 * Ereignisstrom jede Änderung. Zusätzlich jede Minute ein Abgleich, falls der Strom unbemerkt hängt.
 * Bricht die Verbindung ab (z. B. VPN weg), wird mit wachsendem Abstand bis 20 Sekunden neu verbunden.
 */
class SyncEngine(private val api: Api, private val repo: Repository, private val scope: CoroutineScope) {
    private var job: Job? = null

    fun start() {
        stop()
        job = scope.launch {
            launch { pollFallback() }
            var failures = 0
            while (true) {
                try {
                    repo.sync()
                    failures = 0
                    api.listen { withContext(Dispatchers.Main) { repo.sync() } }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failures++
                }
                delay((1_000L shl minOf(failures, 5)).coerceAtMost(20_000L))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun pollFallback() {
        while (true) {
            delay(60_000L)
            try {
                repo.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Der Zustand steht in repo.connection
            }
        }
    }
}
