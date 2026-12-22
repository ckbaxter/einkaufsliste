package de.ckbaxter.einkaufsliste.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.data.UpdateState
import de.ckbaxter.einkaufsliste.domain.UPDATE_REPO
import de.ckbaxter.einkaufsliste.domain.UpdateInfo
import de.ckbaxter.einkaufsliste.domain.syncedLabel

/** Öffnet die APK im Browser. Der lädt sie herunter, die Installation übernimmt Android. */
private fun openDownload(context: Context, info: UpdateInfo) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Kein Browser gefunden.", Toast.LENGTH_LONG).show()
    }
}

/** Hinweis beim Start, wenn eine neue Version bereitsteht. */
@Composable
fun UpdateHost() {
    val u = LocalContainer.current.updater
    val prompt by u.prompt.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) { u.checkOnStart() }

    prompt?.let { info ->
        AlertDialog(
            onDismissRequest = { u.snooze() },
            title = { Text("Neue Version ${info.version}") },
            text = { UpdateNotes(info, intro = "Installiert ist ${u.installedVersion}.") },
            confirmButton = {
                TextButton(onClick = {
                    u.dismissPrompt()
                    openDownload(context, info)
                }) { Text("Herunterladen") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { u.skip(info) }) { Text("Überspringen") }
                    TextButton(onClick = { u.snooze() }) { Text("Später") }
                }
            },
        )
    }
}

@Composable
private fun UpdateNotes(info: UpdateInfo, intro: String) {
    Column(
        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(intro, style = MaterialTheme.typography.bodyMedium)
        if (info.notes.isNotBlank()) Text(info.notes, style = MaterialTheme.typography.bodySmall)
        Text(
            DOWNLOAD_HINT + (if (info.apkSize > 0) " (%.1f MB)".format(info.apkSize / 1_000_000.0).replace('.', ',') else "") + ".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val DOWNLOAD_HINT =
    "„Herunterladen“ öffnet die APK im Browser. Nach dem Download auf die Datei tippen und installieren"

/** Abschnitt „Updates“ unter Einstellungen: Status, Prüfen von Hand, Herunterladen, automatische Prüfung. */
@Composable
fun UpdateSection() {
    val c = LocalContainer.current
    val u = c.updater
    val state by u.state.collectAsState()
    val context = LocalContext.current
    var auto by remember { mutableStateOf(c.prefs.autoUpdateCheck) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val status: String = when (val s = state) {
            is UpdateState.Idle -> c.prefs.lastUpdateCheck.takeIf { it > 0 }
                ?.let { "Zuletzt geprüft: " + syncedLabel(it, System.currentTimeMillis()) }
                ?: "Noch nicht geprüft."
            is UpdateState.Checking -> "Suche nach Updates …"
            is UpdateState.UpToDate -> "Die App ist aktuell (${s.version})."
            is UpdateState.CheckFailed -> "Prüfung fehlgeschlagen: ${s.message}"
            is UpdateState.Available -> "Neue Version ${s.info.version} verfügbar."
        }
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state is UpdateState.CheckFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        (state as? UpdateState.Available)?.info?.notes?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val available = state as? UpdateState.Available
            if (available != null) {
                Button(onClick = { openDownload(context, available.info) }) { Text("Herunterladen") }
            }
            OutlinedButton(enabled = !u.busy, onClick = { u.checkNow() }) {
                Text(if (state is UpdateState.Checking) "Suche …" else "Nach Updates suchen")
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Einmal am Tag beim Start nach Updates suchen", modifier = Modifier.weight(1f))
            Switch(
                checked = auto,
                onCheckedChange = {
                    auto = it
                    c.prefs.autoUpdateCheck = it
                },
            )
        }
        Text(
            "Updates kommen aus den GitHub-Releases von $UPDATE_REPO. $DOWNLOAD_HINT. " +
                "Beim ersten Mal fragt Android, ob der Browser Apps installieren darf. " +
                "Android prüft dabei, ob die Signatur zur installierten App passt.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
