package de.ckbaxter.einkaufsliste.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import de.ckbaxter.einkaufsliste.EinkaufApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val JOB_ID = 1 // scripts/android_e2e.py startet den Auftrag über diese Nummer

/**
 * Sendet wartende Änderungen, nachdem man die App verlassen hat. Android startet den Auftrag, sobald das Handy ein Netz
 * hat, auch wenn die App inzwischen beendet wurde. Ist der Server trotzdem nicht erreichbar (z. B. VPN aus), folgen
 * weitere Versuche mit wachsendem Abstand. Danach läuft nichts weiter, der Stand kommt wie sonst beim Öffnen.
 */
class SendJob : JobService() {
    private val scope = MainScope()
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val c = (application as EinkaufApp).container
        if (!c.paired || c.repo.waiting == 0) return false
        running = scope.launch {
            try {
                c.repo.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Was noch wartet, kommt beim nächsten Versuch dran
            }
            c.widgets.render() // danach kann Android die App sofort beenden
            jobFinished(params, c.repo.waiting > 0)
        }
        return true
    }

    /** Android bricht ab, z. B. weil das Netz weg ist. Noch einmal senden schadet nicht (siehe [Repository]). */
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun schedule(context: Context) {
            // Jedes Netz zählt, auch ein VPN, das nur ins Heimnetz führt und kein Internet bietet
            val network = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, SendJob::class.java))
                .setRequiredNetwork(network)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_LINEAR)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
