package de.ckbaxter.einkaufsliste.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import de.ckbaxter.einkaufsliste.EinkaufApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val JOB_ID = 2 // 1 ist SendJob

private fun widgets(context: Context) = (context.applicationContext as EinkaufApp).container.widgets

/** Nimmt entgegen, was Android und die Knöpfe im Widget melden. Für andere Apps ist der Empfänger nicht erreichbar. */
class ListWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CHECK -> intent.getStringExtra(EXTRA_ITEM)?.let { id -> work(context) { check(id) } }
            UNDO -> work(context) { undo() }
            CHECK_OTHERS -> work(context) { checkOthers() }
            REFRESH -> work(context) { refresh() }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = work(context) { update() }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        work(context) { render() }

    override fun onDeleted(context: Context, ids: IntArray) = widgets(context).forget(ids)

    /** Danach ruft Android [onUpdate] auf. */
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) = widgets(context).renumber(oldIds, newIds)

    /** Hält den Prozess am Leben, bis [block] fertig ist. */
    private fun work(context: Context, block: suspend Widgets.() -> Unit) {
        val pending = goAsync()
        widgets(context).launch {
            try {
                block()
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private const val PREFIX = "de.ckbaxter.einkaufsliste.widget"
        const val CHECK = "$PREFIX.CHECK"
        const val UNDO = "$PREFIX.UNDO"
        const val CHECK_OTHERS = "$PREFIX.CHECK_OTHERS"
        const val REFRESH = "$PREFIX.REFRESH"
        const val EXTRA_ITEM = "item"
    }
}

/**
 * Gleicht für das Widget ab, während die App geschlossen ist. Android startet den Auftrag, sobald das Handy ein Netz hat.
 * Ist der Server nicht erreichbar (z. B. VPN aus), steht im Widget „offline“ bis zum nächsten Mal.
 */
class WidgetJob : JobService() {
    private val scope = MainScope()
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val c = (application as EinkaufApp).container
        if (!c.paired) return false
        running = scope.launch {
            try {
                c.repo.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Der Zustand steht in repo.connection
            }
            c.widgets.render()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun schedule(context: Context) {
            // Wie bei SendJob zählt auch ein VPN, das nur ins Heimnetz führt
            val network = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, WidgetJob::class.java)).setRequiredNetwork(network).build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
