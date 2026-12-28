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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import de.ckbaxter.einkaufsliste.data.UpdatePrompt
import de.ckbaxter.einkaufsliste.data.UpdateState
import de.ckbaxter.einkaufsliste.domain.ReleaseNotes
import de.ckbaxter.einkaufsliste.domain.UPDATE_REPO
import de.ckbaxter.einkaufsliste.domain.UpdateInfo
import de.ckbaxter.einkaufsliste.domain.boldParts
import de.ckbaxter.einkaufsliste.domain.syncedLabel
import de.ckbaxter.einkaufsliste.domain.versionHeading

/** Öffnet die APK im Browser. Der lädt sie herunter, die Installation übernimmt Android. */
private fun openDownload(context: Context, info: UpdateInfo) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Kein Browser gefunden.", Toast.LENGTH_LONG).show()
    }
}

/** Fenster über der Oberfläche: Neuerungen nach einem Update, danach eine bereitstehende neue Version. */
@Composable
fun UpdateHost() {
    val u = LocalContainer.current.updater
    val prompt by u.prompt.collectAsState()
    val news by u.news.collectAsState()

    LaunchedEffect(Unit) { u.checkNews() }
    // Bei jedem Öffnen: Android hält die App oft tagelang im Hintergrund, ohne sie neu zu starten
    LifecycleStartEffect(Unit) {
        u.checkOnOpen()
        onStopOrDispose {}
    }

    val shown = prompt
    if (news.isNotEmpty()) {
        NewsDialog("Neu in Version ${news.first().version}", news, withHeadings = news.size > 1) { u.dismissNews() }
    } else if (shown != null) {
        UpdateDialog(shown)
    }
}

@Composable
private fun UpdateDialog(prompt: UpdatePrompt) {
    val u = LocalContainer.current.updater
    val context = LocalContext.current
    val info = prompt.info
    val close = { if (prompt.manual) u.dismissPrompt() else u.snooze() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Neue Version ${info.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Installiert ist ${u.installedVersion}.", style = MaterialTheme.typography.bodyMedium)
                if (info.changes.isNotEmpty()) {
                    NewsHeading()
                    // Nur die Änderungen blättern, der Hinweis zum Herunterladen bleibt sichtbar
                    Column(Modifier.weight(1f, fill = false).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        ChangeList(info.changes, withHeadings = info.changes.size > 1)
                    }
                }
                Text(
                    DOWNLOAD_HINT + (if (info.apkSize > 0) " (%.1f MB)".format(info.apkSize / 1_000_000.0).replace('.', ',') else "") + ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                u.dismissPrompt()
                openDownload(context, info)
            }) { Text("Herunterladen") }
        },
        dismissButton = {
            if (prompt.manual) {
                TextButton(onClick = close) { Text("Schließen") }
            } else {
                Row {
                    TextButton(onClick = { u.skip(info) }) { Text("Überspringen") }
                    TextButton(onClick = close) { Text("Später") }
                }
            }
        },
    )
}

/** Fenster, das nur Änderungen zeigt. */
@Composable
private fun NewsDialog(title: String, changes: List<ReleaseNotes>, withHeadings: Boolean, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) { ChangeList(changes, withHeadings) }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Schließen") } },
    )
}

@Composable
private fun NewsHeading() =
    Text("Das ist neu", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

/** Änderungen als Stichpunkte, auf Wunsch mit einer Überschrift je Version. */
@Composable
private fun ChangeList(changes: List<ReleaseNotes>, withHeadings: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        changes.forEach { release ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (withHeadings) Text(versionHeading(release), style = MaterialTheme.typography.titleSmall)
                release.entries.forEach { entry ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", style = MaterialTheme.typography.bodyMedium)
                        Text(entryText(entry), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun entryText(entry: String): AnnotatedString = buildAnnotatedString {
    boldParts(entry).forEach { (text, bold) ->
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text) } else append(text)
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
    val changelog by produceState(emptyList<ReleaseNotes>()) { value = u.changelog() }
    var showChangelog by remember { mutableStateOf(false) }

    if (showChangelog) NewsDialog("Was ist neu?", changelog, withHeadings = true) { showChangelog = false }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val lastCheck = c.prefs.lastUpdateCheck
        val status: String? = when (val s = state) {
            is UpdateState.Idle -> if (lastCheck > 0) null else "Noch nicht geprüft."
            is UpdateState.Checking -> "Suche nach Updates …"
            is UpdateState.UpToDate -> "Die App ist aktuell (${s.version})."
            is UpdateState.CheckFailed -> "Prüfung fehlgeschlagen: ${s.message}"
            is UpdateState.Available -> "Neue Version ${s.info.version} verfügbar."
        }
        Column {
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state is UpdateState.CheckFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            // Bleibt immer stehen, auch neben dem Ergebnis. Zählt nur erfolgreiche Prüfungen.
            if (lastCheck > 0) {
                Text(
                    "Zuletzt geprüft: " + syncedLabel(lastCheck, System.currentTimeMillis()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        (state as? UpdateState.Available)?.info?.changes?.takeIf { it.isNotEmpty() }?.let {
            NewsHeading()
            ChangeList(it, withHeadings = it.size > 1)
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

        if (changelog.isNotEmpty()) {
            OutlinedButton(onClick = { showChangelog = true }) { Text("Was ist neu?") }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Einmal am Tag beim Öffnen nach Updates suchen", modifier = Modifier.weight(1f))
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
